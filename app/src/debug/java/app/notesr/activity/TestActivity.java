/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity;

import android.os.Bundle;

import lombok.Getter;

public class TestActivity extends ActivityBase {
    @Getter
    private boolean hideOverlayWindowsCalled;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    void hideOverlayWindows() {
        hideOverlayWindowsCalled = true;
    }
}
