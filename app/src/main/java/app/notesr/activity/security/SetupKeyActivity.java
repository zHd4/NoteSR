/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.security;

import static java.util.Objects.requireNonNull;

import static app.notesr.core.util.KeyUtils.getKeyHexFromKeyBytes;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.util.Arrays;

import javax.inject.Inject;

import app.notesr.R;
import app.notesr.activity.ActivityBase;
import app.notesr.activity.DialogFactory;
import app.notesr.core.security.SecretCache;
import app.notesr.service.migration.DataVersionManager;
import app.notesr.service.security.AppSecurityService;
import app.notesr.util.AccessibilityUtils;
import app.notesr.util.ActivityUtils;
import dagger.hilt.android.AndroidEntryPoint;
import lombok.Getter;

@Getter
@AndroidEntryPoint
public final class SetupKeyActivity extends ActivityBase {

    private static final String TAG = SetupKeyActivity.class.getSimpleName();

    public static final String CACHE_KEY_PASSWORD = "password";
    public static final String EXTRA_MODE = "mode";
    private static final int LOW_SCREEN_HEIGHT = 800;
    private static final float KEY_VIEW_TEXT_SIZE_FOR_LOW_SCREEN_HEIGHT = 16;

    private KeySetupMode mode;
    private ActivityResultLauncher<Intent> importKeyLauncher;

    @Inject
    AppSecurityService appSecurityService;

    @Inject
    DataVersionManager dataVersionManager;

    @Inject
    ActivityUtils activityUtils;

    @Inject
    DialogFactory dialogFactory;

    private TextView keyView;
    private byte[] newKey;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setup_key);
        applyInsets(findViewById(R.id.main));

        mode = KeySetupMode.fromValue(requireNonNull(getIntent().getStringExtra(EXTRA_MODE)));
        ActionBar actionBar = requireNonNull(getSupportActionBar());

        actionBar.setDisplayHomeAsUpEnabled(mode != KeySetupMode.FIRST_RUN);
        actionBar.setTitle(R.string.key_setup);

        importKeyLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), getImportKeyCallback());

        keyView = findViewById(R.id.hexKey);
        AccessibilityUtils.setAccessibilityDataSensitive(keyView);

        newKey = appSecurityService.generateMasterKey();
        showKeyHex(newKey);

        Button copyToClipboardButton = findViewById(R.id.copyHexKey);
        Button importButton = findViewById(R.id.importHexKey);
        Button nextButton = findViewById(R.id.next);

        copyToClipboardButton.setOnClickListener(copyKeyButtonOnClick());
        importButton.setOnClickListener(importKeyButtonOnClick());
        nextButton.setOnClickListener(nextButtonOnClick());

        getOnBackPressedDispatcher().addCallback(this, getOnBackPressedCallback());
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    @Override
    public void finish() {
        wipeKeyView();

        if (mode == KeySetupMode.FIRST_RUN) {
            clearCache();
        }

        super.finish();
    }

    private OnBackPressedCallback getOnBackPressedCallback() {
        return new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        };
    }

    private void showKeyHex(byte[] keyBytes) {
        char[] newHexKey = getKeyHexFromKeyBytes(keyBytes);

        try {
            keyView.setText(CharBuffer.wrap(newHexKey), TextView.BufferType.EDITABLE);
        } finally {
            Arrays.fill(newHexKey, '\0');
        }

        if (getResources().getDisplayMetrics().heightPixels <= LOW_SCREEN_HEIGHT) {
            keyView.setTextSize(KEY_VIEW_TEXT_SIZE_FOR_LOW_SCREEN_HEIGHT);
        }
    }

    private View.OnClickListener copyKeyButtonOnClick() {
        return view -> {
            String keyHex = keyView.getText().toString();

            activityUtils.copyToClipboard(keyHex);
            activityUtils.showToastMessage(getString(R.string.copied), Toast.LENGTH_SHORT);
        };
    }

    private View.OnClickListener importKeyButtonOnClick() {
        return view -> {
            Intent intent = new Intent(getApplicationContext(), ImportKeyActivity.class);
            importKeyLauncher.launch(intent);
        };
    }

    private ActivityResultCallback<ActivityResult> getImportKeyCallback() {
        return result -> {
            if (result.getResultCode() == RESULT_OK) {
                newKey = SecretCache.take(ImportKeyActivity.CACHE_KEY_HEX_KEY);
                handleKeyCompletion(getCompletionHandler(newKey));
            }
        };
    }

    private View.OnClickListener nextButtonOnClick() {
        return view -> handleKeyCompletion(getCompletionHandler(newKey));
    }

    private KeySetupCompletionHandler getCompletionHandler(byte[] keyBytes) {
        return new KeySetupCompletionHandler(
                this, appSecurityService, dialogFactory, keyBytes);
    }

    private void handleKeyCompletion(KeySetupCompletionHandler handler) {
        if (mode == KeySetupMode.FIRST_RUN) {
            try {
                handler.proceedFirstRun(getDataVersionManager());
            } catch (IllegalStateException e) {
                Log.e(TAG, "Error occurred while proceeding with first run setup", e);
                activityUtils.showToastMessage(getString(R.string.key_setup_key_already_exists),
                        Toast.LENGTH_SHORT);
            } catch (CharacterCodingException e) {
                Log.e(TAG, "Error occurred while converting password", e);
                activityUtils.showToastMessage(getString(R.string.key_setup_error),
                        Toast.LENGTH_SHORT);
            }
        } else {
            handler.proceedRegeneration();
        }
    }

    private void clearCache() {
        SecretCache.removeIfExists(ImportKeyActivity.CACHE_KEY_HEX_KEY);
        SecretCache.removeIfExists(SetupKeyActivity.CACHE_KEY_PASSWORD);
    }

    private void wipeKeyView() {
        keyView = findViewById(R.id.hexKey);
        CharSequence seq = keyView.getText();

        if (seq != null && seq.length() > 0) {
            try {
                if (seq instanceof Editable e) {
                    overwriteWithZeros(e);
                    e.clear();
                }
            } finally {
                keyView.setText("");
            }
        }
    }

    static void overwriteWithZeros(Editable editable) {
        int length = editable.length();

        for (int i = 0; i < length; i++) {
            editable.replace(i, i + 1, "\u0000");
        }
    }
}
