/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.exporter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Instrumentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.ActionBar;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import app.notesr.R;
import app.notesr.activity.note.list.NotesListActivity;
import app.notesr.core.util.FilesUtils;
import app.notesr.core.util.VersionFetcher;
import app.notesr.di.service.AndroidServiceRegistryModule;
import app.notesr.di.service.file.FileServiceModule;
import app.notesr.di.service.note.NoteServiceModule;
import app.notesr.di.service.security.AppSecurityServiceModule;
import app.notesr.di.util.ActivityUtilsModule;
import app.notesr.di.util.FilesUtilsModule;
import app.notesr.di.util.VersionFetcherModule;
import app.notesr.service.AndroidServiceRegistry;
import app.notesr.service.exporter.ExportAndroidService;
import app.notesr.service.exporter.ExportStatus;
import app.notesr.service.file.FileService;
import app.notesr.service.note.NoteService;
import app.notesr.service.security.AppSecurityService;
import app.notesr.util.ActivityUtils;
import dagger.hilt.android.testing.BindValue;
import dagger.hilt.android.testing.HiltAndroidRule;
import dagger.hilt.android.testing.HiltAndroidTest;
import dagger.hilt.android.testing.UninstallModules;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(AndroidJUnit4.class)
@HiltAndroidTest
@UninstallModules({
        NoteServiceModule.class,
        FileServiceModule.class,
        AndroidServiceRegistryModule.class,
        AppSecurityServiceModule.class,
        ActivityUtilsModule.class,
        FilesUtilsModule.class,
        VersionFetcherModule.class
})
public class ExportActivityTest {
    private static final long UI_TIMEOUT_MILLIS = 5000;

    @Rule
    public HiltAndroidRule hiltRule = new HiltAndroidRule(this);

    @BindValue
    NoteService noteService = mock(NoteService.class);

    @BindValue
    FileService fileService = mock(FileService.class);

    @BindValue
    AndroidServiceRegistry serviceRegistry = mock(AndroidServiceRegistry.class);

    @BindValue
    AppSecurityService appSecurityService = mock(AppSecurityService.class);

    @BindValue
    ActivityUtils activityUtils = mock(ActivityUtils.class);

    @BindValue
    FilesUtils fileUtils = new FilesUtils();

    @BindValue
    VersionFetcher versionFetcher = mock(VersionFetcher.class);

    private Context context;

    @Before
    public void setUp() {
        hiltRule.inject();
        context = ApplicationProvider.getApplicationContext();

        when(appSecurityService.isAuthConfigured()).thenReturn(true);
        when(noteService.getCount()).thenReturn(1L);
        when(noteService.getAll()).thenReturn(List.of());
        when(fileService.getFilesCount()).thenReturn(3L);
        when(serviceRegistry.isServiceRunning(ExportAndroidService.class)).thenReturn(false);
    }

    @Test
    public void testIdleScreenShowsCountsAndExportAction() {
        try (ActivityScenario<ExportActivity> scenario = launchActivity()) {
            verify(noteService, timeout(UI_TIMEOUT_MILLIS)).getCount();
            verify(fileService, timeout(UI_TIMEOUT_MILLIS)).getFilesCount();

            InstrumentationRegistry.getInstrumentation().waitForIdleSync();

            scenario.onActivity(activity -> {
                ActionBar actionBar = activity.getSupportActionBar();
                assertNotNull("Export screen should have an action bar", actionBar);

                assertEquals("Idle screen should show the Export title",
                        context.getString(R.string.export), actionBar.getTitle());
                assertEquals(
                        "Idle screen should show the note count",
                        String.format(context.getString(R.string.d_notes), 1),
                        ((TextView) activity.findViewById(R.id.notes_count_view))
                                .getText().toString());
                assertEquals(
                        "Idle screen should show the file count",
                        String.format(context.getString(R.string.d_files), 3),
                        ((TextView) activity.findViewById(R.id.files_count_label))
                                .getText().toString());
                assertEquals("Idle screen should show the Export action",
                        context.getString(R.string.export),
                        ((Button) activity.findViewById(R.id.start_stop_export_button))
                                .getText().toString());
                assertEquals("Export status should initially be hidden", View.INVISIBLE,
                        activity.findViewById(R.id.export_status_view).getVisibility());
            });
        }
    }

    @Test
    public void testExportWithNoNotesShowsMessageWithoutStartingExport() {
        when(noteService.getCount()).thenReturn(0L);

        try (ActivityScenario<ExportActivity> scenario = launchActivity()) {
            scenario.onActivity(activity ->
                    activity.findViewById(R.id.start_stop_export_button).performClick());

            verify(activityUtils, timeout(UI_TIMEOUT_MILLIS)).showToastMessage(
                    eq(context.getString(R.string.no_notes)), eq(Toast.LENGTH_SHORT));
            verify(serviceRegistry, after(500).times(1))
                    .isServiceRunning(ExportAndroidService.class);
        }
    }

    @Test
    public void testRunningExportShowsProgressAndCancelAction() throws InterruptedException {
        when(serviceRegistry.isServiceRunning(ExportAndroidService.class)).thenReturn(true);

        CountDownLatch cancelReceived = new CountDownLatch(1);
        BroadcastReceiver cancelReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context broadcastContext, Intent intent) {
                cancelReceived.countDown();
            }
        };

        LocalBroadcastManager localBroadcastManager =
                LocalBroadcastManager.getInstance(context);
        localBroadcastManager.registerReceiver(
                cancelReceiver, new IntentFilter(ExportAndroidService.CANCEL_EXPORT_SIGNAL));

        try (ActivityScenario<ExportActivity> scenario = launchActivity()) {
            scenario.onActivity(activity -> {
                ActionBar actionBar = activity.getSupportActionBar();

                assertNotNull("Running export screen should have an action bar", actionBar);
                assertEquals("Running export should show the Exporting title",
                        context.getString(R.string.exporting), actionBar.getTitle());
                assertEquals("Running export should offer Cancel",
                        context.getString(R.string.cancel),
                        ((Button) activity.findViewById(R.id.start_stop_export_button))
                                .getText().toString());
            });

            sendStatus(ExportStatus.EXPORTING_DATA, 47);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();

            scenario.onActivity(activity -> {
                assertEquals("Progress bar should show 47 percent", 47,
                        ((ProgressBar) activity.findViewById(R.id.export_progress_bar))
                                .getProgress());
                assertEquals("Percentage label should show 47%", "47%",
                        ((TextView) activity.findViewById(R.id.export_percentage_view))
                                .getText().toString());
                assertEquals("Export status should show data export",
                        context.getString(R.string.exporting_data),
                        ((TextView) activity.findViewById(R.id.export_status_view))
                                .getText().toString());
                assertEquals("Percentage label should be visible", View.VISIBLE,
                        activity.findViewById(R.id.export_percentage_view).getVisibility());
            });

            scenario.onActivity(activity ->
                    activity.findViewById(R.id.start_stop_export_button).performClick());

            assertTrue("Cancel signal should be sent",
                    cancelReceived.await(UI_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS));
            scenario.onActivity(activity ->
                    assertFalse("Cancel button should be disabled after tapping",
                            activity.findViewById(R.id.start_stop_export_button)
                                    .isEnabled()));
        } finally {
            localBroadcastManager.unregisterReceiver(cancelReceiver);
        }
    }

    @Test
    public void testPublishingStatusDisablesCancelButton() {
        when(serviceRegistry.isServiceRunning(ExportAndroidService.class)).thenReturn(true);

        try (ActivityScenario<ExportActivity> scenario = launchActivity()) {
            sendStatus(ExportStatus.PUBLISHING_OUTPUT, 90);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();

            scenario.onActivity(activity -> {
                assertEquals("Publishing status should show the saving label",
                        context.getString(R.string.publishing_export),
                        ((TextView) activity.findViewById(R.id.export_status_view))
                                .getText().toString());
                assertFalse("Cancel button should be disabled while publishing",
                        activity.findViewById(R.id.start_stop_export_button).isEnabled());
            });
        }
    }

    @Test
    public void testRemainingRunningStatusesShowTheirLabels() {
        ExportStatus[] statuses = {
                ExportStatus.INITIALIZING,
                ExportStatus.ENCRYPTING_DATA,
                ExportStatus.WIPING_TEMP_DATA,
                ExportStatus.CANCELLING
        };

        int[] labelResources = {
                R.string.initializing,
                R.string.encrypting_data,
                R.string.wiping_temp_data,
                R.string.cancelling
        };

        try (ActivityScenario<ExportActivity> scenario = launchActivity()) {
            for (int i = 0; i < statuses.length; i++) {
                ExportStatus status = statuses[i];

                sendStatus(status, 25);
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();

                int labelResource = labelResources[i];

                scenario.onActivity(activity -> {
                    TextView statusView = activity.findViewById(R.id.export_status_view);
                    assertEquals("Status label should match " + status,
                            context.getString(labelResource),
                            statusView.getText().toString());
                    assertEquals("Status label should be visible for " + status,
                            View.VISIBLE, statusView.getVisibility());
                    assertEquals("Progress should update for " + status, 25,
                            ((ProgressBar) activity.findViewById(R.id.export_progress_bar))
                                    .getProgress());
                });
            }
        }
    }

    @Test
    public void testSuccessfulCompletionShowsMessageAndReturnsToNotes() {
        assertCompletionNavigatesToNotes(ExportStatus.DONE, R.string.exported);
    }

    @Test
    public void testFailedCompletionShowsMessageAndReturnsToNotes() {
        assertCompletionNavigatesToNotes(ExportStatus.ERROR, R.string.export_failed);
    }

    @Test
    public void testCanceledCompletionNavigatesWithoutShowingResultToast() {
        assertCompletionNavigatesToNotes(ExportStatus.CANCELED, null);
    }

    @Test
    public void testDuplicateCompletionIsHandledOnlyOnce() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Instrumentation.ActivityMonitor notesActivityMonitor = instrumentation.addMonitor(
                NotesListActivity.class.getName(), null, true);

        try (ActivityScenario<ExportActivity> scenario = launchActivity()) {
            sendStatusImmediately(ExportStatus.DONE, 0);
            sendStatusImmediately(ExportStatus.DONE, 0);

            instrumentation.waitForIdleSync();

            assertEquals("Duplicate completion should navigate to notes only once",
                    1, notesActivityMonitor.getHits());
            verify(activityUtils, after(500).times(1)).showToastMessage(
                    eq(context.getString(R.string.exported)), eq(Toast.LENGTH_LONG));
        } finally {
            instrumentation.removeMonitor(notesActivityMonitor);
        }
    }

    private void assertCompletionNavigatesToNotes(ExportStatus status, Integer messageResource) {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Instrumentation.ActivityMonitor notesActivityMonitor = instrumentation.addMonitor(
                NotesListActivity.class.getName(), null, true);

        try (ActivityScenario<ExportActivity> scenario = launchActivity()) {
            sendStatus(status, 0);

            instrumentation.waitForMonitorWithTimeout(
                    notesActivityMonitor, UI_TIMEOUT_MILLIS);

            assertTrue("Completion " + status + " should return to the notes list",
                    notesActivityMonitor.getHits() > 0);
            if (messageResource == null) {
                verify(activityUtils, after(500).never())
                        .showToastMessage(anyString(), anyInt());
            } else {
                verify(activityUtils, timeout(UI_TIMEOUT_MILLIS)).showToastMessage(
                        eq(context.getString(messageResource)), eq(Toast.LENGTH_LONG));
            }
        } finally {
            instrumentation.removeMonitor(notesActivityMonitor);
        }
    }

    private ActivityScenario<ExportActivity> launchActivity() {
        return ActivityScenario.launch(new Intent(context, ExportActivity.class));
    }

    private void sendStatus(ExportStatus status, int progress) {
        sendStatusImmediately(status, progress);
        SystemClock.sleep(100);
    }

    private void sendStatusImmediately(ExportStatus status, int progress) {
        Intent statusIntent = new Intent(ExportAndroidService.BROADCAST_ACTION)
                .putExtra(ExportAndroidService.EXTRA_STATUS, status)
                .putExtra(ExportAndroidService.EXTRA_PROGRESS, progress);
        LocalBroadcastManager.getInstance(context).sendBroadcast(statusIntent);
    }
}
