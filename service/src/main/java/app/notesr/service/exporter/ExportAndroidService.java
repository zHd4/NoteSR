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

public final class ExportAndroidService extends AndroidService implements Runnable {

    public static final String BROADCAST_ACTION = "export_data_broadcast";
    public static final String EXTRA_APP_VERSION = "app_version";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_PROGRESS = "progress";
    public static final String EXTRA_OUTPUT_PATH = "output_path";
    public static final String CANCEL_EXPORT_SIGNAL = "cancel_export_signal";
    private static final String CHANNEL_ID = "export_service_channel";
    private static final String CHANNEL_NAME = "Export Service Channel";

    public static final Set<ExportStatus> FINISH_STATUSES = Set.of(
            ExportStatus.DONE,
            ExportStatus.CANCELED,
            ExportStatus.ERROR
    );

    private String appVersion;

    @Setter(AccessLevel.PACKAGE)
    private String outputUri;

    @Setter(AccessLevel.PACKAGE)
    private ExportService exportService;

    @Nullable
    private BroadcastReceiver cancelSignalReceiver;

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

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

    @NonNull
    @Override
    protected AndroidServiceEntry getEntry(String payload, String state) {
        return entryBuilder(ExportAndroidServiceStarter.class)
                .autoStart(false) // TODO: Temporary disabled, will be enabled after revision of startup mechanism
                .requiresAuth(true)
                .payload(payload)
                .build();
    }

    private String getPayload() {
        return getPlainJson(new ObjectMapper(),
                new ExportAndroidServiceStarter.Payload(appVersion, outputUri));
    }

    void onStatusUpdateCallback(Integer progress, ExportStatus status) {
        sendStatusBroadcast(progress, status);
    }

    void sendStatusBroadcast(Integer progress, ExportStatus status) {
        var broadcast = new Intent(BROADCAST_ACTION)
                .putExtra(EXTRA_STATUS, status)
                .putExtra(EXTRA_PROGRESS, progress);

        LocalBroadcastManager.getInstance(this).sendBroadcast(broadcast);
    }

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

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
    }

    void registerCancelSignalReceiver() {
        cancelSignalReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                exportService.cancel();
            }
        };

        LocalBroadcastManager.getInstance(this).registerReceiver(
                cancelSignalReceiver, new IntentFilter(CANCEL_EXPORT_SIGNAL));
    }

    void unregisterCancelSignalReceiver() {
        if (cancelSignalReceiver != null) {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(cancelSignalReceiver);
            cancelSignalReceiver = null;
        }
    }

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

    ExportService.OutputDestination getExportOutputDestination(Uri parsedOutputUri) {
        return new ExportService.OutputDestination() {
            @Override
            public OutputStream open() throws IOException {
                OutputStream outputStream = getContentResolver().openOutputStream(parsedOutputUri);

                if (outputStream == null) {
                    throw new IOException("Could not open export output stream for URI: "
                            + outputUri);
                }

                return outputStream;
            }

            @Override
            public void rollback() throws IOException {
                if (!DocumentsContract.deleteDocument(getContentResolver(), parsedOutputUri)) {
                    throw new IOException("Failed to remove incomplete export: " + outputUri);
                }
            }
        };
    }
}
