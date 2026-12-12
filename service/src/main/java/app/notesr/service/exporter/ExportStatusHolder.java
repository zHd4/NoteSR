/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import java.util.function.BiConsumer;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Holds the current progress and status of an export operation.
 *
 * <p>Updates are sent to a callback when progress or status changes.</p>
 */
@RequiredArgsConstructor
public final class ExportStatusHolder {

    private final BiConsumer<Integer, ExportStatus> onUpdate;

    /**
     * The current export progress.
     */
    @Getter
    private volatile int progress;

    /**
     * The current export status.
     */
    @Getter
    private volatile ExportStatus status;

    /**
     * Whether cancellation has been requested.
     */
    @Getter
    private volatile boolean cancelRequested;

    /**
     * Sets the export progress.
     *
     * @param progress the progress value
     */
    public synchronized void setProgress(int progress) {
        this.progress = progress;
        onUpdate.accept(progress, status);
    }

    /**
     * Updates the export status.
     *
     * @param status the new status
     */
    public synchronized void setStatus(ExportStatus status) {
        if (this.status == ExportStatus.PUBLISHING_OUTPUT) {
            return;
        }

        if (isTerminal(this.status)) {
            return;
        }

        if (isTerminal(status)) {
            if (status == ExportStatus.DONE && cancelRequested) {
                setTerminalStatus(ExportStatus.CANCELED);
            } else {
                setTerminalStatus(status);
            }

            return;
        }

        if (cancelRequested) {
            if (status == ExportStatus.WIPING_TEMP_DATA) {
                this.status = ExportStatus.WIPING_TEMP_DATA;
                onUpdate.accept(progress, ExportStatus.WIPING_TEMP_DATA);
            }

            return;
        }

        this.status = status;
        onUpdate.accept(progress, status);
    }

    /**
     * Marks the export as complete.
     *
     * @return {@code true} if completion was accepted, or {@code false} otherwise
     */
    public synchronized boolean complete() {
        if (isTerminal(status) || cancelRequested) {
            return false;
        }

        progress = 100;
        setTerminalStatus(ExportStatus.DONE);

        return true;
    }

    /**
     * Marks the export as canceled.
     */
    public synchronized void markCanceled() {
        setTerminalStatus(ExportStatus.CANCELED);
    }

    /**
     * Marks the export as failed.
     */
    public synchronized void markError() {
        setTerminalStatus(ExportStatus.ERROR);
    }

    /**
     * Requests cancellation of the export.
     */
    public synchronized void requestCancel() {
        if (status == ExportStatus.PUBLISHING_OUTPUT) {
            return;
        }

        cancelRequested = true;

        if (!isTerminal(status)) {
            status = ExportStatus.CANCELLING;
            onUpdate.accept(progress, status);
        }
    }

    /**
     * Sets a terminal status.
     *
     * @param terminalStatus the terminal status to set
     */
    private void setTerminalStatus(ExportStatus terminalStatus) {
        if (isTerminal(this.status)) {
            return;
        }

        this.status = terminalStatus;
        onUpdate.accept(progress, terminalStatus);
    }

    /**
     * Checks whether a status is terminal.
     *
     * @param candidate the status to check
     * @return {@code true} if the status is terminal, or {@code false} otherwise
     */
    private boolean isTerminal(ExportStatus candidate) {
        return candidate == ExportStatus.DONE
                || candidate == ExportStatus.CANCELED
                || candidate == ExportStatus.ERROR;
    }
}
