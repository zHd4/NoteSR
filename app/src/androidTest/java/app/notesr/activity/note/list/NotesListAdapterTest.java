/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.note.list;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import app.notesr.R;
import app.notesr.data.model.Note;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class NotesListAdapterTest {

    private Context context;
    private ViewGroup parent;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        parent = new FrameLayout(context);
    }

    @Test
    public void testGetViewRendersNote() {
        Note note = createNote(
                "Trip",
                "Remember to pack the camera",
                LocalDateTime.of(2026, 12, 18, 21, 29),
                42L);

        NotesListAdapter adapter = new NotesListAdapter(
                context, R.layout.notes_list_item, List.of(note));

        View row = adapter.getView(0, null, parent);
        assertNotNull("Note row should be rendered", row);

        TextView nameView = row.findViewById(R.id.noteNameTextView);
        TextView textView = row.findViewById(R.id.noteTextView);
        TextView updatedAtView = row.findViewById(R.id.noteUpdatedAtTextView);

        assertEquals("Note name should be bound from the adapter",
                "Trip", nameView.getText().toString());
        assertEquals("Note text should be bound from the adapter",
                "Remember to pack the camera", textView.getText().toString());
        assertEquals("Note updated timestamp should use yyyy/MM/dd HH:mm format",
                "2026/12/18 21:29", updatedAtView.getText().toString());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            assertTrue("Note name should be accessibility data sensitive",
                    nameView.isAccessibilityDataSensitive());
            assertTrue("Note text should be accessibility data sensitive",
                    textView.isAccessibilityDataSensitive());
            assertTrue("Note updated timestamp should be accessibility data sensitive",
                    updatedAtView.isAccessibilityDataSensitive());
        }
    }

    @Test
    public void testGetItemIdReturnsDecimalId() {
        Note note = createNote(
                "First",
                "First note",
                LocalDateTime.now(),
                77L);

        NotesListAdapter adapter = new NotesListAdapter(
                context, R.layout.notes_list_item, List.of(note));

        assertEquals("Adapter item ID should be the note decimal ID",
                77L, adapter.getItemId(0));
    }

    @Test
    public void testRecycledViewBindsNewNote() {
        Note first = createNote(
                "First",
                "First note",
                LocalDateTime.of(2026, 12, 18, 11, 9),
                1L);
        Note second = createNote(
                "Second",
                "Second note",
                LocalDateTime.of(2026, 12, 19, 12, 10),
                2L);

        List<Note> notes = new ArrayList<>(List.of(first, second));
        NotesListAdapter adapter = new NotesListAdapter(
                context, R.layout.notes_list_item, notes);

        View firstRow = adapter.getView(0, null, parent);
        View recycledRow = adapter.getView(1, firstRow, parent);

        assertSame("Recycled view should be reused", firstRow, recycledRow);

        TextView nameView = recycledRow.findViewById(R.id.noteNameTextView);
        TextView textView = recycledRow.findViewById(R.id.noteTextView);
        TextView updatedAtView = recycledRow.findViewById(R.id.noteUpdatedAtTextView);

        assertEquals("Recycled row should bind the new note name",
                "Second", nameView.getText().toString());
        assertEquals("Recycled row should bind the new note text",
                "Second note", textView.getText().toString());
        assertEquals("Recycled row should bind the new note timestamp",
                "2026/12/19 12:10", updatedAtView.getText().toString());
    }

    @Test
    public void testNullNoteLeavesRowDefaults() {
        ArrayList<Note> notes = new ArrayList<>();
        notes.add(null);

        NotesListAdapter adapter = new NotesListAdapter(
                context, R.layout.notes_list_item, notes);

        View row = adapter.getView(0, null, parent);

        assertNotNull("Row should not be null", row);
        assertEquals("Note name should be empty", "", ((TextView) row.findViewById(
                R.id.noteNameTextView)).getText().toString());
        assertEquals("Note text should be empty", "", ((TextView) row.findViewById(
                R.id.noteTextView)).getText().toString());
        assertEquals("Note updated at should be empty", "", ((TextView) row.findViewById(
                R.id.noteUpdatedAtTextView)).getText().toString());
    }

    private Note createNote(String name, String text,
                            LocalDateTime updatedAt, long decimalId) {
        Note note = new Note();

        note.setId("note-id-" + decimalId);
        note.setName(name);
        note.setText(text);
        note.setUpdatedAt(updatedAt);
        note.setDecimalId(decimalId);

        return note;
    }
}
