/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.security;

import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;

import androidx.appcompat.app.AlertDialog;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;

import java.util.List;

import app.notesr.R;
import app.notesr.activity.DialogFactory;
import app.notesr.activity.note.list.NotesListActivity;
import app.notesr.core.security.SecretCache;
import app.notesr.di.service.note.NoteServiceModule;
import app.notesr.di.service.security.AppSecurityServiceModule;
import app.notesr.di.util.DialogFactoryModule;
import app.notesr.service.AndroidServiceEntry;
import app.notesr.service.AndroidServiceRegistry;
import app.notesr.service.note.NoteService;
import app.notesr.service.security.AppSecurityService;
import app.notesr.service.security.rotation.SecretsUpdateAndroidService;
import app.notesr.service.security.rotation.SecretsUpdateAndroidServiceStarter;
import dagger.hilt.android.testing.BindValue;
import dagger.hilt.android.testing.HiltAndroidRule;
import dagger.hilt.android.testing.HiltAndroidTest;
import dagger.hilt.android.testing.UninstallModules;

@RunWith(AndroidJUnit4.class)
@HiltAndroidTest
@UninstallModules({
        NoteServiceModule.class,
        AppSecurityServiceModule.class,
        DialogFactoryModule.class
})
public class SecretsUpdateActivityTest {

    @BindValue
    NoteService noteService = mock(NoteService.class);

    @BindValue
    AppSecurityService appSecurityService = mock(AppSecurityService.class);

    @BindValue
    DialogFactory dialogFactory = mock(DialogFactory.class);

    @Rule
    public HiltAndroidRule hiltRule = new HiltAndroidRule(this);

    private Context context;
    private Instrumentation instrumentation;
    private AlertDialog.Builder failureDialogBuilder;
    private AlertDialog failureDialog;

    @Before
    public void setUp() {
        hiltRule.inject();

        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();

        instrumentation.getUiAutomation().adoptShellPermissionIdentity();

        AndroidServiceRegistry registry = AndroidServiceRegistry.getInstance(context);
        AndroidServiceEntry entry = AndroidServiceEntry.builder()
                .serviceName(SecretsUpdateAndroidService.class.getSimpleName())
                .serviceClass(SecretsUpdateAndroidService.class)
                .starterClass(SecretsUpdateAndroidServiceStarter.class)
                .autoStart(true)
                .requiresAuth(true)
                .build();

        registry.register(entry);

        when(appSecurityService.isAuthConfigured()).thenReturn(true);
        when(noteService.getAll()).thenReturn(List.of());
        when(dialogFactory.getThemedProgressDialog(R.layout.progress_dialog_loading))
                .thenReturn(mock(AlertDialog.class));

        failureDialogBuilder = mock(AlertDialog.Builder.class);
        failureDialog = mock(AlertDialog.class);

        when(dialogFactory.getThemedAlertDialogBuilder(
                R.layout.dialog_secrets_update_failed)).thenReturn(failureDialogBuilder);
        when(failureDialogBuilder.setTitle(anyInt())).thenReturn(failureDialogBuilder);
        when(failureDialogBuilder.setCancelable(anyBoolean())).thenReturn(failureDialogBuilder);
        when(failureDialogBuilder.setPositiveButton(eq(R.string.ok),
                any(DialogInterface.OnClickListener.class))).thenReturn(failureDialogBuilder);
        when(failureDialogBuilder.create()).thenReturn(failureDialog);
    }

    @After
    public void tearDown() {
        AndroidServiceRegistry.getInstance(context).unregister(SecretsUpdateAndroidService.class);
        SecretCache.clear();
    }

    @Test
    public void secretsUpdateCompleteNavigatesToNotesListAndFinishes() {
        ActivityScenario<SecretsUpdateActivity> scenario =
                ActivityScenario.launch(SecretsUpdateActivity.class);

        try (scenario) {
            Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                    NotesListActivity.class.getName(), null, false);

            Intent intent = new Intent(SecretsUpdateAndroidService.BROADCAST_ACTION);
            intent.putExtra(SecretsUpdateAndroidService.EXTRA_COMPLETE, true);

            LocalBroadcastManager.getInstance(context)
                    .sendBroadcast(intent);

            Activity started = instrumentation.waitForMonitorWithTimeout(monitor, 20000);
            instrumentation.removeMonitor(monitor);

            assertNotNull("NotesListActivity should be started on secrets update complete",
                    started);
        }
    }

    @Test
    public void secretsUpdateFailedNavigatesToNotesListActivity() {
        ActivityScenario<SecretsUpdateActivity> scenario =
                ActivityScenario.launch(SecretsUpdateActivity.class);

        try (scenario) {
            Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                    NotesListActivity.class.getName(), null, false);

            Intent intent = new Intent(SecretsUpdateAndroidService.BROADCAST_ACTION);
            intent.putExtra(SecretsUpdateAndroidService.EXTRA_FAIL, true);

            LocalBroadcastManager.getInstance(context).sendBroadcast(intent);
            instrumentation.waitForIdleSync();

            ArgumentCaptor<DialogInterface.OnClickListener> listenerCaptor =
                    ArgumentCaptor.forClass(DialogInterface.OnClickListener.class);
            verify(dialogFactory).getThemedAlertDialogBuilder(
                    R.layout.dialog_secrets_update_failed);
            verify(failureDialogBuilder).setPositiveButton(eq(R.string.ok),
                    listenerCaptor.capture());
            verify(failureDialog).show();

            instrumentation.runOnMainSync(() -> listenerCaptor.getValue().onClick(
                    failureDialog, DialogInterface.BUTTON_POSITIVE));

            Activity started = instrumentation.waitForMonitorWithTimeout(monitor, 20000);
            instrumentation.removeMonitor(monitor);

            assertNotNull("NotesListActivity should be started when secrets update fails",
                    started);
        }
    }
}
