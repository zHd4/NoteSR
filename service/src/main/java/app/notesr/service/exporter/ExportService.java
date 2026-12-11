/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import static java.util.UUID.randomUUID;

import android.content.Context;
import android.util.Log;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

import app.notesr.core.security.crypto.AesCryptorFactory;
import app.notesr.core.security.dto.CryptoSecrets;
import app.notesr.core.security.exception.DecryptionFailedException;
import app.notesr.core.security.exception.EncryptionFailedException;
import app.notesr.core.util.TempDataWiper;
import app.notesr.data.AppDatabase;
import app.notesr.data.model.FileBlobInfo;
import app.notesr.data.model.FileInfo;

import app.notesr.service.file.FileService;
import app.notesr.service.note.NoteService;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class ExportService {

    private static final String TAG = ExportService.class.getCanonicalName();
    private static final int ENCRYPTED_BACKUP_COPY_BUFFER_SIZE = 8192;

    private final CryptoSecrets cryptoSecrets;
    private final String appVersion;

    private final Context context;
    private final AppDatabase db;
    private final NoteService noteService;
    private final FileService fileService;

    private final ExportStatusHolder statusHolder;

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private File tempArchive;
    private File tempEncryptedBackup;
    private int exportedEntities;

    public void doExport(OutputDestination outputDestination) {
        try {
            if (db.getNoteDao().getRowsCount() == 0) {
                throw new DataNotFoundException("No notes in table");
            }

            tempArchive = new File(context.getCacheDir(), randomUUID().toString() + ".zip");
            tempEncryptedBackup = new File(context.getCacheDir(),
                    randomUUID().toString() + ".backup");

            statusHolder.setStatus(ExportStatus.INITIALIZING);
            var backupEncryptor = getBackupEncryptor();

            try (var zipper = new BackupZipper(tempArchive)) {
                statusHolder.setStatus(ExportStatus.EXPORTING_DATA);

                exportVersion(zipper);
                exportNotes(zipper, backupEncryptor);
                exportFilesInfo(zipper, backupEncryptor);
                exportFilesData(zipper, backupEncryptor);
            }

            statusHolder.setStatus(ExportStatus.ENCRYPTING_DATA);
            checkCancelled();

            try (var encryptedOutputStream = new FileOutputStream(tempEncryptedBackup)) {
                encryptFinalFile(backupEncryptor, encryptedOutputStream);
            }

            checkCancelled();

            statusHolder.setStatus(ExportStatus.PUBLISHING_OUTPUT);
            checkCancelled();

            atomicCopyEncryptedBackup(outputDestination);

            if (!statusHolder.complete()) {
                throw new IllegalStateException("Unable to complete export");
            }
        } catch (ExportCancelledException e) {
            statusHolder.markCanceled();
        } catch (Throwable e) {
            Log.e(TAG, "Export failed", e);
            statusHolder.markError();
        } finally {
            deleteTempFile(tempArchive);
            deleteTempFile(tempEncryptedBackup);
        }
    }

    public interface OutputDestination {
        OutputStream open() throws IOException;

        void rollback() throws IOException;
    }

    public void cancel() {
        statusHolder.requestCancel();
    }

    private void exportVersion(BackupZipper zipper) throws IOException {
        zipper.addVersionFile(appVersion);
    }

    private void exportNotes(BackupZipper zipper, BackupEncryptor encryptor)
            throws IOException, EncryptionFailedException {

        for (var note : noteService.getAll()) {
            checkCancelled();

            var json = objectMapper.writeValueAsString(note);
            byte[] encryptedJson = encryptor.encrypt(json);

            zipper.addNote(note.getId(), encryptedJson);
            increaseProgress();
        }
    }

    private void exportFilesInfo(BackupZipper zipper, BackupEncryptor encryptor)
            throws IOException, EncryptionFailedException {

        for (FileInfo fileInfo : fileService.getFilesInfo()) {
            checkCancelled();

            var json = objectMapper.writeValueAsString(fileInfo);
            byte[] encryptedJson = encryptor.encrypt(json);

            zipper.addFileInfo(fileInfo.getId(), encryptedJson);
            increaseProgress();
        }
    }

    private void exportFilesData(BackupZipper zipper, BackupEncryptor encryptor)
            throws IOException, EncryptionFailedException, DecryptionFailedException {

        for (FileBlobInfo blobInfo : fileService.getFilesBlobInfo()) {
            checkCancelled();

            var blobInfoJson = objectMapper.writeValueAsString(blobInfo);
            byte[] blobData = fileService.getBlobData(blobInfo.getId());

            byte[] encryptedBlobInfo = encryptor.encrypt(blobInfoJson);
            byte[] encryptedBlobData = encryptor.encrypt(blobData);

            zipper.addBlob(blobInfo.getId(), encryptedBlobInfo, encryptedBlobData);
            increaseProgress();
        }
    }

    private void encryptFinalFile(BackupEncryptor encryptor, OutputStream outputStream)
            throws IOException, EncryptionFailedException {

        try (var fileInputStream = new FileInputStream(tempArchive)) {
            var cancellableOutputStream = new FilterOutputStream(outputStream) {
                @Override
                public void write(int value) throws IOException {
                    checkCancelled();
                    out.write(value);
                }

                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    checkCancelled();
                    out.write(bytes, offset, length);
                }
            };

            encryptor.encrypt(fileInputStream, cancellableOutputStream);
        }
    }

    private void atomicCopyEncryptedBackup(OutputDestination outputDestination) throws Throwable {
        try {
            try (OutputStream outputStream = outputDestination.open()) {
                copyEncryptedBackup(outputStream);
            }
        } catch (Throwable publishFailure) {
            try {
                outputDestination.rollback();
            } catch (Throwable rollbackFailure) {
                publishFailure.addSuppressed(rollbackFailure);
                Log.e(TAG, "Failed to remove incomplete export destination", rollbackFailure);
            }

            throw publishFailure;
        }
    }

    private void copyEncryptedBackup(OutputStream outputStream) throws IOException {
        try (var inputStream = new FileInputStream(tempEncryptedBackup)) {
            byte[] buffer = new byte[ENCRYPTED_BACKUP_COPY_BUFFER_SIZE];
            int bytesRead;

            while ((bytesRead = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
            }

            outputStream.flush();
        }
    }

    private BackupEncryptor getBackupEncryptor() {
        return new BackupEncryptor(AesCryptorFactory.createAesGcmCryptor(cryptoSecrets));
    }

    private void checkCancelled() {
        if (statusHolder.isCancelRequested()) {
            try {
                statusHolder.setStatus(ExportStatus.WIPING_TEMP_DATA);
                TempDataWiper.wipeTempData(tempArchive);

                throw new ExportCancelledException();
            } catch (IOException e) {
                throw new ExportCancelledException(e);
            }
        }
    }

    private void deleteFile(File file) throws IOException {
        if (file != null && file.exists()) {
            if (!file.delete()) {
                throw new IOException("Failed to delete file: " + file.getAbsolutePath());
            }
        }
    }

    private void deleteTempFile(File file) {
        try {
            deleteFile(file);
        } catch (IOException e) {
            Log.e(TAG, "Failed to delete temp file", e);
        }
    }

    private void increaseProgress() {
        exportedEntities++;
        statusHolder.setProgress(calculateProgress());
    }

    private int calculateProgress() {
        var status = statusHolder.getStatus();

        if (status == null || status == ExportStatus.INITIALIZING) {
            return 0;
        } else if (status == ExportStatus.DONE) {
            return 100;
        }

        long notesCount = noteService.getCount();
        long filesCount = fileService.getFilesCount();
        long dataBlocksCount = fileService.getBlobsCount();

        long total = notesCount + filesCount + dataBlocksCount;

        return Math.round((exportedEntities * 99.0f) / total);
    }
}
