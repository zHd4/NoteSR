/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.note;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import app.notesr.core.util.HashUtils;
import app.notesr.data.AppDatabase;
import app.notesr.data.dao.FileInfoDao;
import app.notesr.data.dao.NoteDao;
import app.notesr.data.model.FileInfo;
import app.notesr.data.model.Note;
import app.notesr.service.file.FileService;

@ExtendWith(MockitoExtension.class)
class NoteServiceTest {

    private static final String NOTE_ID = "221d24b5-3169-4ed5-9168-9b121c32d29b";

    @Mock
    private AppDatabase db;

    @Mock
    private NoteDao noteDao;

    @Mock
    private FileInfoDao fileInfoDao;

    @Mock
    private FileService fileService;

    private NoteService noteService;

    @BeforeEach
    void setUp() {
        lenient().when(db.getNoteDao()).thenReturn(noteDao);
        lenient().when(db.getFileInfoDao()).thenReturn(fileInfoDao);

        noteService = new NoteService(db);
    }

    @Test
    void testSaveNewNoteGeneratesIdAndTimestamps() {
        Note note = createNote(null, null, null);
        when(noteDao.get(any())).thenReturn(null);

        noteService.save(note);

        assertNotNull(note.getId(),
                "Saving a note without an ID should generate one");
        assertTrue(isUuid(note.getId()),
                "The generated note ID should be a valid UUID");
        assertNotNull(note.getCreatedAt(),
                "Saving a note without a creation time should populate it");
        assertNotNull(note.getUpdatedAt(),
                "Saving a note without an update time should populate it");

        verify(noteDao).insert(note);
    }

    @Test
    void testSaveExistingNotePreservesTimestampsAndUpdates() {
        LocalDateTime createdAt = LocalDateTime.of(2025, 1, 2,
                3, 4);
        LocalDateTime updatedAt = LocalDateTime.of(2025, 2, 3,
                4, 5);

        Note note = createNote(NOTE_ID, createdAt, updatedAt);
        when(noteDao.get(NOTE_ID)).thenReturn(note);

        noteService.save(note);

        assertEquals(createdAt, note.getCreatedAt(),
                "Saving a note should preserve its existing creation time");
        assertEquals(updatedAt, note.getUpdatedAt(),
                "Saving a note should preserve its existing update time");

        verify(noteDao).update(note);
    }

    @Test
    void testGetAllEnrichesNotesWithDecimalIds() {
        Note firstNote = createNote(NOTE_ID, null, null);
        Note secondNote = createNote("ae887aa1-4f78-4c50-aa68-92532de9b342",
                null, null);

        when(noteDao.getAll()).thenReturn(List.of(firstNote, secondNote));

        List<Note> result = noteService.getAll();

        assertEquals(List.of(firstNote, secondNote), result,
                "getAll should return the database notes in their original order");
        assertEquals(HashUtils.getUUIDHash(UUID.fromString(NOTE_ID)), firstNote.getDecimalId(),
                "getAll should assign the derived decimal ID to each note");
        assertEquals(HashUtils.getUUIDHash(UUID.fromString(secondNote.getId())),
                secondNote.getDecimalId(),
                "getAll should assign a decimal ID to every returned note");
    }

    @Test
    void testGetEnrichesExistingNoteAndReturnsNullWhenMissing() {
        Note note = createNote(NOTE_ID, null, null);

        when(noteDao.get(NOTE_ID)).thenReturn(note);
        when(noteDao.get("missing")).thenReturn(null);

        Note result = noteService.get(NOTE_ID);
        Note missingNote = noteService.get("missing");

        assertSame(note, result, "get should return the matching note instance");
        assertEquals(HashUtils.getUUIDHash(UUID.fromString(NOTE_ID)), result.getDecimalId(),
                "get should assign the note's derived decimal ID");
        assertNull(missingNote, "get should return null when no note matches the ID");
    }

    @Test
    void testSearchTrimsAndEscapesLikeWildcards() {
        Note note = createNote(NOTE_ID, null, null);
        String query = " a\\b%_ ";

        when(noteDao.search("a\\\\b\\%\\_")).thenReturn(List.of(note));

        ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);
        List<Note> result = noteService.search(query);

        assertEquals(List.of(note), result,
                "search should return matching notes from the DAO");

        verify(noteDao).search(queryCaptor.capture());

        assertEquals("a\\\\b\\%\\_", queryCaptor.getValue(),
                "search should pass trimmed and escaped wildcard characters to the DAO");
        assertEquals(HashUtils.getUUIDHash(UUID.fromString(NOTE_ID)), note.getDecimalId(),
                "search should assign a derived decimal ID to each result");
    }

    @Test
    void testDeleteRemovesAttachedFilesAndNoteInTransaction() throws IOException {
        FileInfo firstFile = createFileInfo("file-one");
        FileInfo secondFile = createFileInfo("file-two");

        when(fileInfoDao.getByNoteId(NOTE_ID)).thenReturn(List.of(firstFile, secondFile));
        executeTransactionsImmediately();

        noteService.delete(NOTE_ID, fileService);

        verify(fileService).delete("file-one");
        verify(fileService).delete("file-two");
        verify(noteDao).deleteById(NOTE_ID);
    }

    @Test
    void testDeleteRemovesNoteWithoutAttachedFiles() throws IOException {
        when(fileInfoDao.getByNoteId(NOTE_ID)).thenReturn(List.of());
        executeTransactionsImmediately();

        noteService.delete(NOTE_ID, fileService);

        verify(noteDao).deleteById(NOTE_ID);
    }

    @Test
    void testDeleteRethrowsFileDeletionIOException() throws IOException {
        IOException failure = new IOException("Unable to delete file");

        when(fileInfoDao.getByNoteId(NOTE_ID)).thenReturn(List.of(createFileInfo("file-one")));

        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(db).runInTransaction(any(Runnable.class));

        doThrow(failure).when(fileService).delete("file-one");

        IOException result = assertThrows(IOException.class,
                () -> noteService.delete(NOTE_ID, fileService),
                "delete should expose an IOException from file removal");

        assertSame(failure, result,
                "delete should rethrow the original file deletion exception");
    }

    @Test
    void testImportNoteSetsBothMissingTimestamps() {
        Note note = createNote(NOTE_ID, null, null);

        noteService.importNote(note);

        assertNotNull(note.getUpdatedAt(),
                "importNote should set an update time when it is missing");
        assertEquals(note.getUpdatedAt(), note.getCreatedAt(),
                "importNote should use the update time as a missing creation time");
        verify(noteDao).insert(note);
    }

    @Test
    void testImportNoteUsesExistingUpdateTimeForMissingCreationTime() {
        LocalDateTime updatedAt = LocalDateTime.of(2025, 3, 4,
                5, 6);

        Note note = createNote(NOTE_ID, null, updatedAt);
        noteService.importNote(note);

        assertEquals(updatedAt, note.getUpdatedAt(),
                "importNote should preserve an existing update time");
        assertEquals(updatedAt, note.getCreatedAt(),
                "importNote should use an existing update time"
                        + " when creation time is missing");

        verify(noteDao).insert(note);
    }

    @Test
    void testImportNotePreservesExistingTimestamps() {
        LocalDateTime createdAt = LocalDateTime.of(2025, 4, 5,
                6, 7);
        LocalDateTime updatedAt = LocalDateTime.of(2025, 5, 6,
                7, 8);

        Note note = createNote(NOTE_ID, createdAt, updatedAt);
        noteService.importNote(note);

        assertEquals(createdAt, note.getCreatedAt(),
                "importNote should preserve an existing creation time");
        assertEquals(updatedAt, note.getUpdatedAt(),
                "importNote should preserve an existing update time");

        verify(noteDao).insert(note);
    }

    @Test
    void testGetCountReturnsDatabaseCount() {
        when(noteDao.getRowsCount()).thenReturn(12L);

        long result = noteService.getCount();

        assertEquals(12L, result, "getCount should return the DAO's row count");
    }

    private void executeTransactionsImmediately() {
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(db).runInTransaction(any(Runnable.class));
    }

    private static Note createNote(String id, LocalDateTime createdAt, LocalDateTime updatedAt) {
        Note note = new Note();

        if (id != null) {
            note.setId(id);
        }

        note.setName("Test note");
        note.setText("Test note content");
        note.setCreatedAt(createdAt);
        note.setUpdatedAt(updatedAt);

        return note;
    }

    private static FileInfo createFileInfo(String id) {
        FileInfo fileInfo = new FileInfo();
        fileInfo.setId(id);
        return fileInfo;
    }

    private static boolean isUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
