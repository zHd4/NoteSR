/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static java.util.Objects.requireNonNull;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.provider.DocumentsContract;

import androidx.core.app.NotificationCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

@ExtendWith(MockitoExtension.class)
class ExportAndroidServiceTest {

    private static final String OUTPUT_URI = "content://test.provider/export/1";

    @Mock
    private Context context;

    @Mock
    private Intent intent;

    @Mock
    private ExportService exportService;

    @Mock
    private LocalBroadcastManager localBroadcastManager;

    @Mock
    private ContentResolver contentResolver;

    private ExportAndroidService service;

    @BeforeEach
    void setUp() {
        service = spy(new ExportAndroidService());
        service.setOutputUri(OUTPUT_URI);
        service.setExportService(exportService);
    }

    @Test
    void testRunOrchestratesExportAndCleansUp() {
        Uri uri = mock(Uri.class);

        ExportService.OutputDestination destination =
                mock(ExportService.OutputDestination.class);

        try (MockedStatic<Uri> uriMock = mockStatic(Uri.class)) {
            uriMock.when(() -> Uri.parse(OUTPUT_URI)).thenReturn(uri);

            doNothing().when(service).registerCancelSignalReceiver();
            doReturn(destination).when(service).getExportOutputDestination(uri);
            doNothing().when(service).unregisterCancelSignalReceiver();
            doNothing().when(service).stopService();

            service.run();

            verify(service).getExportOutputDestination(uri);
            verify(exportService).doExport(destination);

            InOrder inOrder = inOrder(service, exportService);
            inOrder.verify(service).registerCancelSignalReceiver();
            inOrder.verify(exportService).doExport(destination);
            inOrder.verify(service).unregisterCancelSignalReceiver();
            inOrder.verify(service).stopService();
        }
    }

    @Test
    void testRunCleansUpWhenExportFails() {
        Uri uri = mock(Uri.class);
        ExportService.OutputDestination destination =
                mock(ExportService.OutputDestination.class);
        RuntimeException failure = new RuntimeException("export failed");

        try (MockedStatic<Uri> uriMock = mockStatic(Uri.class)) {
            uriMock.when(() -> Uri.parse(OUTPUT_URI)).thenReturn(uri);

            doNothing().when(service).registerCancelSignalReceiver();
            doReturn(destination).when(service).getExportOutputDestination(uri);
            doNothing().when(service).unregisterCancelSignalReceiver();
            doNothing().when(service).stopService();
            doThrow(failure).when(exportService).doExport(destination);

            RuntimeException thrown = assertThrows(RuntimeException.class, service::run,
                    "Export failure should propagate out of run()");

            assertSame(failure, thrown, "Original export failure should be rethrown");
            verify(service).getExportOutputDestination(uri);

            InOrder inOrder = inOrder(service, exportService);
            inOrder.verify(service).registerCancelSignalReceiver();
            inOrder.verify(exportService).doExport(destination);
            inOrder.verify(service).unregisterCancelSignalReceiver();
            inOrder.verify(service).stopService();
        }
    }

    @Test
    void testCancelSignalReceiverForwardsCancellation() {
        List<Object> constructorArgs = new ArrayList<>();

        try (MockedStatic<LocalBroadcastManager> broadcastMock =
                     mockStatic(LocalBroadcastManager.class);
             MockedConstruction<IntentFilter> filterMock =
                     mockConstruction(IntentFilter.class,
                             (mock, constructionContext) ->
                                     constructorArgs.addAll(constructionContext.arguments()))) {

            broadcastMock.when(() -> LocalBroadcastManager.getInstance(any(Context.class)))
                    .thenReturn(localBroadcastManager);

            service.registerCancelSignalReceiver();

            assertEquals(1, filterMock.constructed().size(),
                    "Exactly one cancellation intent filter should be constructed");
            assertEquals(ExportAndroidService.CANCEL_EXPORT_SIGNAL, constructorArgs.get(0),
                    "Cancellation receiver should listen for the export"
                            + " cancellation signal");

            ArgumentCaptor<BroadcastReceiver> receiverCaptor =
                    ArgumentCaptor.forClass(BroadcastReceiver.class);
            verify(localBroadcastManager).registerReceiver(
                    receiverCaptor.capture(), any(IntentFilter.class));

            receiverCaptor.getValue().onReceive(context, null);
            verify(exportService).cancel();

            service.unregisterCancelSignalReceiver();
            verify(localBroadcastManager).unregisterReceiver(same(receiverCaptor.getValue()));

            service.unregisterCancelSignalReceiver();
            verify(localBroadcastManager, times(1)).unregisterReceiver(any());
        }
    }

    @Test
    void testSendStatusBroadcast() {
        List<Object> constructorArgs = new ArrayList<>();

        try (MockedStatic<LocalBroadcastManager> broadcastMock =
                     mockStatic(LocalBroadcastManager.class);
             MockedConstruction<Intent> intentMock = mockConstruction(Intent.class,
                     (mock, constructionContext) -> {
                         constructorArgs.addAll(constructionContext.arguments());
                         when(mock.putExtra(anyString(), any(Serializable.class)))
                                 .thenReturn(mock);
                     })) {

            broadcastMock.when(() -> LocalBroadcastManager.getInstance(any(Context.class)))
                    .thenReturn(localBroadcastManager);

            Integer progress = 42;
            service.sendStatusBroadcast(progress, ExportStatus.EXPORTING_DATA);

            assertEquals(1, intentMock.constructed().size(),
                    "Exactly one broadcast intent should be constructed");
            assertEquals(ExportAndroidService.BROADCAST_ACTION, constructorArgs.get(0),
                    "Broadcast intent should use the export broadcast action");

            Intent broadcast = intentMock.constructed().get(0);
            verify(broadcast).putExtra(ExportAndroidService.EXTRA_STATUS,
                    ExportStatus.EXPORTING_DATA);
            verify(broadcast).putExtra(ExportAndroidService.EXTRA_PROGRESS, progress);
            verify(localBroadcastManager).sendBroadcast(broadcast);
        }
    }

    @Test
    void testOnStatusUpdateCallbackDelegatesToBroadcast() {
        doNothing().when(service).sendStatusBroadcast(any(), any());

        service.onStatusUpdateCallback(7, ExportStatus.ENCRYPTING_DATA);

        verify(service).sendStatusBroadcast(7, ExportStatus.ENCRYPTING_DATA);
    }

    @Test
    void testStopServiceRemovesForegroundAndStops() {
        doNothing().when(service).stopForeground(anyInt());
        doNothing().when(service).stopSelf();

        service.stopService();

        verify(service).stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE);
        verify(service).stopSelf();
    }

    @Test
    void testDestinationOpensContentResolverStream() throws IOException {
        Uri uri = mock(Uri.class);
        ExportService.OutputDestination destination =
                service.getExportOutputDestination(uri);

        OutputStream stream = new ByteArrayOutputStream();
        doReturn(contentResolver).when(service).getContentResolver();
        when(contentResolver.openOutputStream(uri)).thenReturn(stream);

        assertSame(stream, destination.open(),
                "Destination should open the stream provided by the content resolver");
    }

    @Test
    void testDestinationOpenFailsOnNullStream() throws IOException {
        Uri uri = mock(Uri.class);
        ExportService.OutputDestination destination =
                service.getExportOutputDestination(uri);

        doReturn(contentResolver).when(service).getContentResolver();
        when(contentResolver.openOutputStream(uri)).thenReturn(null);

        IOException thrown = assertThrows(IOException.class, destination::open,
                "Opening a null output stream should raise IOException");
        assertTrue(requireNonNull(thrown.getMessage()).contains(OUTPUT_URI),
                "Exception message should mention the output URI");
    }

    @Test
    void testDestinationRollbackDeletesDocument() throws IOException {
        Uri uri = mock(Uri.class);
        ExportService.OutputDestination destination =
                service.getExportOutputDestination(uri);

        doReturn(contentResolver).when(service).getContentResolver();

        try (MockedStatic<DocumentsContract> documentsMock =
                     mockStatic(DocumentsContract.class)) {
            documentsMock.when(() -> DocumentsContract.deleteDocument(contentResolver, uri))
                    .thenReturn(true);

            destination.rollback();

            documentsMock.verify(
                    () -> DocumentsContract.deleteDocument(contentResolver, uri));
        }
    }

    @Test
    void testDestinationRollbackFailsWhenDeletionFails() {
        Uri uri = mock(Uri.class);
        ExportService.OutputDestination destination =
                service.getExportOutputDestination(uri);

        doReturn(contentResolver).when(service).getContentResolver();

        try (MockedStatic<DocumentsContract> documentsMock =
                     mockStatic(DocumentsContract.class)) {
            documentsMock.when(() -> DocumentsContract.deleteDocument(contentResolver, uri))
                    .thenReturn(false);

            IOException thrown = assertThrows(IOException.class, destination::rollback,
                    "Failed document deletion should raise IOException");
            assertTrue(requireNonNull(thrown.getMessage()).contains(OUTPUT_URI),
                    "Exception message should mention the output URI");
        }
    }

    @Test
    void testOnStartCommandRequiresAppVersion() {
        when(intent.getStringExtra(ExportAndroidService.EXTRA_APP_VERSION))
                .thenReturn(null);
        when(intent.getStringExtra(ExportAndroidService.EXTRA_OUTPUT_PATH))
                .thenReturn(OUTPUT_URI);

        NullPointerException thrown = assertThrows(NullPointerException.class,
                this::invokeOnStartCommand,
                "Missing app version should raise NullPointerException");
        assertTrue(requireNonNull(thrown.getMessage()).contains("App version"),
                "Exception message should mention the missing app version");
    }

    @Test
    void testOnStartCommandRequiresOutputPath() {
        when(intent.getStringExtra(ExportAndroidService.EXTRA_APP_VERSION))
                .thenReturn("1.0.0");
        when(intent.getStringExtra(ExportAndroidService.EXTRA_OUTPUT_PATH))
                .thenReturn(null);

        NullPointerException thrown = assertThrows(NullPointerException.class,
                this::invokeOnStartCommand,
                "Missing output path should raise NullPointerException");
        assertTrue(requireNonNull(thrown.getMessage()).contains("Output URI"),
                "Exception message should mention the missing output URI");
    }

    private void invokeOnStartCommand() {
        doReturn(mock(NotificationManager.class))
                .when(service).getSystemService(NotificationManager.class);

        try (MockedConstruction<NotificationChannel> channelMock =
                     mockConstruction(NotificationChannel.class);
             MockedConstruction<NotificationCompat.Builder> builderMock =
                     mockConstruction(NotificationCompat.Builder.class)) {
            service.onStartCommand(intent, 0, 1);
        }
    }
}