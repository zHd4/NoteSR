/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.service.exporter;

import java.util.function.BiConsumer;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class ExportStatusHolder {

    private final BiConsumer<Integer, ExportStatus> onUpdate;

    @Getter
    private volatile int progress;

    @Getter
    private volatile ExportStatus status;

    @Getter
    private volatile boolean cancelRequested;

    public synchronized void setProgress(int progress) {
        this.progress = progress;
        onUpdate.accept(progress, status);
    }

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
            if (status == ExportStatus.WIPING_TEMP_DATA
                    && (this.status == ExportStatus.CANCELLING
                    || this.status == ExportStatus.WIPING_TEMP_DATA)) {
                this.status = ExportStatus.WIPING_TEMP_DATA;
                onUpdate.accept(progress, ExportStatus.WIPING_TEMP_DATA);
            }

            return;
        }

        this.status = status;
        onUpdate.accept(progress, status);
    }

    public synchronized boolean complete() {
        if (isTerminal(status) || cancelRequested) {
            return false;
        }

        progress = 100;
        setTerminalStatus(ExportStatus.DONE);

        return true;
    }

    public synchronized void markCanceled() {
        setTerminalStatus(ExportStatus.CANCELED);
    }

    public synchronized void markError() {
        setTerminalStatus(ExportStatus.ERROR);
    }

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

    private void setTerminalStatus(ExportStatus terminalStatus) {
        if (isTerminal(this.status)) {
            return;
        }

        this.status = terminalStatus;
        onUpdate.accept(progress, terminalStatus);
    }

    private boolean isTerminal(ExportStatus candidate) {
        return candidate == ExportStatus.DONE
                || candidate == ExportStatus.CANCELED
                || candidate == ExportStatus.ERROR;
    }
}
