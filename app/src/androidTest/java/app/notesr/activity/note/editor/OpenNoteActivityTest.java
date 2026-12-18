/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.note.editor;

import static android.content.DialogInterface.BUTTON_NEGATIVE;
import static android.content.DialogInterface.BUTTON_NEUTRAL;
import static android.content.DialogInterface.BUTTON_POSITIVE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static java.util.Objects.requireNonNull;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import app.notesr.R;
import app.notesr.activity.DialogFactory;
import app.notesr.activity.file.FilesListActivity;
import app.notesr.data.model.Note;
import app.notesr.di.service.file.FileServiceModule;
import app.notesr.di.service.note.NoteServiceModule;
import app.notesr.di.service.security.AppSecurityServiceModule;
import app.notesr.di.util.DialogFactoryModule;
import app.notesr.service.file.FileService;
import app.notesr.service.note.NoteService;
import app.notesr.service.security.AppSecurityService;
import dagger.hilt.android.testing.BindValue;
import dagger.hilt.android.testing.HiltAndroidRule;
import dagger.hilt.android.testing.HiltAndroidTest;
import dagger.hilt.android.testing.UninstallModules;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;


@RunWith(AndroidJUnit4.class)
@HiltAndroidTest
@UninstallModules({
        NoteServiceModule.class,
        FileServiceModule.class,
        DialogFactoryModule.class,
        AppSecurityServiceModule.class
})
public class OpenNoteActivityTest {
    private static final String NOTE_ID = "test-note-id";
    private static final String NOTE_NAME = "Test note";
    private static final String NOTE_TEXT = "A **formatted** note";
    private static final String UPDATED_NOTE_NAME = "Updated note";
    private static final String UPDATED_NOTE_TEXT = "Updated note text";
    private static final long UI_TIMEOUT_MILLIS = 5000;

    @Rule
    public HiltAndroidRule hiltRule = new HiltAndroidRule(this);

    @BindValue
    NoteService noteService = mock(NoteService.class);

    @BindValue
    FileService fileService = mock(FileService.class);

    @BindValue
    DialogFactory dialogFactory = mock(DialogFactory.class);

    @BindValue
    AppSecurityService appSecurityService = mock(AppSecurityService.class);

    private Context context;

    @Before
    public void setUp() {
        hiltRule.inject();
        context = ApplicationProvider.getApplicationContext();

        when(appSecurityService.isAuthConfigured()).thenReturn(true);
        when(fileService.getFilesCount(anyString())).thenReturn(0L);
        when(fileService.getFilesInfo(anyString())).thenReturn(List.of());

        AlertDialog progressDialog = mock(AlertDialog.class);
        when(dialogFactory.getThemedProgressDialog(anyInt())).thenReturn(progressDialog);
    }

    @Test
    public void testExistingNoteDisplaysNoteAndEnablesExistingNoteActions() {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            Menu menu = createMenu(scenario);

            scenario.onActivity(activity -> {
                EditText name = activity.findViewById(R.id.noteNameField);
                EditText text = activity.findViewById(R.id.noteTextField);
                ActionBar actionBar = activity.getSupportActionBar();

                assertNotNull("Note name field should be present", name);
                assertNotNull("Note text field should be present", text);
                assertEquals("Existing note name should be loaded",
                        NOTE_NAME, name.getText().toString());
                assertEquals("Existing note text should be loaded",
                        NOTE_TEXT, text.getText().toString());
                assertNotNull("Editor should have an action bar", actionBar);
                assertEquals("Existing note should use the edit title",
                        context.getString(R.string.edit),
                        requireNonNull(actionBar.getTitle()).toString());
                assertTrue("Existing note name should be editable", name.isEnabled());
                assertEquals("Edit mode should show the text editor",
                        View.VISIBLE, text.getVisibility());
                assertEquals("Edit mode should hide the Markdown viewer",
                        View.GONE,
                        activity.findViewById(R.id.markdownViewerContainer).getVisibility());

                MenuItem filesButton = menu.findItem(R.id.openFilesListButton);
                MenuItem deleteButton = menu.findItem(R.id.deleteNoteButton);

                assertTrue("Existing note should enable its files action",
                        filesButton.isEnabled());
                assertTrue("Existing note should show its files action",
                        filesButton.isVisible());
                assertTrue("Existing note should enable its delete action",
                        deleteButton.isEnabled());
                assertTrue("Existing note should show its delete action",
                        deleteButton.isVisible());
                assertFalse("Save action should be hidden before edits",
                        menu.findItem(R.id.saveNoteButton).isVisible());

                assertEquals("Name field should disable personalized learning",
                        android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
                        name.getImeOptions()
                                & android.view.inputmethod.EditorInfo
                                .IME_FLAG_NO_PERSONALIZED_LEARNING);
                assertEquals("Text field should disable personalized learning",
                        android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
                        text.getImeOptions()
                                & android.view.inputmethod.EditorInfo
                                .IME_FLAG_NO_PERSONALIZED_LEARNING);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    assertTrue("Note name should be accessibility data sensitive",
                            name.isAccessibilityDataSensitive());
                    assertTrue("Note text should be accessibility data sensitive",
                            text.isAccessibilityDataSensitive());
                }
            });
        }
    }

    @Test
    public void testNewNoteStartsBlankAndHidesExistingNoteActions() {
        when(noteService.get(null)).thenReturn(null);

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(null)) {
            waitForEditor(scenario, "");
            Menu menu = createMenu(scenario);

            scenario.onActivity(activity -> {
                ActionBar actionBar = activity.getSupportActionBar();

                MenuItem filesButton = menu.findItem(R.id.openFilesListButton);
                MenuItem deleteButton = menu.findItem(R.id.deleteNoteButton);

                assertNotNull("New note should have an action bar", actionBar);
                assertEquals("New note should use the new-note title",
                        context.getString(R.string.new_note),
                        requireNonNull(actionBar.getTitle()).toString());
                assertEquals("New note name should start blank", "",
                        ((EditText) activity.findViewById(R.id.noteNameField))
                                .getText().toString());
                assertEquals("New note text should start blank", "",
                        ((EditText) activity.findViewById(R.id.noteTextField))
                                .getText().toString());
                assertFalse("New note should disable its files action",
                        filesButton.isEnabled());
                assertFalse("New note should hide its files action",
                        filesButton.isVisible());
                assertFalse("New note should disable its delete action",
                        deleteButton.isEnabled());
                assertFalse("New note should hide its delete action",
                        deleteButton.isVisible());
            });
        }
    }

    @Test
    public void testModeMenuSwitchesBetweenEditAndMarkdownViews() {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            Menu menu = createMenu(scenario);

            scenario.onActivity(activity ->
                    assertTrue("Mode menu action should be handled",
                            menu.performIdentifierAction(R.id.changeOpenModeButton, 0)));

            clickPopupItem(context.getString(R.string.view_markdown));

            scenario.onActivity(activity -> {
                EditText name = activity.findViewById(R.id.noteNameField);
                EditText text = activity.findViewById(R.id.noteTextField);

                TextView markdown = activity.findViewById(R.id.markdownViewer);

                assertFalse("Markdown view should make the name read-only",
                        name.isEnabled());
                assertEquals("Markdown view should hide the text editor",
                        View.GONE, text.getVisibility());
                assertEquals("Markdown view should show the rendered content",
                        View.VISIBLE,
                        activity.findViewById(R.id.markdownViewerContainer).getVisibility());
                assertTrue("Markdown view should render the note text",
                        markdown.getText().toString().contains("formatted"));

                ActionBar actionBar = requireNonNull(activity.getSupportActionBar());
                String actionBarTitle = requireNonNull(actionBar.getTitle()).toString();

                assertEquals("Markdown view should update the action-bar title",
                        context.getString(R.string.view_markdown), actionBarTitle);
            });

            scenario.onActivity(activity ->
                    assertTrue("Mode menu should remain available in Markdown view",
                            menu.performIdentifierAction(R.id.changeOpenModeButton, 0)));

            clickPopupItem(context.getString(R.string.edit));

            scenario.onActivity(activity -> {
                assertTrue("Edit mode should make the name editable",
                        activity.findViewById(R.id.noteNameField).isEnabled());
                assertEquals("Edit mode should show the text editor",
                        View.VISIBLE, activity.findViewById(R.id.noteTextField).getVisibility());
                assertEquals("Edit mode should hide the Markdown viewer",
                        View.GONE,
                        activity.findViewById(R.id.markdownViewerContainer).getVisibility());

                ActionBar actionBar = requireNonNull(activity.getSupportActionBar());
                String actionBarTitle = requireNonNull(actionBar.getTitle()).toString();

                assertEquals("Edit mode should restore the action-bar title",
                        context.getString(R.string.edit),
                        actionBarTitle);
            });
        }
    }

    @Test
    public void testSaveActionAppearsForValidChangesAndSavesNote() {
        when(noteService.get(null)).thenReturn(null);

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(null)) {
            waitForEditor(scenario, "");
            Menu menu = createMenu(scenario);

            scenario.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.noteNameField)).setText(UPDATED_NOTE_NAME);
                ((EditText) activity.findViewById(R.id.noteTextField)).setText(UPDATED_NOTE_TEXT);

                assertTrue("Save action should appear after valid note changes",
                        menu.findItem(R.id.saveNoteButton).isVisible());
                assertTrue("Save action should handle a valid save request",
                        menu.performIdentifierAction(R.id.saveNoteButton, 0));
                assertTrue("Saving a note should finish the editor",
                        activity.isFinishing());
            });

            verify(noteService, timeout(UI_TIMEOUT_MILLIS)).save(
                    argThat(note ->
                            UPDATED_NOTE_NAME.equals(note.getName())
                                    && UPDATED_NOTE_TEXT.equals(note.getText())));
        }
    }

    @Test
    public void testInvalidChangesHideSaveActionAndExitWithoutPrompt() {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            Menu menu = createMenu(scenario);

            scenario.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.noteNameField)).setText("  ");
                ((EditText) activity.findViewById(R.id.noteTextField)).setText("Updated text");

                assertFalse("Save action should stay hidden when the name is blank",
                        menu.findItem(R.id.saveNoteButton).isVisible());

                activity.getOnBackPressedDispatcher().onBackPressed();

                assertTrue("Invalid note changes should close"
                        + " without a confirmation dialog", activity.isFinishing());
                verify(noteService, timeout(1000).times(0)).save(
                        any(Note.class));
            });
        }
    }

    @Test
    public void testBackWithoutChangesFinishesWithoutSaving() {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);

            scenario.onActivity(activity -> {
                activity.getOnBackPressedDispatcher().onBackPressed();

                assertTrue("Back should close an unchanged note", activity.isFinishing());
            });

            verify(noteService, timeout(1000).times(0)).save(
                    any(Note.class));
        }
    }

    @Test
    public void testBackConfirmationSavesWhenSaveIsChosen() {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());
        AlertDialog.Builder builder = mockUnsavedChangesDialog();

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            createMenu(scenario);

            scenario.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.noteNameField))
                        .setText(UPDATED_NOTE_NAME);
                activity.getOnBackPressedDispatcher().onBackPressed();

                ArgumentCaptor<DialogInterface.OnClickListener> listener =
                        ArgumentCaptor.forClass(DialogInterface.OnClickListener.class);
                verify(builder).setPositiveButton(eq(R.string.save), listener.capture());
                listener.getValue().onClick(mock(DialogInterface.class), BUTTON_POSITIVE);

                assertTrue("Choosing save should close the editor",
                        activity.isFinishing());
            });

            verify(noteService, timeout(UI_TIMEOUT_MILLIS)).save(
                    argThat(note ->
                            UPDATED_NOTE_NAME.equals(note.getName())));
        }
    }

    @Test
    public void testBackConfirmationCanDiscardChangesOrCancel() {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());
        AlertDialog.Builder builder = mockUnsavedChangesDialog();

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            createMenu(scenario);

            scenario.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.noteNameField))
                        .setText(UPDATED_NOTE_NAME);
                activity.getOnBackPressedDispatcher().onBackPressed();

                ArgumentCaptor<DialogInterface.OnClickListener> discardListener =
                        ArgumentCaptor.forClass(DialogInterface.OnClickListener.class);
                verify(builder).setNeutralButton(eq(R.string.dont_save),
                        discardListener.capture());
                discardListener.getValue().onClick(mock(DialogInterface.class), BUTTON_NEUTRAL);

                assertTrue("Choosing don't save should close the editor",
                        activity.isFinishing());
                verify(noteService, timeout(1000).times(0)).save(
                        any(Note.class));
            });
        }

        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());
        AlertDialog.Builder cancelBuilder = mockUnsavedChangesDialog();

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            createMenu(scenario);

            scenario.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.noteNameField))
                        .setText(UPDATED_NOTE_NAME);
                activity.getOnBackPressedDispatcher().onBackPressed();

                verify(cancelBuilder).setNegativeButton(eq(R.string.cancel), isNull());

                assertFalse("Choosing cancel should keep the editor open",
                        activity.isFinishing());
            });
        }
    }

    @Test
    public void testDeleteConfirmationKeepsNoteWhenDeclined() throws Exception {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());
        AlertDialog.Builder builder = mockDeleteConfirmationDialog();

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            Menu menu = createMenu(scenario);

            scenario.onActivity(activity -> {
                assertTrue("Delete menu action should be handled",
                        menu.performIdentifierAction(R.id.deleteNoteButton, 0));

                ArgumentCaptor<DialogInterface.OnClickListener> listener =
                        ArgumentCaptor.forClass(DialogInterface.OnClickListener.class);
                verify(builder).setNegativeButton(eq(R.string.no), listener.capture());
                listener.getValue().onClick(mock(DialogInterface.class), BUTTON_NEGATIVE);

                assertFalse("Declining deletion should keep the editor open",
                        activity.isFinishing());
            });
        }

        verify(noteService, timeout(1000).times(0))
                .delete(eq(NOTE_ID), eq(fileService));
    }

    @Test
    public void testDeleteConfirmationDeletesNoteWhenAccepted() throws Exception {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());
        AlertDialog.Builder builder = mockDeleteConfirmationDialog();

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            Menu menu = createMenu(scenario);

            scenario.onActivity(activity -> {
                assertTrue("Delete menu action should be handled",
                        menu.performIdentifierAction(R.id.deleteNoteButton, 0));

                ArgumentCaptor<DialogInterface.OnClickListener> listener =
                        ArgumentCaptor.forClass(DialogInterface.OnClickListener.class);
                verify(builder).setPositiveButton(eq(R.string.delete_caps), listener.capture());
                listener.getValue().onClick(mock(DialogInterface.class), BUTTON_POSITIVE);
            });

            verify(noteService, timeout(UI_TIMEOUT_MILLIS)).delete(eq(NOTE_ID), eq(fileService));
        }
    }

    @Test
    public void testFilesMenuShowsBadgeAndOpensFilesList() {
        Note note = createTestNote();

        when(noteService.get(NOTE_ID)).thenReturn(note);
        when(fileService.getFilesCount(NOTE_ID)).thenReturn(12L);

        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Instrumentation.ActivityMonitor filesActivityMonitor =
                instrumentation.addMonitor(FilesListActivity.class.getName(),
                        null, false);

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);
            Menu menu = createMenu(scenario);
            waitForFilesBadge(scenario, menu);

            scenario.onActivity(activity -> {
                View actionView = menu.findItem(R.id.openFilesListButton).getActionView();
                assertNotNull("Files menu should render its attachment-count badge",
                        actionView);

                TextView badge = actionView.findViewById(R.id.attachedFilesCountBadge);
                assertNotNull("Attachment badge text view should be present", badge);
                assertEquals("Attachment badge should cap large counts at 9+",
                        "9+", badge.getText().toString());
                actionView.performClick();
            });

            Activity opened = instrumentation.waitForMonitorWithTimeout(
                    filesActivityMonitor, UI_TIMEOUT_MILLIS);

            assertNotNull("Files menu should open the attached-files screen", opened);
            assertEquals("Files screen should receive the edited note ID",
                    NOTE_ID, opened.getIntent().getStringExtra(FilesListActivity.EXTRA_NOTE_ID));
            opened.finish();
        } finally {
            instrumentation.removeMonitor(filesActivityMonitor);
        }
    }

    @Test
    public void testSupportHomeButtonUsesBackBehavior() {
        when(noteService.get(NOTE_ID)).thenReturn(createTestNote());

        try (ActivityScenario<OpenNoteActivity> scenario = launchEditor(NOTE_ID)) {
            waitForEditor(scenario, NOTE_NAME);

            scenario.onActivity(activity -> {
                MenuItem homeItem = mock(MenuItem.class);
                when(homeItem.getItemId()).thenReturn(android.R.id.home);

                assertTrue("Action-bar home button should be handled",
                        activity.onOptionsItemSelected(homeItem));
                assertTrue("Action-bar home button should finish an unchanged editor",
                        activity.isFinishing());
            });
        }
    }

    private ActivityScenario<OpenNoteActivity> launchEditor(String noteId) {
        Intent intent = new Intent(context, OpenNoteActivity.class);

        if (noteId != null) {
            intent.putExtra(OpenNoteActivity.EXTRA_NOTE_ID, noteId);
        }

        return ActivityScenario.launch(intent);
    }

    private void waitForEditor(
            ActivityScenario<OpenNoteActivity> scenario,
            String expectedName) {
        long deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MILLIS;
        AtomicBoolean readyRef = new AtomicBoolean(false);

        while (!readyRef.get() && SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                EditText name = activity.findViewById(R.id.noteNameField);
                ActionBar actionBar = activity.getSupportActionBar();
                readyRef.set(name != null
                        && actionBar != null
                        && expectedName.contentEquals(name.getText()));
            });

            if (!readyRef.get()) {
                SystemClock.sleep(50);
            }
        }

        assertTrue("Editor should finish loading the requested note", readyRef.get());
    }

    private void waitForFilesBadge(
            ActivityScenario<OpenNoteActivity> scenario,
            Menu menu) {
        long deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MILLIS;
        AtomicBoolean readyRef = new AtomicBoolean(false);

        while (!readyRef.get() && SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                View actionView = menu.findItem(R.id.openFilesListButton).getActionView();
                readyRef.set(actionView != null
                        && actionView.findViewById(R.id.attachedFilesCountBadge) != null);
            });

            if (!readyRef.get()) {
                SystemClock.sleep(50);
            }
        }

        assertTrue("Files action should finish loading its attachment badge",
                readyRef.get());
    }

    private Menu createMenu(ActivityScenario<OpenNoteActivity> scenario) {
        AtomicReference<Menu> menu = new AtomicReference<>();
        scenario.onActivity(activity -> {
            MenuBuilder builder = new MenuBuilder(activity);
            activity.onCreateOptionsMenu(builder);
            menu.set(builder);
        });

        assertNotNull("Editor options menu should be created", menu.get());
        return menu.get();
    }

    private AlertDialog.Builder mockUnsavedChangesDialog() {
        AlertDialog.Builder builder = mock(AlertDialog.Builder.class, RETURNS_SELF);

        when(dialogFactory.getThemedAlertDialogBuilder(R.layout.dialog_unsaved_note_changes))
                .thenReturn(builder);
        when(builder.create()).thenReturn(mock(AlertDialog.class));

        return builder;
    }

    private AlertDialog.Builder mockDeleteConfirmationDialog() {
        AlertDialog.Builder builder = mock(AlertDialog.Builder.class, RETURNS_SELF);

        when(dialogFactory.getThemedAlertDialogBuilder(R.layout.dialog_action_cannot_be_undo))
                .thenReturn(builder);
        when(builder.create()).thenReturn(mock(AlertDialog.class));

        return builder;
    }

    private void clickPopupItem(String expectedText) {
        UiAutomation automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();

        long deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MILLIS;
        boolean clicked = false;

        while (!clicked && SystemClock.uptimeMillis() < deadline) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();

            if (root != null) {
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(
                        expectedText)) {
                    AccessibilityNodeInfo clickTarget = node;

                    while (clickTarget != null && !clicked) {
                        clicked = clickTarget.performAction(
                                AccessibilityNodeInfo.ACTION_CLICK);
                        clickTarget = clickTarget.getParent();
                    }

                    if (clicked) {
                        break;
                    }
                }
            }

            if (!clicked) {
                SystemClock.sleep(50);
            }
        }

        assertTrue("Popup menu should expose a clickable item labeled " + expectedText,
                clicked);
    }

    private Note createTestNote() {
        Note note = new Note();

        note.setId(NOTE_ID);
        note.setName(NOTE_NAME);
        note.setText(NOTE_TEXT);

        return note;
    }
}
