/*
 * Copyright (c) 2026 zHd4
 * SPDX-License-Identifier: MIT
 */

package app.notesr.activity.security;

import static androidx.core.view.inputmethod.EditorInfoCompat.IME_FLAG_NO_PERSONALIZED_LEARNING;

import static java.util.Objects.requireNonNull;
import static app.notesr.core.util.KeyUtils.getKeyBytesFromKeyHex;

import android.os.Bundle;
import android.text.Editable;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.ActionBar;

import java.util.Arrays;

import javax.inject.Inject;

import app.notesr.R;
import app.notesr.activity.ActivityBase;
import app.notesr.core.security.SecretCache;
import app.notesr.core.util.CryptoSecretsValidator;
import app.notesr.util.AccessibilityUtils;
import app.notesr.util.ActivityUtils;
import dagger.hilt.android.AndroidEntryPoint;
import lombok.AccessLevel;
import lombok.Getter;

/**
 * Activity for importing a hexadecimal master key.
 */
@AndroidEntryPoint
public final class ImportKeyActivity extends ActivityBase {

    /**
     * Cache key used to store the imported key.
     */
    public static final String CACHE_KEY_HEX_KEY = "hexKey";
    private static final String TAG = ImportKeyActivity.class.getSimpleName();

    @Getter(AccessLevel.PROTECTED)
    private int resultCode = RESULT_CANCELED;

    @Getter(AccessLevel.PROTECTED)
    private char[] hexKey;

    private EditText keyField;

    @Inject
    ActivityUtils activityUtils;

    /**
     * Initializes the key import screen and its controls.
     *
     * @param savedInstanceState previously saved activity state, or {@code null}
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_import_key);
        applyInsets(findViewById(R.id.main));

        ActionBar actionBar = requireNonNull(getSupportActionBar());

        actionBar.setDisplayHomeAsUpEnabled(true);
        actionBar.setTitle(getResources().getString(R.string.import_key));

        keyField = findViewById(R.id.importKeyField);
        keyField.setImeOptions(IME_FLAG_NO_PERSONALIZED_LEARNING);
        AccessibilityUtils.setAccessibilityDataSensitive(keyField);

        Button importKeyButton = findViewById(R.id.importKeyButton);
        importKeyButton.setOnClickListener(importKeyButtonOnClick());
    }

    /**
     * Clears sensitive fields and finishes the activity.
     */
    @Override
    public void finish() {
        wipeUiFields();
        wipeSensitiveClassFields();
        setResult(resultCode);
        super.finish();
    }

    /**
     * Creates the click listener for the import button.
     *
     * @return the import button click listener
     */
    private View.OnClickListener importKeyButtonOnClick() {
        return view -> {
            Editable hexKeyEditable = keyField.getText();

            hexKey = new char[hexKeyEditable.length()];
            hexKeyEditable.getChars(0, hexKeyEditable.length(), hexKey, 0);

            if (hexKey.length == 0) {
                return;
            }

            try {
                importKey(hexKey);
            } catch (IllegalArgumentException e) {
                Log.e(TAG, "Invalid key", e);
                activityUtils.showToastMessage(getString(R.string.invalid_key),
                        Toast.LENGTH_SHORT);
                return;
            }

            resultCode = RESULT_OK;
            finish();
        };
    }

    /**
     * Validates and caches an imported key.
     *
     * @param hexKey hexadecimal key characters
     * @throws IllegalArgumentException if the key is invalid
     */
    private void importKey(char[] hexKey) {
        byte[] keyBytes = getKeyBytesFromKeyHex(hexKey);
        CryptoSecretsValidator.validateKey(keyBytes);
        SecretCache.put(CACHE_KEY_HEX_KEY, keyBytes);
    }

    /**
     * Clears the key stored in class fields.
     */
    private void wipeSensitiveClassFields() {
        if (hexKey != null) {
            Arrays.fill(hexKey, '\0');
        }
    }

    /**
     * Clears the key entered in the user interface.
     */
    private void wipeUiFields() {
        Editable hexKeyEditable = keyField.getText();
        hexKeyEditable.replace(0, hexKeyEditable.length(), "");

        keyField.setText("");
    }
}
