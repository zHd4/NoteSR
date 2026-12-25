/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.data.dao;

import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import java.time.LocalDateTime;
import java.util.List;

import app.notesr.data.model.Note;

@Dao
public interface NoteDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAll(List<Note> note);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insert(Note note);

    @Update
    void update(Note note);

    @Delete
    void delete(Note note);

    @Query("UPDATE notes SET updated_at = :updatedAt WHERE id = :id")
    void setUpdatedAtById(String id, LocalDateTime updatedAt);

    @Query("DELETE FROM notes WHERE id = :id")
    void deleteById(String id);

    @Query("SELECT * FROM notes ORDER BY updated_at DESC")
    List<Note> getAll();

    @Query("SELECT * FROM notes WHERE id = :id")
    Note get(String id);

    @Query("""
                SELECT * FROM notes
                WHERE name LIKE '%' || :query || '%' ESCAPE '\\' COLLATE NOCASE
                   OR text LIKE '%' || :query || '%' ESCAPE '\\' COLLATE NOCASE
            """)
    List<Note> search(String query);

    @Query("SELECT COUNT(*) FROM notes")
    Long getRowsCount();
}
