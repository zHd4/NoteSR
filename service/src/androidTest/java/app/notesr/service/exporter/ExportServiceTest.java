/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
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
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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

    @Before
    public void setUp() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

        var appSecurityService = new AppSecurityService(context);
        byte[] key = appSecurityService.generateMasterKey();
        char[] password = "password".toCharArray();

        CryptoSecrets cryptoSecrets = new CryptoSecrets(key, password);

        AesCryptor cryptor = new AesGcmCryptor(getSecretKeyFromSecrets(cryptoSecrets));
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
                exportService.doExport(new ExportService.OutputDestination() {
                    @Override
                    public OutputStream open() throws IOException {
                        outputStreamOpened.set(true);
                        return new FileOutputStream(outputFile);
                    }

                    @Override
                    public void rollback() throws IOException {
                        Files.deleteIfExists(outputFile.toPath());
                    }
                })
        );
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
