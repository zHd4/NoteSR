/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.file;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import app.notesr.R;
import app.notesr.data.model.FileInfo;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class FilesListAdapterTest {

    private Context context;
    private ViewGroup parent;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        parent = new FrameLayout(context);
    }

    @Test
    public void testGetViewRendersFileInfo() {
        LocalDateTime updatedAt = LocalDateTime.of(2026, 12, 18,
                21, 29);

        FileInfo fileInfo = createFileInfo("report.pdf", 2048L, "application/pdf");

        fileInfo.setUpdatedAt(updatedAt);
        fileInfo.setDecimalId(42L);

        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, List.of(fileInfo));

        TextView nameView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileNameTextView);
        TextView sizeView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileSizeTextView);
        TextView updateAtView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileUpdatedAtTextView);

        assertEquals("report.pdf", nameView.getText().toString());
        assertEquals("2 KB", sizeView.getText().toString());
        assertEquals("2026/12/18 21:29", updateAtView.getText().toString());
    }

    @Test
    public void testReadableSizeFormatting() {
        assertEquals("0 B", renderSize(0L));
        assertEquals("512 B", renderSize(512L));
        assertEquals("1 KB", renderSize(1024L));
        assertEquals("1 MB", renderSize(1024L * 1024L));
        assertEquals("1 GB", renderSize(1024L * 1024L * 1024L));
    }

    @Test
    public void testGetItemIdReturnsDecimalId() {
        FileInfo fileInfo = createFileInfo("a.bin", 1L, null);
        fileInfo.setDecimalId(77L);

        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, List.of(fileInfo));

        assertEquals(77L, adapter.getItemId(0));
    }

    @Test
    public void testTypeIconSelectedByMimeType() {
        FileInfo imageFile = createFileInfo("photo.png", 1L, "image/png");
        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, List.of(imageFile));

        ImageView iconView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileIconImageView);

        assertDrawableResourceMatches(R.drawable.image_file, iconView,
                "Image MIME type should use the image icon");
        assertDrawableResourceDoesNotMatch(R.drawable.file, iconView,
                "Image MIME type should not use the default file icon");
    }

    @Test
    public void testUnknownTypeKeepsDefaultIcon() {
        FileInfo fileInfo = createFileInfo(
                "data.bin", 1L, "application/octet-stream");
        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, List.of(fileInfo));

        ImageView iconView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileIconImageView);

        assertDrawableResourceMatches(R.drawable.file, iconView,
                "Unknown MIME type should keep the default file icon");
    }

    @Test
    public void testNullTypeKeepsDefaultIcon() {
        FileInfo fileInfo = createFileInfo("data.bin", 1L, null);
        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, List.of(fileInfo));

        ImageView iconView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileIconImageView);

        assertDrawableResourceMatches(R.drawable.file, iconView,
                "Null MIME type should keep the default file icon");
    }

    @Test
    public void testThumbnailOverridesTypeIcon() {
        FileInfo fileInfo = createFileInfo("photo.png", 1L, "image/png");
        fileInfo.setThumbnail(createPngThumbnail());

        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, List.of(fileInfo));

        ImageView iconView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileIconImageView);

        assertEquals("Thumbnail should use center-crop scaling",
                ImageView.ScaleType.CENTER_CROP, iconView.getScaleType());
        assertEquals("Thumbnail should use a black background",
                Color.BLACK, ((ColorDrawable) iconView.getBackground()).getColor());
        assertDrawableResourceDoesNotMatch(R.drawable.file, iconView,
                "Thumbnail should replace the default file icon");
    }

    @Test
    public void testRecycledViewResetsPreviousThumbnailAndStyling() {
        FileInfo thumbnailFile = createFileInfo("photo.png", 1L, "image/png");
        thumbnailFile.setThumbnail(createPngThumbnail());

        FileInfo textFile = createFileInfo("note.txt", 1L, "text/plain");

        List<FileInfo> files = new ArrayList<>(List.of(thumbnailFile, textFile));
        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, files);

        View thumbnailRow = adapter.getView(0, null, parent);
        View recycledRow = adapter.getView(1, thumbnailRow, parent);

        assertSame("Recycled view should be reused", thumbnailRow, recycledRow);

        ImageView iconView = recycledRow.findViewById(R.id.fileIconImageView);
        assertEquals("Recycled row should show the text icon",
                "note.txt",
                ((TextView) recycledRow.findViewById(R.id.fileNameTextView)).getText().toString());
        assertDrawableResourceMatches(
                R.drawable.text_file, iconView,
                "Recycled icon should use the text icon instead of the previous thumbnail");
        assertEquals("Recycled icon should restore fit-center scaling",
                ImageView.ScaleType.FIT_CENTER, iconView.getScaleType());
        assertNotEquals("Recycled icon should not keep the thumbnail background",
                Color.BLACK, ((ColorDrawable) iconView.getBackground()).getColor());
    }

    private String renderSize(long size) {
        FileInfo fileInfo = createFileInfo("file.bin", size, null);
        FilesListAdapter adapter = new FilesListAdapter(
                context, R.layout.files_list_item, List.of(fileInfo));

        TextView sizeView = adapter.getView(0, null, parent)
                .findViewById(R.id.fileSizeTextView);
        return sizeView.getText().toString();
    }

    private FileInfo createFileInfo(String name, long size, String type) {
        FileInfo fileInfo = new FileInfo();

        fileInfo.setId("file-id");
        fileInfo.setNoteId("note-id");
        fileInfo.setName(name);
        fileInfo.setSize(size);
        fileInfo.setType(type);
        fileInfo.setUpdatedAt(LocalDateTime.now());
        fileInfo.setDecimalId(1L);

        return fileInfo;
    }

    private byte[] createPngThumbnail() {
        Bitmap bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.RED);

        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
        return stream.toByteArray();
    }

    private void assertDrawableResourceMatches(int resourceId, ImageView iconView, String message) {
        assertTrue(message, isDrawableMatchesResource(iconView.getDrawable(), resourceId));
    }

    private void assertDrawableResourceDoesNotMatch(
            int resourceId,
            ImageView iconView,
            String message) {
        assertFalse(message, isDrawableMatchesResource(iconView.getDrawable(), resourceId));
    }

    private boolean isDrawableMatchesResource(Drawable actual, int resourceId) {
        Drawable expected = context.getDrawable(resourceId);

        if (!(actual instanceof BitmapDrawable) || !(expected instanceof BitmapDrawable)) {
            return actual == expected;
        }

        Bitmap actualBitmap = ((BitmapDrawable) actual).getBitmap();
        Bitmap expectedBitmap = ((BitmapDrawable) expected).getBitmap();

        return actualBitmap.sameAs(expectedBitmap);
    }
}
