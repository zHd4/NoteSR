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
        if (isTerminal(this.status)) {
            return;
        }

        if (cancelRequested) {
            if (status == ExportStatus.CANCELED || status == ExportStatus.ERROR) {
                this.status = status;
                onUpdate.accept(progress, status);
            } else if (status == ExportStatus.DONE) {
                this.status = ExportStatus.CANCELED;
                onUpdate.accept(progress, ExportStatus.CANCELED);
            } else if (status == ExportStatus.WIPING_TEMP_DATA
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

    public synchronized void requestCancel() {
        cancelRequested = true;

        if (!isTerminal(status)) {
            status = ExportStatus.CANCELLING;
            onUpdate.accept(progress, status);
        }
    }

    private boolean isTerminal(ExportStatus candidate) {
        return candidate == ExportStatus.DONE
                || candidate == ExportStatus.CANCELED
                || candidate == ExportStatus.ERROR;
    }
}
