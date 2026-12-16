/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.security;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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
import android.os.Build;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;

import app.notesr.R;
import app.notesr.activity.DialogFactory;
import app.notesr.core.security.SecretCache;
import app.notesr.core.util.KeyUtils;
import app.notesr.di.migration.MigrationModule;
import app.notesr.di.service.security.AppSecurityServiceModule;
import app.notesr.di.util.ActivityUtilsModule;
import app.notesr.di.util.DialogFactoryModule;
import app.notesr.service.migration.DataVersionManager;
import app.notesr.service.security.AppSecurityService;
import app.notesr.util.ActivityUtils;
import dagger.hilt.android.testing.BindValue;
import dagger.hilt.android.testing.HiltAndroidRule;
import dagger.hilt.android.testing.HiltAndroidTest;
import dagger.hilt.android.testing.UninstallModules;

@RunWith(AndroidJUnit4.class)
@HiltAndroidTest
@UninstallModules({
        AppSecurityServiceModule.class,
        MigrationModule.class,
        ActivityUtilsModule.class,
        DialogFactoryModule.class
})
public class SetupKeyActivityTest {
    private static final byte[] GENERATED_KEY = createTestKey();
    private static final long UI_TIMEOUT_MILLIS = 5000;

    @Rule
    public HiltAndroidRule hiltRule = new HiltAndroidRule(this);

    @BindValue
    AppSecurityService appSecurityService = mock(AppSecurityService.class);

    @BindValue
    DataVersionManager dataVersionManager = mock(DataVersionManager.class);

    @BindValue
    ActivityUtils activityUtils = mock(ActivityUtils.class);

    @BindValue
    DialogFactory dialogFactory = mock(DialogFactory.class);

    private Context context;
    private AlertDialog alertDialog;

    @Before
    public void setUp() {
        hiltRule.inject();
        context = ApplicationProvider.getApplicationContext();
        SecretCache.clear();

        when(appSecurityService.generateMasterKey()).thenReturn(GENERATED_KEY.clone());

        AlertDialog.Builder dialogBuilder = mock(AlertDialog.Builder.class);
        alertDialog = mock(AlertDialog.class);

        when(dialogFactory.getThemedAlertDialogBuilder(anyInt())).thenReturn(dialogBuilder);
        when(dialogBuilder.setTitle(anyInt())).thenReturn(dialogBuilder);
        when(dialogBuilder.setPositiveButton(eq(R.string.yes),
                any(DialogInterface.OnClickListener.class))).thenReturn(dialogBuilder);
        when(dialogBuilder.setNegativeButton(eq(R.string.no),
                any(DialogInterface.OnClickListener.class))).thenReturn(dialogBuilder);
        when(dialogBuilder.create()).thenReturn(alertDialog);
    }

    @After
    public void tearDown() {
        SecretCache.clear();
    }

    @Test
    public void testFirstRunDisplaysGeneratedKeyAndControls() {
        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.FIRST_RUN))) {
            scenario.onActivity(activity -> {
                TextView keyView = activity.findViewById(R.id.hexKey);

                Button copyButton = activity.findViewById(R.id.copyHexKey);
                Button importButton = activity.findViewById(R.id.importHexKey);
                Button nextButton = activity.findViewById(R.id.next);

                assertEquals("Generated key should be displayed as hexadecimal",
                        new String(KeyUtils.getKeyHexFromKeyBytes(GENERATED_KEY)),
                        keyView.getText().toString());
                assertNotNull("Copy key button should be available", copyButton);
                assertNotNull("Import key button should be available", importButton);
                assertNotNull("Next button should be available", nextButton);
            });
        }
    }

    @Test
    public void testKeyViewIsAccessibilityDataSensitiveOnAndroid14() {
        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.FIRST_RUN))) {
            scenario.onActivity(activity -> {
                TextView keyView = activity.findViewById(R.id.hexKey);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    assertTrue("Displayed key should be accessibility data sensitive",
                            keyView.isAccessibilityDataSensitive());
                }
            });
        }
    }

    @Test
    public void testCopyButtonCopiesDisplayedKeyAndShowsToast() {
        String expectedKey = new String(KeyUtils.getKeyHexFromKeyBytes(GENERATED_KEY));

        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.FIRST_RUN))) {
            scenario.onActivity(activity -> {
                Button copyButton = activity.findViewById(R.id.copyHexKey);
                copyButton.performClick();

                verify(activityUtils).copyToClipboard(expectedKey);
                verify(activityUtils).showToastMessage(
                        activity.getString(R.string.copied), Toast.LENGTH_SHORT);
            });
        }
    }

    @Test
    public void testOverwriteWithZerosClearsAllCharactersInEditableText() {
        Editable editableKey = new SpannableStringBuilder(
                new String(KeyUtils.getKeyHexFromKeyBytes(GENERATED_KEY)));
        int keyLength = editableKey.length();

        SetupKeyActivity.overwriteWithZeros(editableKey);

        char[] zeroedKey = new char[keyLength];
        editableKey.getChars(0, keyLength, zeroedKey, 0);

        assertArrayEquals("Wiping should overwrite every displayed key character",
                new char[keyLength], zeroedKey);
    }

    @Test
    public void testImportButtonLaunchesImportActivityAndHandlesSuccessfulResult() {
        byte[] importedKey = new byte[48];
        for (int i = 0; i < importedKey.length; i++) {
            importedKey[i] = (byte) i;
        }

        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Instrumentation.ActivityMonitor importMonitor = instrumentation.addMonitor(
                ImportKeyActivity.class.getName(), null, false);

        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.REGENERATION))) {
            scenario.onActivity(activity ->
                    activity.findViewById(R.id.importHexKey).performClick());

            Activity importActivity = instrumentation.waitForMonitorWithTimeout(
                    importMonitor, UI_TIMEOUT_MILLIS);

            assertNotNull("Import button should launch ImportKeyActivity", importActivity);

            instrumentation.runOnMainSync(() -> {
                EditText keyField = importActivity.findViewById(R.id.importKeyField);
                Button importButton = importActivity.findViewById(R.id.importKeyButton);

                keyField.setText(new String(KeyUtils.getKeyHexFromKeyBytes(importedKey)));
                importButton.performClick();
            });

            scenario.onActivity(activity -> {
                assertArrayEquals("Successful import should replace the key used by setup",
                        importedKey, activity.getNewKey());
                assertFalse("Regeneration should remain open while confirmation is pending",
                        activity.isFinishing());
            });
            verify(alertDialog).show();
        } finally {
            instrumentation.removeMonitor(importMonitor);
        }
    }

    @Test
    public void testCanceledImportKeepsGeneratedKeyAndSetupOpen() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Instrumentation.ActivityMonitor importMonitor = instrumentation.addMonitor(
                ImportKeyActivity.class.getName(), null, false);

        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.REGENERATION))) {
            scenario.onActivity(activity ->
                    activity.findViewById(R.id.importHexKey).performClick());

            Activity importActivity = instrumentation.waitForMonitorWithTimeout(
                    importMonitor, UI_TIMEOUT_MILLIS);
            assertNotNull("Import button should launch ImportKeyActivity", importActivity);

            instrumentation.runOnMainSync(() ->
                    ((ImportKeyActivity) importActivity).getOnBackPressedDispatcher()
                            .onBackPressed());

            scenario.onActivity(activity -> {
                assertArrayEquals("Canceling import should preserve the generated key",
                        GENERATED_KEY, activity.getNewKey());
                assertFalse("Canceling import should leave key setup open",
                        activity.isFinishing());
            });
        } finally {
            instrumentation.removeMonitor(importMonitor);
        }
    }

    @Test
    public void testNextInRegenerationModeShowsConfirmationDialog() {
        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.REGENERATION))) {
            scenario.onActivity(activity -> {
                Button nextButton = activity.findViewById(R.id.next);
                nextButton.performClick();

                verify(dialogFactory).getThemedAlertDialogBuilder(
                        R.layout.dialog_secrets_rotation_warning);
                verify(alertDialog).show();
                assertFalse("Showing regeneration confirmation should not finish setup",
                        activity.isFinishing());
            });
        }
    }

    @Test
    public void testNextInFirstRunModeShowsKeyAlreadyExistsMessage() {
        when(appSecurityService.isKeyExists()).thenReturn(true);

        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.FIRST_RUN))) {
            scenario.onActivity(activity -> {
                Button nextButton = activity.findViewById(R.id.next);
                nextButton.performClick();

                verify(activityUtils).showToastMessage(
                        activity.getString(R.string.key_setup_key_already_exists),
                        Toast.LENGTH_SHORT);
                assertFalse("A rejected first-run setup should remain on the key screen",
                        activity.isFinishing());
            });
        }
    }

    @Test
    public void testNextInFirstRunModeShowsErrorForMalformedCachedPassword() {
        SecretCache.put(SetupKeyActivity.CACHE_KEY_PASSWORD, new byte[]{(byte) 0xc3});

        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.FIRST_RUN))) {
            scenario.onActivity(activity -> {
                Button nextButton = activity.findViewById(R.id.next);
                nextButton.performClick();

                verify(activityUtils).showToastMessage(
                        activity.getString(R.string.key_setup_error),
                        Toast.LENGTH_SHORT);
                assertFalse("Malformed password should leave setup open for recovery",
                        activity.isFinishing());
            });
        }
    }

    @Test
    public void testUnknownOptionsItemFallsBackToSuperclass() {
        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.REGENERATION))) {
            scenario.onActivity(activity -> {
                MenuItem unknownItem = mock(MenuItem.class);
                when(unknownItem.getItemId()).thenReturn(-1);

                assertFalse("Unknown menu items should not be handled by key setup",
                        activity.onOptionsItemSelected(unknownItem));
            });
        }
    }

    @Test
    public void testSystemBackFinishesAndWipesKeyAndFirstRunCache() {
        SecretCache.put(ImportKeyActivity.CACHE_KEY_HEX_KEY, new byte[]{5, 6, 7});
        SecretCache.put(SetupKeyActivity.CACHE_KEY_PASSWORD,
                "test password".getBytes(StandardCharsets.UTF_8));

        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.FIRST_RUN))) {
            scenario.onActivity(activity -> {
                TextView keyView = activity.findViewById(R.id.hexKey);

                assertTrue("Displayed key should use mutable editable text for wiping",
                        keyView.getText() instanceof Editable);

                activity.getOnBackPressedDispatcher().onBackPressed();

                assertTrue("System back should finish first-run key setup",
                        activity.isFinishing());
                assertEquals("Finishing should clear the displayed key",
                        "", keyView.getText().toString());
                assertFalse("Finishing first-run setup should clear the imported-key cache",
                        SecretCache.contains(ImportKeyActivity.CACHE_KEY_HEX_KEY));
                assertFalse("Finishing first-run setup should clear the password cache",
                        SecretCache.contains(SetupKeyActivity.CACHE_KEY_PASSWORD));

                activity.finish();

                assertTrue("Calling finish again should leave key setup finishing",
                        activity.isFinishing());
                assertEquals("Repeated finish should keep the key view empty",
                        "",
                        ((TextView) activity.findViewById(R.id.hexKey)).getText().toString());
            });
        }
    }

    @Test
    public void testHomeNavigationFinishesAndWipesRegenerationKey() {
        try (ActivityScenario<SetupKeyActivity> scenario =
                     ActivityScenario.launch(createSetupIntent(KeySetupMode.REGENERATION))) {
            scenario.onActivity(activity -> {
                MenuItem homeItem = mock(MenuItem.class);
                when(homeItem.getItemId()).thenReturn(android.R.id.home);

                assertTrue("Home navigation should be handled in regeneration mode",
                        activity.onOptionsItemSelected(homeItem));
                assertTrue("Home navigation should finish regeneration setup",
                        activity.isFinishing());
                assertEquals("Home navigation should wipe the displayed key",
                        "",
                        ((TextView) activity.findViewById(R.id.hexKey)).getText().toString());
            });
        }
    }

    private Intent createSetupIntent(KeySetupMode mode) {
        return new Intent(context, SetupKeyActivity.class)
                .putExtra(SetupKeyActivity.EXTRA_MODE, mode.getModeName());
    }

    private static byte[] createTestKey() {
        byte[] key = new byte[48];

        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) i;
        }

        return key;
    }
}
