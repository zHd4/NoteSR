/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.security;

import android.content.Context;
import android.content.Intent;

import app.notesr.activity.ActivityBase;
import app.notesr.activity.security.password.AppPasswordActivity;
import app.notesr.service.security.AppSecurityService;
import lombok.RequiredArgsConstructor;

/**
 * Performs the app lock action by logging out the current user and
 * redirecting to the authentication screen.
 */
@RequiredArgsConstructor
public final class LockAction {

    private final ActivityBase activity;
    private final AppSecurityService appSecurityService;

    /**
     * Locks the app.
     *
     * @see AppSecurityService#logout()
     */
    public void lock() {
        appSecurityService.logout();

        Context context = activity.getApplicationContext();
        Intent appPasswordActivityIntent = new Intent(context, AppPasswordActivity.class)
                .putExtra(AppPasswordActivity.EXTRA_MODE,
                        AppPasswordActivity.Mode.AUTHENTICATION.getModeName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);

        activity.startActivity(appPasswordActivityIntent);
        activity.finish();
    }
}
