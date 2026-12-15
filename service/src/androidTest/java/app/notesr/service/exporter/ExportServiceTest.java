/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.fail;
import static java.util.UUID.randomUUID;

import static app.notesr.core.util.KeyUtils.getSecretKeyFromSecrets;

import android.content.Context;

import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipFile;

import app.notesr.core.security.crypto.AesCryptor;
import app.notesr.core.security.crypto.AesGcmCryptor;
import app.notesr.core.security.dto.CryptoSecrets;
import app.notesr.core.util.FilesUtils;
import app.notesr.core.util.FilesUtilsAdapter;
import app.notesr.data.AppDatabase;
import app.notesr.data.model.FileInfo;
import app.notesr.data.model.Note;
import app.notesr.service.file.FileService;
import app.notesr.service.note.NoteService;
import app.notesr.service.security.AppSecurityService;

public class ExportServiceTest {

    private static final String TEST_APP_VERSION = "1.0.0";

    private AppDatabase db;
    private NoteService noteService;
    private FileService fileService;
    private File outputFile;
    private ExportStatusHolder statusHolder;
    private ExportService exportService;
    private CountDownLatch exportingDataLatch;
    private CryptoSecrets cryptoSecrets;
    private AesCryptor cryptor;
    private Context context;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();

        var appSecurityService = new AppSecurityService(context);
        byte[] key = appSecurityService.generateMasterKey();
        char[] password = "password".toCharArray();

        cryptoSecrets = new CryptoSecrets(key, password);

        cryptor = new AesGcmCryptor(getSecretKeyFromSecrets(cryptoSecrets));
        FilesUtilsAdapter filesUtils = new FilesUtils();

        db = Room.inMemoryDatabaseBuilder(context, AppDatabase.class).build();
        noteService = new NoteService(db);
        fileService = new FileService(context, db, cryptor, filesUtils);
        outputFile = new File(context.getCacheDir(), randomUUID() + "_test.backup");
        exportingDataLatch = new CountDownLatch(1);
        statusHolder = new ExportStatusHolder((progress, status) -> {
            if (status == ExportStatus.EXPORTING_DATA) {
                exportingDataLatch.countDown();
            }
        });

        exportService = new ExportService(cryptoSecrets, TEST_APP_VERSION,
                context, db, noteService, fileService, statusHolder);
    }

    @After
    public void tearDown() throws IOException {
        db.close();
        Files.deleteIfExists(outputFile.toPath());
    }

    @Test
    public void testSuccessfulExport() throws Exception {
        Note note = createTestNote();
        FileInfo fileInfo = createTestFileInfo(note.getId());

        noteService.importNote(note);
        fileService.importFileInfo(fileInfo);
        fileService.saveFileData(fileInfo.getId(), getTestFileDataInputStream());

        exportService.doExport(createFileOutputDestination());

        assertTrue("Output file should exist", outputFile.exists());
        assertEquals("Export status should be DONE",
                ExportStatus.DONE, statusHolder.getStatus());
        assertEquals("Progress should be 100", 100, statusHolder.getProgress());

        File decryptedArchive = new File(context.getCacheDir(),
                randomUUID() + "_test.zip");

        try (FileOutputStream decryptedOutput = new FileOutputStream(decryptedArchive);
             FileInputStream encryptedInput = new FileInputStream(outputFile)) {
            cryptor.decrypt(encryptedInput, decryptedOutput);
        }

        try (ZipFile zip = new ZipFile(decryptedArchive)) {
            assertNotNull(zip.getEntry("version"));
            assertNotNull(zip.getEntry("notes/" + note.getId()));
            assertNotNull(zip.getEntry("finfo/" + fileInfo.getId()));
        } finally {
            Files.deleteIfExists(decryptedArchive.toPath());
        }
    }

    @Test
    public void testEmptyDatabaseReportsErrorWithoutOpeningDestination() throws Exception {
        AtomicBoolean outputStreamOpened = new AtomicBoolean();

        exportService.doExport(new ExportService.OutputDestination() {
            @Override
            public OutputStream open() throws IOException {
                outputStreamOpened.set(true);
                throw new IOException("Destination must not be opened");
            }

            @Override
            public void rollback() throws IOException {
                Files.deleteIfExists(outputFile.toPath());
            }
        });

        assertFalse("Empty export should not open the destination",
                outputStreamOpened.get());
        assertEquals("Empty export should report ERROR",
                ExportStatus.ERROR, statusHolder.getStatus());
        assertEquals("Empty export should remain at zero progress",
                0, statusHolder.getProgress());
    }

    @Test
    public void testPublishOpenFailureRollsBackDestination() throws Exception {
        noteService.importNote(createTestNote());
        AtomicBoolean rollbackCalled = new AtomicBoolean();

        exportService.doExport(new ExportService.OutputDestination() {
            @Override
            public OutputStream open() throws IOException {
                throw new IOException("Simulated destination open failure");
            }

            @Override
            public void rollback() throws IOException {
                rollbackCalled.set(true);
                Files.deleteIfExists(outputFile.toPath());
            }
        });

        assertTrue("Rollback should run after open failure", rollbackCalled.get());
        assertFalse("Failed destination should not exist", outputFile.exists());
        assertEquals("Open failure should report ERROR",
                ExportStatus.ERROR, statusHolder.getStatus());
    }

    @Test
    public void testPublishRollbackFailureLeavesStatusError() throws Exception {
        noteService.importNote(createTestNote());
        AtomicBoolean rollbackCalled = new AtomicBoolean();

        exportService.doExport(new ExportService.OutputDestination() {
            @Override
            public OutputStream open() {
                return new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        throw new IOException("Simulated destination write failure");
                    }

                    @Override
                    public void write(byte[] bytes, int offset, int length)
                            throws IOException {
                        throw new IOException("Simulated destination write failure");
                    }
                };
            }

            @Override
            public void rollback() throws IOException {
                rollbackCalled.set(true);
                throw new IOException("Simulated rollback failure");
            }
        });

        assertTrue("Rollback should be attempted", rollbackCalled.get());
        assertEquals("Rollback failure should report ERROR",
                ExportStatus.ERROR, statusHolder.getStatus());
    }

    @Test
    public void testCancelDuringFinalEncryptionEndsCanceled() throws Exception {
        noteService.importNote(createTestNote());

        AtomicBoolean outputStreamOpened = new AtomicBoolean();
        CountDownLatch encryptingLatch = new CountDownLatch(1);

        ExportStatusHolder encryptingStatusHolder = new ExportStatusHolder(
                (progress, status) -> {
                    if (status == ExportStatus.ENCRYPTING_DATA) {
                        encryptingLatch.countDown();
                    }
                });

        ExportService encryptingExportService = new ExportService(
                cryptoSecrets, TEST_APP_VERSION, context, db, noteService,
                fileService, encryptingStatusHolder);

        Thread exportThread = new Thread(() ->
                encryptingExportService.doExport(
                        createOutputDestination(outputStreamOpened)));
        exportThread.start();

        assertTrue("Export should reach ENCRYPTING_DATA",
                encryptingLatch.await(5, TimeUnit.SECONDS));
        encryptingExportService.cancel();
        exportThread.join(5000);

        assertFalse("Export thread should finish", exportThread.isAlive());
        assertEquals("Cancellation during encryption should end CANCELED",
                ExportStatus.CANCELED, encryptingStatusHolder.getStatus());
        assertFalse("Canceled encryption should not open the destination",
                outputStreamOpened.get());
    }

    @Test
    public void testInvalidCryptoConfigurationReportsError() {
        noteService.importNote(createTestNote());

        CryptoSecrets invalidSecrets = new CryptoSecrets(
                null, "password".toCharArray());
        ExportService invalidExportService = new ExportService(
                invalidSecrets, TEST_APP_VERSION, context, db, noteService,
                fileService, statusHolder);

        invalidExportService.doExport(createFileOutputDestination());

        assertEquals("Invalid crypto configuration should report ERROR",
                ExportStatus.ERROR, statusHolder.getStatus());
        assertFalse("Invalid crypto export should not publish a destination",
                outputFile.exists());
    }

    @Test
    public void testTerminalStatusDuringPublishingPreventsCompletion() {
        noteService.importNote(createTestNote());

        AtomicReference<ExportStatusHolder> holderRef = new AtomicReference<>();
        holderRef.set(new ExportStatusHolder((progress, status) -> {
            if (status == ExportStatus.PUBLISHING_OUTPUT) {
                holderRef.get().markError();
            }
        }));

        ExportService terminalExportService = new ExportService(
                cryptoSecrets, TEST_APP_VERSION, context, db, noteService,
                fileService, holderRef.get());

        terminalExportService.doExport(createFileOutputDestination());

        assertEquals("Terminal status should prevent DONE",
                ExportStatus.ERROR, holderRef.get().getStatus());
    }

    @Test
    public void testNoteOnlyExportCalculatesIntermediateProgress() {
        noteService.importNote(createTestNote());

        AtomicInteger maxProgress = new AtomicInteger();
        ExportStatusHolder progressStatusHolder =
                new ExportStatusHolder((progress, status) -> {
                    if (status == ExportStatus.EXPORTING_DATA) {
                        maxProgress.updateAndGet(
                                current -> Math.max(current, progress));
                    }
                });

        ExportService progressExportService = new ExportService(
                cryptoSecrets, TEST_APP_VERSION, context, db, noteService,
                fileService, progressStatusHolder);

        progressExportService.doExport(createFileOutputDestination());

        assertEquals("Note-only export should reach intermediate 99%",
                99, maxProgress.get());
        assertEquals("Note-only export should finish at 100%",
                100, progressStatusHolder.getProgress());
        assertEquals("Note-only export should finish DONE",
                ExportStatus.DONE, progressStatusHolder.getStatus());
    }

    @Test
    public void testCancelDuringFileInfoExportEndsCanceled() {
        Note note = createTestNote();

        noteService.importNote(note);
        fileService.importFileInfo(createTestFileInfo(note.getId()));

        AtomicInteger progressUpdates = new AtomicInteger();
        AtomicReference<ExportStatusHolder> holderRef = new AtomicReference<>();

        holderRef.set(new ExportStatusHolder((progress, status) -> {
            if (status == ExportStatus.EXPORTING_DATA
                    && progressUpdates.incrementAndGet() == 2) {
                holderRef.get().requestCancel();
            }
        }));

        ExportService cancellationExportService = new ExportService(
                cryptoSecrets, TEST_APP_VERSION, context, db, noteService,
                fileService, holderRef.get());

        cancellationExportService.doExport(createFileOutputDestination());

        assertFalse("Canceled file export should not publish a destination",
                outputFile.exists());
        assertEquals("Cancel during file metadata export should end CANCELED",
                ExportStatus.CANCELED, holderRef.get().getStatus());
    }

    @Test
    public void testCancelledExportLeavesDestinationUnchanged() throws Exception {
        for (int i = 0; i < 100; i++) {
            noteService.save(createTestNote());
        }

        byte[] existingContent = new byte[]{1, 2, 3, 4};
        Files.write(outputFile.toPath(), existingContent);

        AtomicBoolean outputStreamOpened = new AtomicBoolean();

        Thread exportThread = createExportThread(outputStreamOpened);
        exportThread.start();

        try {
            assertTrue("Export should reach EXPORTING_DATA",
                    exportingDataLatch.await(5, TimeUnit.SECONDS));

            exportService.cancel();
            exportThread.join(5000);
        } catch (InterruptedException e) {
            fail("Test interrupted");
        }

        assertFalse("Export thread should finish", exportThread.isAlive());
        assertFalse("Destination should not be opened before export generation finishes",
                outputStreamOpened.get());
        assertArrayEquals("Existing destination content should be preserved",
                existingContent, Files.readAllBytes(outputFile.toPath()));
        assertEquals("Export status should be CANCELED",
                ExportStatus.CANCELED, statusHolder.getStatus());
    }

    @Test
    public void testCancelAfterCompletedExportKeepsDoneStatus() {
        Note note = createTestNote();
        noteService.importNote(note);

        exportService.doExport(createFileOutputDestination());

        exportService.cancel();

        assertEquals("Cancel after completion should leave status DONE",
                ExportStatus.DONE, statusHolder.getStatus());
    }

    @Test
    public void testCancelBeforeInitializingEndsCanceled() throws Exception {
        for (int i = 0; i < 100; i++) {
            noteService.save(createTestNote());
        }

        exportService.cancel();

        AtomicBoolean outputStreamOpened = new AtomicBoolean();
        Thread exportThread = createExportThread(outputStreamOpened);

        exportThread.start();
        exportThread.join(5000);

        assertFalse("Export thread should finish", exportThread.isAlive());
        assertEquals("Cancel racing before initialization should end CANCELED",
                ExportStatus.CANCELED, statusHolder.getStatus());
        assertFalse("Canceled export should not open the destination",
                outputStreamOpened.get());
    }

    @Test
    public void testPublishFailureRemovesIncompleteDestination() throws Exception {
        noteService.importNote(createTestNote());
        AtomicBoolean rollbackCalled = new AtomicBoolean();

        exportService.doExport(new ExportService.OutputDestination() {
            @Override
            public OutputStream open() throws IOException {
                FileOutputStream fileOutputStream = new FileOutputStream(outputFile);

                return new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        fileOutputStream.write(value);
                        throw new IOException("Simulated destination write failure");
                    }

                    @Override
                    public void write(byte[] bytes, int offset, int length) throws IOException {
                        fileOutputStream.write(bytes, offset, Math.min(length, 8));
                        throw new IOException("Simulated destination write failure");
                    }

                    @Override
                    public void close() throws IOException {
                        fileOutputStream.close();
                    }
                };
            }

            @Override
            public void rollback() throws IOException {
                rollbackCalled.set(true);
                Files.deleteIfExists(outputFile.toPath());
            }
        });

        assertTrue("Rollback should be attempted", rollbackCalled.get());
        assertFalse("Incomplete destination should be removed", outputFile.exists());
        assertEquals("Publish failure should report ERROR",
                ExportStatus.ERROR, statusHolder.getStatus());
    }

    private ExportService.OutputDestination createFileOutputDestination() {
        return new ExportService.OutputDestination() {
            @Override
            public OutputStream open() throws IOException {
                return new FileOutputStream(outputFile);
            }

            @Override
            public void rollback() throws IOException {
                Files.deleteIfExists(outputFile.toPath());
            }
        };
    }

    private Thread createExportThread(AtomicBoolean outputStreamOpened) {
        return new Thread(() ->
                exportService.doExport(createOutputDestination(outputStreamOpened)));
    }

    private ExportService.OutputDestination createOutputDestination(
            AtomicBoolean outputStreamOpened) {
        return new ExportService.OutputDestination() {
            @Override
            public OutputStream open() throws IOException {
                outputStreamOpened.set(true);
                return new FileOutputStream(outputFile);
            }

            @Override
            public void rollback() throws IOException {
                Files.deleteIfExists(outputFile.toPath());
            }
        };
    }

    private Note createTestNote() {
        Note note = new Note();

        note.setId(randomUUID().toString());
        note.setName("Test Note");
        note.setText("Test Content");
        note.setCreatedAt(LocalDateTime.now());
        note.setUpdatedAt(LocalDateTime.now());

        return note;
    }

    private FileInfo createTestFileInfo(String noteId) {
        FileInfo fileInfo = new FileInfo();

        fileInfo.setId(randomUUID().toString());
        fileInfo.setNoteId(noteId);
        fileInfo.setSize(6L);
        fileInfo.setName("test.txt");
        fileInfo.setCreatedAt(LocalDateTime.now());
        fileInfo.setUpdatedAt(LocalDateTime.now());

        return fileInfo;
    }

    private ByteArrayInputStream getTestFileDataInputStream() {
        return new ByteArrayInputStream(new byte[]{1, 2, 3, 4, 5});
    }
}
