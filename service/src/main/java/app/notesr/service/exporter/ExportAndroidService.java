/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import static java.util.Objects.requireNonNull;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.provider.DocumentsContract;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.fasterxml.jackson.databind.ObjectMapper;

import app.notesr.core.security.crypto.AesCryptor;
import app.notesr.core.security.crypto.AesCryptorFactory;
import app.notesr.core.security.dto.CryptoSecrets;
import app.notesr.core.util.FilesUtils;
import app.notesr.data.DatabaseProvider;
import app.notesr.service.AndroidService;
import app.notesr.service.AndroidServiceEntry;
import app.notesr.service.file.FileService;
import app.notesr.service.note.NoteService;
import app.notesr.service.security.AppSecurityService;
import lombok.AccessLevel;
import lombok.Setter;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Android service for running and managing data exports.
 */
public final class ExportAndroidService extends AndroidService implements Runnable {

    /**
     * The broadcast action used for export status updates.
     */
    public static final String BROADCAST_ACTION = "export_data_broadcast";

    /**
     * The extra containing the application version.
     */
    public static final String EXTRA_APP_VERSION = "app_version";

    /**
     * The extra containing the export status.
     */
    public static final String EXTRA_STATUS = "status";

    /**
     * The extra containing the export progress.
     */
    public static final String EXTRA_PROGRESS = "progress";

    /**
     * The extra containing the export output URI.
     */
    public static final String EXTRA_OUTPUT_PATH = "output_path";

    /**
     * The local broadcast action used to cancel an export.
     */
    public static final String CANCEL_EXPORT_SIGNAL = "cancel_export_signal";

    /**
     * The notification channel identifier.
     */
    private static final String CHANNEL_ID = "export_service_channel";

    /**
     * The notification channel name.
     */
    private static final String CHANNEL_NAME = "Export Service Channel";

    /**
     * Export statuses that indicate the export has finished.
     */
    public static final Set<ExportStatus> FINISH_STATUSES = Set.of(
            ExportStatus.DONE,
            ExportStatus.CANCELED,
            ExportStatus.ERROR
    );

    /**
     * The application version used for the export.
     */
    private String appVersion;

    /**
     * The URI of the export output.
     */
    @Setter(AccessLevel.PACKAGE)
    private String outputUri;

    /**
     * The service that performs the export.
     */
    @Setter(AccessLevel.PACKAGE)
    private ExportService exportService;

    /**
     * The receiver used to listen for export cancellation signals.
     */
    @Nullable
    private BroadcastReceiver cancelSignalReceiver;

    /**
     * Binds this service to the given intent.
     *
     * @param intent the binding intent
     * @return always {@code null} because this service does not support binding
     */
    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /**
     * Starts the export service and foreground notification.
     *
     * @param intent  the start intent containing export parameters
     * @param flags   additional start flags
     * @param startId the unique identifier for this service start
     * @return a value describing how the service should be restarted
     */
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        var notificationChannel = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME,
                NotificationManager.IMPORTANCE_NONE);

        var notificationManager = getSystemService(NotificationManager.class);
        notificationManager.createNotificationChannel(notificationChannel);

        var notification = new NotificationCompat.Builder(this, CHANNEL_ID).build();

        int type = 0;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
        }

        appVersion = intent.getStringExtra(EXTRA_APP_VERSION);
        outputUri = intent.getStringExtra(EXTRA_OUTPUT_PATH);

        requireNonNull(appVersion, "App version not provided");
        requireNonNull(outputUri, "Output URI not provided");

        exportService = getExportService(this::onStatusUpdateCallback, appVersion);

        Thread thread = new Thread(this);
        thread.start();

        startForeground(startId, notification, type);
        register(getPayload(), null);

        return START_NOT_STICKY;
    }

    /**
     * Gets the registration entry for this service.
     *
     * @param payload the serialized service payload
     * @param state   the optional service state
     * @return the registration entry for this service
     */
    @NonNull
    @Override
    protected AndroidServiceEntry getEntry(String payload, String state) {
        return entryBuilder(ExportAndroidServiceStarter.class)
                .autoStart(false) // TODO: Temporary disabled, will be enabled after revision of startup mechanism
                .requiresAuth(true)
                .payload(payload)
                .build();
    }

    /**
     * Gets the serialized payload used to register this service.
     *
     * @return a JSON string containing the export parameters
     */
    private String getPayload() {
        return getPlainJson(new ObjectMapper(),
                new ExportAndroidServiceStarter.Payload(appVersion, outputUri));
    }

    /**
     * Sends an export status update to the broadcast receiver.
     *
     * @param progress the current export progress
     * @param status   the current export status
     */
    void onStatusUpdateCallback(Integer progress, ExportStatus status) {
        sendStatusBroadcast(progress, status);
    }

    /**
     * Sends a local broadcast with the current export status and progress.
     *
     * @param progress the export progress percentage, may be {@code null}
     * @param status   the current export status
     */
    void sendStatusBroadcast(Integer progress, ExportStatus status) {
        var broadcast = new Intent(BROADCAST_ACTION)
                .putExtra(EXTRA_STATUS, status)
                .putExtra(EXTRA_PROGRESS, progress);

        LocalBroadcastManager.getInstance(this).sendBroadcast(broadcast);
    }

    /**
     * Runs the export operation.
     */
    @Override
    public void run() {
        var uri = Uri.parse(outputUri);
        registerCancelSignalReceiver();

        try {
            exportService.doExport(getExportOutputDestination(uri));
        } finally {
            unregisterCancelSignalReceiver();
            stopService();
        }
    }

    /**
     * Removes the foreground notification and stops this service.
     */
    void stopService() {
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /**
     * Handles removal of the service task.
     *
     * @param rootIntent the original start intent
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
    }

    /**
     * Registers a receiver for export cancellation signals.
     */
    void registerCancelSignalReceiver() {
        cancelSignalReceiver = new BroadcastReceiver() {
            /**
             * Cancels the export when a cancellation signal is received.
             *
             * @param context the broadcast context
             * @param intent  the cancellation broadcast
             */
            @Override
            public void onReceive(Context context, Intent intent) {
                exportService.cancel();
            }
        };

        LocalBroadcastManager.getInstance(this).registerReceiver(
                cancelSignalReceiver, new IntentFilter(CANCEL_EXPORT_SIGNAL));
    }

    /**
     * Unregisters the export cancellation signal receiver.
     */
    void unregisterCancelSignalReceiver() {
        if (cancelSignalReceiver != null) {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(cancelSignalReceiver);
            cancelSignalReceiver = null;
        }
    }

    /**
     * Creates the export service used to perform the export.
     *
     * @param updateCallback the callback for export status updates
     * @param appVersion     the application version to include in the export
     * @return a configured export service
     */
    private ExportService getExportService(
            BiConsumer<Integer, ExportStatus> updateCallback,
            String appVersion) {

        Context context = getApplicationContext();

        var db = DatabaseProvider.getInstance(this);
        var noteService = new NoteService(db);

        CryptoSecrets secrets = new AppSecurityService(context).getActualSecrets();
        AesCryptor cryptor = AesCryptorFactory.createAesGcmCryptor(secrets);

        var fileService = new FileService(context, db, cryptor, new FilesUtils());
        var statusHolder = new ExportStatusHolder(updateCallback);

        return new ExportService(
                secrets,
                appVersion,
                context,
                db,
                noteService,
                fileService,
                statusHolder
        );
    }

    /**
     * Creates an output destination for the export URI.
     *
     * @param parsedOutputUri the URI where the export will be written
     * @return the export output destination
     */
    ExportService.OutputDestination getExportOutputDestination(Uri parsedOutputUri) {
        return new ExportService.OutputDestination() {
            /**
             * Opens the export output stream.
             *
             * @return the opened output stream
             * @throws IOException if the output stream cannot be opened
             */
            @Override
            public OutputStream open() throws IOException {
                OutputStream outputStream = getContentResolver().openOutputStream(parsedOutputUri);

                if (outputStream == null) {
                    throw new IOException("Could not open export output stream for URI: "
                            + outputUri);
                }

                return outputStream;
            }

            /**
             * Removes an incomplete export.
             *
             * @throws IOException if the incomplete export cannot be removed
             */
            @Override
            public void rollback() throws IOException {
                if (!DocumentsContract.deleteDocument(getContentResolver(), parsedOutputUri)) {
                    throw new IOException("Failed to remove incomplete export: " + outputUri);
                }
            }
        };
    }
}
