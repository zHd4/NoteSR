/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.file.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.widget.EditText;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import app.notesr.R;
import app.notesr.activity.DialogFactory;
import app.notesr.data.model.FileInfo;
import app.notesr.di.service.file.FileServiceModule;
import app.notesr.di.service.security.AppSecurityServiceModule;
import app.notesr.di.util.ActivityUtilsModule;
import app.notesr.di.util.DialogFactoryModule;
import app.notesr.service.file.FileService;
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

import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
@HiltAndroidTest
@UninstallModules({
        FileServiceModule.class,
        AppSecurityServiceModule.class,
        ActivityUtilsModule.class,
        DialogFactoryModule.class
})
public class OpenTextFileActivityTest {
    private static final String FILE_ID = "test-file-id";
    private static final String FILE_NAME = "test.txt";
    private static final String FILE_CONTENT = "Text file content";
    private static final long UI_TIMEOUT_MILLIS = 5000;

    @Rule
    public HiltAndroidRule hiltRule = new HiltAndroidRule(this);

    @BindValue
    FileService fileService = mock(FileService.class);

    @BindValue
    AppSecurityService appSecurityService = mock(AppSecurityService.class);

    @BindValue
    ActivityUtils activityUtils = mock(ActivityUtils.class);

    @BindValue
    DialogFactory dialogFactory = mock(DialogFactory.class);

    private Context context;

    @Before
    public void setUp() {
        hiltRule.inject();
        context = ApplicationProvider.getApplicationContext();
        when(appSecurityService.isAuthConfigured()).thenReturn(true);
    }

    @Test
    public void testFileContentIsDisplayedAndReadOnly() throws Exception {
        FileInfo fileInfo = createFileInfo(32L);
        when(fileService.read(FILE_ID)).thenReturn(FILE_CONTENT.getBytes());

        try (ActivityScenario<OpenTextFileActivity> scenario =
                     ActivityScenario.launch(createIntent(fileInfo))) {
            EditText contentView = waitForFileContent(scenario, FILE_CONTENT);
            AtomicReference<TextView> errorViewReference = new AtomicReference<>();

            scenario.onActivity(activity -> errorViewReference.set(
                    activity.findViewById(R.id.error_message_text_view)));

            assertNotNull("Text file content view should be available", contentView);
            assertTrue("Text file content should be selectable",
                    contentView.isTextSelectable());
            assertNotNull("Text file error message view should be available",
                    errorViewReference.get());
            assertEquals("No error should be shown when file content loads",
                    "", errorViewReference.get().getText().toString());
            verify(fileService).read(FILE_ID);
        }
    }

    @Test
    public void testOversizedFileShowsErrorWithoutReadingContent() throws Exception {
        FileInfo fileInfo = createFileInfo(Long.MAX_VALUE);

        try (ActivityScenario<OpenTextFileActivity> scenario =
                     ActivityScenario.launch(createIntent(fileInfo))) {
            TextView errorView = waitForOversizedFileError(scenario);
            AtomicReference<EditText> contentViewReference = new AtomicReference<>();

            scenario.onActivity(activity -> contentViewReference.set(
                    activity.findViewById(R.id.file_content_edit_text_view)));

            assertNotNull("Text file content view should remain available",
                    contentViewReference.get());
            assertEquals("Oversized file content should remain empty",
                    "", contentViewReference.get().getText().toString());
            assertEquals("Oversized file should show the load failure message",
                    context.getString(R.string.failed_to_load_the_file),
                    errorView.getText().toString());
            verify(fileService, never()).read(FILE_ID);
        }
    }

    private Intent createIntent(FileInfo fileInfo) {
        return new Intent(context, OpenTextFileActivity.class)
                .putExtra(FileViewerActivityBase.EXTRA_FILE_INFO, fileInfo);
    }

    private FileInfo createFileInfo(long size) {
        FileInfo fileInfo = new FileInfo();

        fileInfo.setId(FILE_ID);
        fileInfo.setNoteId("test-note-id");
        fileInfo.setSize(size);
        fileInfo.setName(FILE_NAME);

        return fileInfo;
    }

    private EditText waitForFileContent(
            ActivityScenario<OpenTextFileActivity> scenario,
            String expectedContent) {
        AtomicReference<EditText> contentViewReference = new AtomicReference<>();
        long deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MILLIS;

        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                EditText contentView = activity.findViewById(
                        R.id.file_content_edit_text_view);

                if (contentView != null
                        && expectedContent.contentEquals(contentView.getText())) {
                    contentViewReference.set(contentView);
                }
            });

            if (contentViewReference.get() != null) {
                return contentViewReference.get();
            }

            SystemClock.sleep(50);
        }

        assertEquals("Text file content should load before the UI timeout",
                expectedContent, contentViewReference.get() == null
                        ? "" : contentViewReference.get().getText().toString());

        return contentViewReference.get();
    }

    private TextView waitForOversizedFileError(ActivityScenario<OpenTextFileActivity> scenario) {
        AtomicReference<TextView> errorViewReference = new AtomicReference<>();
        long deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MILLIS;

        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                TextView errorView = activity.findViewById(R.id.error_message_text_view);

                if (errorView != null && errorView.getText().length() > 0) {
                    errorViewReference.set(errorView);
                }
            });

            if (errorViewReference.get() != null) {
                return errorViewReference.get();
            }

            SystemClock.sleep(50);
        }

        assertNotNull("Oversized file error should appear before the UI timeout",
                errorViewReference.get());

        return errorViewReference.get();
    }
}
