/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class ExportStatusHolderTest {

    @Test
    void testCleanupStatusEmittedBeforeCanceled() {
        List<ExportStatus> updates = new ArrayList<>();
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> updates.add(status));

        holder.setStatus(ExportStatus.EXPORTING_DATA);
        holder.requestCancel();
        holder.setStatus(ExportStatus.WIPING_TEMP_DATA);
        holder.setStatus(ExportStatus.EXPORTING_DATA);
        holder.setStatus(ExportStatus.CANCELED);

        List<ExportStatus> expectedUpdates = List.of(
                ExportStatus.EXPORTING_DATA,
                ExportStatus.CANCELLING,
                ExportStatus.WIPING_TEMP_DATA,
                ExportStatus.CANCELED
        );

        assertEquals(expectedUpdates, updates,
                "Cleanup status should be emitted before cancellation completes");
    }

    @Test
    void testTerminalStatusIsImmutable() {
        List<ExportStatus> updates = new ArrayList<>();
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> updates.add(status));

        holder.setStatus(ExportStatus.DONE);
        holder.requestCancel();
        holder.setStatus(ExportStatus.CANCELED);

        assertEquals(ExportStatus.DONE, holder.getStatus(),
                "Terminal DONE status should remain immutable");
        assertEquals(List.of(ExportStatus.DONE), updates,
                "DONE status should be emitted only once");
    }

    @Test
    void testCancellationBeforeCompletionPreventsDone() {
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> {
                });

        holder.requestCancel();

        assertFalse(holder.complete(),
                "Completion should be rejected after cancellation is requested");
        assertEquals(ExportStatus.CANCELLING, holder.getStatus(),
                "Status should remain CANCELLING");
    }

    @Test
    void testCompletionBeforeCancellationRemainsDone() {
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> {
                });

        assertTrue(holder.complete(),
                "Completion should succeed before cancellation is requested");
        holder.requestCancel();

        assertEquals(ExportStatus.DONE, holder.getStatus(),
                "DONE status should remain immutable after later cancellation");
        assertEquals(100, holder.getProgress(),
                "Completion should set progress to 100");
    }

    @Test
    void testIndependentErrorAfterCancellationRemainsError() {
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> {
                });

        holder.requestCancel();
        holder.markError();
        holder.markCanceled();

        assertEquals(ExportStatus.ERROR, holder.getStatus(),
                "Independent ERROR status should remain terminal");
    }

    @Test
    void testCancellationIsIgnoredOncePublishingBegins() {
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> {
                });

        holder.setStatus(ExportStatus.PUBLISHING_OUTPUT);
        holder.requestCancel();
        holder.setStatus(ExportStatus.CANCELLING);
        holder.setStatus(ExportStatus.EXPORTING_DATA);

        assertEquals(ExportStatus.PUBLISHING_OUTPUT, holder.getStatus(),
                "Publishing status should remain immutable");
        assertTrue(holder.complete(),
                "Completion should succeed once publishing has begun");
        assertEquals(ExportStatus.DONE, holder.getStatus(),
                "Status should become DONE after publishing completes");
    }

    @Test
    void testCancellationPreventsPublishing() {
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> {
                });

        holder.requestCancel();
        holder.setStatus(ExportStatus.PUBLISHING_OUTPUT);

        assertEquals(ExportStatus.CANCELLING, holder.getStatus(),
                "Publishing should be prevented after cancellation is requested");
    }

    @Test
    void testProgressUpdateEmitsCurrentStatus() {
        List<String> updates = new ArrayList<>();
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> updates.add(progress + ":" + status));

        holder.setStatus(ExportStatus.EXPORTING_DATA);
        holder.setProgress(42);

        assertEquals(42, holder.getProgress(),
                "Progress should be updated to 42");
        assertEquals(List.of(
                        "0:EXPORTING_DATA",
                        "42:EXPORTING_DATA"), updates,
                "Progress updates should emit the current status");
    }

    @Test
    void testDoneStatusAfterCancellationBecomesCanceled() {
        List<ExportStatus> updates = new ArrayList<>();
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> updates.add(status));

        holder.requestCancel();
        holder.setStatus(ExportStatus.DONE);

        assertEquals(ExportStatus.CANCELED, holder.getStatus(),
                "DONE requested during cancellation should become CANCELED");
        assertEquals(List.of(
                        ExportStatus.CANCELLING,
                        ExportStatus.CANCELED), updates,
                "Cancellation should emit CANCELLING and CANCELED updates");
    }

    @Test
    void testRepeatedWipingStatusIsEmittedDuringCancellation() {
        List<ExportStatus> updates = new ArrayList<>();
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> updates.add(status));

        holder.requestCancel();
        holder.setStatus(ExportStatus.WIPING_TEMP_DATA);
        holder.setStatus(ExportStatus.WIPING_TEMP_DATA);

        assertEquals(ExportStatus.WIPING_TEMP_DATA, holder.getStatus(),
                "Repeated wiping status should remain current during cancellation");
        assertEquals(List.of(
                        ExportStatus.CANCELLING,
                        ExportStatus.WIPING_TEMP_DATA,
                        ExportStatus.WIPING_TEMP_DATA), updates,
                "Repeated wiping status updates should both be emitted");
    }

    @Test
    void testCompletionAfterTerminalStatusIsRejected() {
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> {
                });

        holder.markError();

        assertFalse(holder.complete(),
                "Completion should be rejected after a terminal status");
        assertEquals(ExportStatus.ERROR, holder.getStatus(),
                "Terminal ERROR status should remain unchanged");
        assertEquals(0, holder.getProgress(),
                "Progress should remain zero after terminal rejection");
    }

    @Test
    void testMarkCanceledSetsTerminalStatus() {
        List<ExportStatus> updates = new ArrayList<>();
        ExportStatusHolder holder = new ExportStatusHolder(
                (progress, status) -> updates.add(status));

        holder.markCanceled();

        assertEquals(ExportStatus.CANCELED, holder.getStatus(),
                "markCanceled should set the terminal CANCELED status");
        assertEquals(List.of(ExportStatus.CANCELED), updates,
                "markCanceled should emit CANCELED once");
    }
}
