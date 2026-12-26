package com.tmeng94.etherreceiver;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Minimal dependency-free UI compatible with Android 4.1 (API 16) through Android 16.
 */
public class MainActivity extends Activity {
    private static final int REQ_PICK_KEY = 101;
    private static final String KEY_WELCOME_SHOWN = "welcome_shown";

    private EditText nameInput;
    private ImageButton langBtn;
    private Button toggleBtn;
    private Button keyBtn;
    private Button[] quickButtons;
    private Button customBtn;
    private TextView statusText;
    private TextView logText;
    private ScrollView logScroll;
    private int selectedBufferMs;

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshUi();
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AirPlayCrypto.loadFromStorage(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(18, 24, 34));
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);

        // Header row: title/subtitle on left, Start/Stop button in top-right corner
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(Color.rgb(46, 196, 182));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(getString(R.string.subtitle_format, Build.VERSION.RELEASE));
        subtitle.setTextColor(Color.rgb(155, 170, 188));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        titleCol.addView(subtitle);

        LinearLayout.LayoutParams titleColLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
        titleColLp.rightMargin = dp(6);
        headerRow.addView(titleCol, titleColLp);

        langBtn = new ImageButton(this);
        langBtn.setImageDrawable(new GlobeDrawable(Color.rgb(210, 224, 238), dp(22)));
        langBtn.setScaleType(ImageView.ScaleType.CENTER);
        langBtn.setContentDescription(getString(R.string.dialog_lang_title));
        langBtn.setBackgroundColor(Color.rgb(40, 52, 70));
        langBtn.setPadding(0, 0, 0, 0);
        langBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLanguageDialog();
            }
        });
        LinearLayout.LayoutParams langLp = new LinearLayout.LayoutParams(dp(44), dp(48));
        langLp.rightMargin = dp(6);
        headerRow.addView(langBtn, langLp);

        toggleBtn = new Button(this);
        toggleBtn.setTextColor(Color.WHITE);
        toggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        toggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        toggleBtn.setSingleLine(true);
        toggleBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        toggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (AirPlayService.isRunning) {
                    stopAirPlayService();
                } else {
                    startAirPlayService();
                }
            }
        });
        headerRow.addView(toggleBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(12);
        root.addView(headerRow, headerLp);

        // Receiver name input
        TextView nameLabel = new TextView(this);
        nameLabel.setText(R.string.label_receiver_name);
        nameLabel.setTextColor(Color.rgb(200, 212, 225));
        nameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        root.addView(nameLabel);

        SharedPreferences prefs = getSharedPreferences(AirPlayService.PREFS, MODE_PRIVATE);
        selectedBufferMs = BufferConfig.clampMs(
                prefs.getInt(AirPlayService.KEY_BUFFER_MS, BufferConfig.DEFAULT_BUFFER_MS));
        AirPlayService.statusBufferMs = selectedBufferMs;

        nameInput = new EditText(this);
        nameInput.setSingleLine(true);
        nameInput.setTextColor(Color.WHITE);
        nameInput.setHintTextColor(Color.rgb(120, 132, 148));
        nameInput.setBackgroundColor(Color.rgb(32, 42, 58));
        nameInput.setPadding(dp(10), dp(7), dp(10), dp(7));
        String savedName = prefs.getString(AirPlayService.KEY_NAME, null);
        if (savedName == null || savedName.trim().isEmpty()) {
            savedName = AirPlayService.resolveDefaultDeviceName(this);
        }
        nameInput.setText(savedName);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = dp(3);
        nameLp.bottomMargin = dp(10);
        root.addView(nameInput, nameLp);

        // Single-row Buffer selector: 150 / 300 / 500 / 800 / Custom (dialog)
        TextView bufLabel = new TextView(this);
        bufLabel.setText(R.string.label_buffer);
        bufLabel.setTextColor(Color.rgb(200, 212, 225));
        bufLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        root.addView(bufLabel);

        LinearLayout bufRow = new LinearLayout(this);
        bufRow.setOrientation(LinearLayout.HORIZONTAL);
        quickButtons = new Button[BufferConfig.QUICK_PRESETS_MS.length];
        for (int i = 0; i < BufferConfig.QUICK_PRESETS_MS.length; i++) {
            final int presetMs = BufferConfig.QUICK_PRESETS_MS[i];
            Button b = new Button(this);
            b.setText(String.valueOf(presetMs));
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            b.setPadding(dp(1), dp(4), dp(1), dp(4));
            b.setSingleLine(true);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applyBufferMs(presetMs);
                }
            });
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f);
            if (i > 0) {
                bLp.leftMargin = dp(4);
            }
            bufRow.addView(b, bLp);
            quickButtons[i] = b;
        }
        customBtn = new Button(this);
        customBtn.setText(R.string.btn_custom);
        customBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        customBtn.setPadding(dp(1), dp(4), dp(1), dp(4));
        customBtn.setSingleLine(true);
        customBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCustomBufferDialog();
            }
        });
        LinearLayout.LayoutParams customLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f);
        customLp.leftMargin = dp(4);
        bufRow.addView(customBtn, customLp);

        LinearLayout.LayoutParams bufRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bufRowLp.topMargin = dp(3);
        bufRowLp.bottomMargin = dp(10);
        root.addView(bufRow, bufRowLp);

        // Status panel
        statusText = new TextView(this);
        statusText.setBackgroundColor(Color.rgb(26, 35, 48));
        statusText.setTextColor(Color.rgb(228, 236, 245));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusText.setTypeface(Typeface.MONOSPACE);
        statusText.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.bottomMargin = dp(8);
        root.addView(statusText, statusLp);

        // Logs header row with compact RSA key management button on the right
        LinearLayout logHeader = new LinearLayout(this);
        logHeader.setOrientation(LinearLayout.HORIZONTAL);
        logHeader.setGravity(Gravity.CENTER_VERTICAL);

        TextView logLabel = new TextView(this);
        logLabel.setText(R.string.label_logs);
        logLabel.setTextColor(Color.rgb(155, 170, 188));
        logLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logHeader.addView(logLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        keyBtn = new Button(this);
        keyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        keyBtn.setSingleLine(true);
        keyBtn.setPadding(dp(8), dp(2), dp(8), dp(2));
        keyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showKeyMenuDialog();
            }
        });
        logHeader.addView(keyBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

        LinearLayout.LayoutParams logHdrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        logHdrLp.bottomMargin = dp(3);
        root.addView(logHeader, logHdrLp);

        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(Color.rgb(12, 16, 24));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        logText = new TextView(this);
        logText.setTextColor(Color.rgb(165, 224, 198));
        logText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setPadding(dp(8), dp(8), dp(8), dp(8));
        logText.setGravity(Gravity.TOP | Gravity.LEFT);
        logScroll.addView(logText);
        root.addView(logScroll, scrollLp);

        setContentView(root);
        requestNotificationPermissionIfNeeded();
        refreshUi();

        if (!prefs.getBoolean(KEY_WELCOME_SHOWN, false) && !AirPlayCrypto.hasKey()) {
            prefs.edit().putBoolean(KEY_WELCOME_SHOWN, true).commit();
            showWelcomeDialog();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(AirPlayService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= 33) {
            Api33.registerReceiver(this, statusReceiver, filter);
        } else {
            registerReceiver(statusReceiver, filter);
        }
        refreshUi();
    }

    @Override
    protected void onPause() {
        try {
            unregisterReceiver(statusReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onPause();
    }

    private void startAirPlayService() {
        String name = nameInput.getText().toString().trim();
        if (name.isEmpty()) {
            name = AirPlayService.resolveDefaultDeviceName(this);
            nameInput.setText(name);
        }
        getSharedPreferences(AirPlayService.PREFS, MODE_PRIVATE)
                .edit()
                .putString(AirPlayService.KEY_NAME, name)
                .putInt(AirPlayService.KEY_BUFFER_MS, selectedBufferMs)
                .commit();

        Intent intent = new Intent(this, AirPlayService.class);
        intent.setAction(AirPlayService.ACTION_START);
        intent.putExtra(AirPlayService.KEY_NAME, name);
        if (Build.VERSION.SDK_INT >= 26) {
            Api26.startForegroundService(this, intent);
        } else {
            startService(intent);
        }
        refreshUi();
    }

    private void stopAirPlayService() {
        Intent intent = new Intent(this, AirPlayService.class);
        intent.setAction(AirPlayService.ACTION_STOP);
        startService(intent);
        refreshUi();
    }

    private void showWelcomeDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.welcome_title)
                .setMessage(R.string.welcome_message)
                .setPositiveButton(R.string.welcome_import, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        showKeyMenuDialog();
                    }
                })
                .setNegativeButton(R.string.welcome_continue, null)
                .show();
    }

    private void showKeyMenuDialog() {
        final boolean hasKey = AirPlayCrypto.hasKey();
        String[] items = hasKey
                ? new String[] {
                    getString(R.string.key_action_paste),
                    getString(R.string.key_action_file),
                    getString(R.string.key_action_clear)
                }
                : new String[] {
                    getString(R.string.key_action_paste),
                    getString(R.string.key_action_file)
                };
        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_key_title)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            showPasteKeyDialog();
                        } else if (which == 1) {
                            launchKeyFilePicker();
                        } else if (which == 2 && hasKey) {
                            AirPlayCrypto.clearKey(MainActivity.this);
                            notifyKeyReloaded();
                            Toast.makeText(MainActivity.this, R.string.key_cleared, Toast.LENGTH_SHORT).show();
                            refreshUi();
                        }
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void showPasteKeyDialog() {
        final EditText input = new EditText(this);
        input.setHint(R.string.dialog_paste_hint);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        input.setTypeface(Typeface.MONOSPACE);
        input.setGravity(Gravity.TOP | Gravity.LEFT);
        input.setMinLines(5);
        input.setMaxLines(10);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        container.setPadding(pad, dp(8), pad, dp(4));
        container.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_paste_title)
                .setView(container)
                .setPositiveButton(R.string.btn_apply, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        importPemText(input.getText().toString());
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void launchKeyFilePicker() {
        Intent intent;
        if (Build.VERSION.SDK_INT >= 19) {
            intent = Api19.createOpenDocumentIntent();
        } else {
            intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
        }
        try {
            startActivityForResult(intent, REQ_PICK_KEY);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, getString(R.string.key_import_fail, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_KEY && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            InputStream is = null;
            try {
                is = getContentResolver().openInputStream(uri);
                if (is == null) {
                    throw new IllegalArgumentException("Cannot open file");
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[1024];
                int n;
                int total = 0;
                while ((n = is.read(buf)) != -1) {
                    total += n;
                    if (total > 32768) {
                        throw new IllegalArgumentException("File too large (>32 KB)");
                    }
                    baos.write(buf, 0, n);
                }
                importPemText(new String(baos.toByteArray(), "UTF-8"));
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.key_import_fail, e.getMessage()), Toast.LENGTH_LONG).show();
            } finally {
                if (is != null) {
                    try {
                        is.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private void importPemText(String pem) {
        try {
            AirPlayCrypto.importPem(this, pem);
            notifyKeyReloaded();
            Toast.makeText(this, R.string.key_import_ok, Toast.LENGTH_SHORT).show();
            refreshUi();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.key_import_fail, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void notifyKeyReloaded() {
        if (AirPlayService.isRunning) {
            Intent i = new Intent(this, AirPlayService.class);
            i.setAction(AirPlayService.ACTION_RELOAD_KEY);
            startService(i);
        }
    }

    private void showLanguageDialog() {
        final String currentCode = LocaleHelper.getSavedCode(this);
        int checked = LocaleHelper.indexOfCode(currentCode);
        String[] labels = LocaleHelper.getDisplayLabels(this);

        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_lang_title)
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String chosen = LocaleHelper.CODES[which];
                        dialog.dismiss();
                        if (!chosen.equals(currentCode)) {
                            LocaleHelper.saveCode(MainActivity.this, chosen);
                            LocaleHelper.wrapContext(MainActivity.this);
                            if (AirPlayService.isRunning) {
                                Intent i = new Intent(MainActivity.this, AirPlayService.class);
                                i.setAction(AirPlayService.ACTION_REFRESH_LANG);
                                startService(i);
                            }
                            recreate();
                        }
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void showCustomBufferDialog() {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(selectedBufferMs));
        input.setSelection(input.getText().length());

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        container.setPadding(pad, dp(8), pad, dp(4));
        container.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.dialog_custom_buffer_title,
                        BufferConfig.MIN_BUFFER_MS, BufferConfig.MAX_BUFFER_MS))
                .setView(container)
                .setPositiveButton(R.string.btn_apply, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String raw = input.getText().toString().trim();
                        if (!raw.isEmpty()) {
                            try {
                                applyBufferMs(Integer.parseInt(raw));
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void applyBufferMs(int ms) {
        int clamped = BufferConfig.clampMs(ms);
        selectedBufferMs = clamped;
        AirPlayService.statusBufferMs = clamped;
        getSharedPreferences(AirPlayService.PREFS, MODE_PRIVATE)
                .edit()
                .putInt(AirPlayService.KEY_BUFFER_MS, clamped)
                .commit();
        if (AirPlayService.isRunning) {
            Intent intent = new Intent(this, AirPlayService.class);
            intent.setAction(AirPlayService.ACTION_SET_BUFFER);
            intent.putExtra(AirPlayService.KEY_BUFFER_MS, clamped);
            startService(intent);
        }
        refreshUi();
    }

    private String getLocalizedState() {
        switch (AirPlayService.statusStateCode) {
            case AirPlayService.STATE_LISTENING:
                return getString(R.string.state_listening);
            case AirPlayService.STATE_CONNECTED:
                return getString(R.string.state_connected);
            case AirPlayService.STATE_PLAYING:
                return getString(R.string.state_playing);
            case AirPlayService.STATE_ERROR:
                return getString(R.string.state_error, AirPlayService.statusErrorMsg);
            default:
                return getString(R.string.state_stopped);
        }
    }

    private void refreshUi() {
        boolean running = AirPlayService.isRunning;
        toggleBtn.setText(running ? R.string.btn_stop : R.string.btn_start);
        toggleBtn.setBackgroundColor(running ? Color.rgb(198, 66, 66) : Color.rgb(34, 150, 140));
        nameInput.setEnabled(!running);
        if (keyBtn != null) {
            boolean hasKey = AirPlayCrypto.hasKey();
            keyBtn.setText(hasKey ? R.string.key_badge_rsa : R.string.key_badge_plain);
            keyBtn.setBackgroundColor(hasKey ? Color.rgb(46, 196, 182) : Color.rgb(48, 60, 78));
            keyBtn.setTextColor(hasKey ? Color.rgb(12, 20, 28) : Color.rgb(210, 224, 238));
        }

        int activeMs = running ? AirPlayService.statusBufferMs : selectedBufferMs;
        boolean matchedPreset = false;
        if (quickButtons != null) {
            for (int i = 0; i < quickButtons.length; i++) {
                boolean sel = (BufferConfig.QUICK_PRESETS_MS[i] == activeMs);
                if (sel) {
                    matchedPreset = true;
                }
                quickButtons[i].setBackgroundColor(
                        sel ? Color.rgb(46, 196, 182) : Color.rgb(38, 49, 66));
                quickButtons[i].setTextColor(
                        sel ? Color.rgb(12, 20, 28) : Color.rgb(210, 220, 232));
                quickButtons[i].setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
        if (customBtn != null) {
            boolean customSel = !matchedPreset;
            customBtn.setText(customSel ? (activeMs + "*") : getString(R.string.btn_custom));
            customBtn.setBackgroundColor(
                    customSel ? Color.rgb(46, 196, 182) : Color.rgb(38, 49, 66));
            customBtn.setTextColor(
                    customSel ? Color.rgb(12, 20, 28) : Color.rgb(210, 220, 232));
            customBtn.setTypeface(customSel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }

        String clientStr = "Idle".equals(AirPlayService.statusClient)
                ? getString(R.string.status_idle) : AirPlayService.statusClient;
        String volStr = AirPlayService.statusVolumeDb <= -144.0f
                ? getString(R.string.status_muted)
                : String.format("%.1f dB", AirPlayService.statusVolumeDb);
        statusText.setText(
                getString(R.string.status_line_state, getLocalizedState()) + "\n"
                + getString(R.string.status_line_address, AirPlayService.statusIp, AirPlayService.RTSP_PORT) + "\n"
                + getString(R.string.status_line_client, clientStr) + "\n"
                + getString(R.string.status_line_codec_vol, AirPlayService.statusCodec, volStr) + "\n"
                + getString(R.string.status_line_buffer, activeMs) + "\n"
                + getString(R.string.status_line_packets,
                        AirPlayService.statusRxPackets,
                        AirPlayService.statusPlayedPackets,
                        AirPlayService.statusLostPackets));

        logText.setText(AirPlayService.getLogsText());
        logScroll.post(new Runnable() {
            @Override
            public void run() {
                logScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            Api33.requestPostNotifications(this);
        }
    }

    private int dp(int val) {
        return Math.round(val * getResources().getDisplayMetrics().density);
    }

    private static final class GlobeDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int sizePx;
        private final RectF oval = new RectF();

        GlobeDrawable(int color, int sizePx) {
            this.sizePx = sizePx;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.5f, sizePx / 12f));
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            float r = (Math.min(b.width(), b.height()) - paint.getStrokeWidth()) * 0.5f;
            if (r <= 0f) {
                return;
            }
            // Outer circle
            canvas.drawCircle(cx, cy, r, paint);
            // Central vertical meridian
            canvas.drawLine(cx, cy - r, cx, cy + r, paint);
            // Elliptical meridian
            oval.set(cx - r * 0.48f, cy - r, cx + r * 0.48f, cy + r);
            canvas.drawOval(oval, paint);
            // Equator
            canvas.drawLine(cx - r, cy, cx + r, cy, paint);
            // Upper & lower latitude lines
            float latY = r * 0.46f;
            float latHalfW = (float) Math.sqrt(Math.max(0f, r * r - latY * latY));
            canvas.drawLine(cx - latHalfW, cy - latY, cx + latHalfW, cy - latY, paint);
            canvas.drawLine(cx - latHalfW, cy + latY, cx + latHalfW, cy + latY, paint);
        }

        @Override
        public int getIntrinsicWidth() {
            return sizePx;
        }

        @Override
        public int getIntrinsicHeight() {
            return sizePx;
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            paint.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static final class Api19 {
        static Intent createOpenDocumentIntent() {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            return i;
        }
    }

    private static final class Api26 {
        static void startForegroundService(Context ctx, Intent intent) {
            ctx.startForegroundService(intent);
        }
    }

    private static final class Api33 {
        static void registerReceiver(Activity a, BroadcastReceiver r, IntentFilter f) {
            a.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        }

        static void requestPostNotifications(Activity a) {
            String perm = "android.permission.POST_NOTIFICATIONS";
            if (a.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                a.requestPermissions(new String[] { perm }, 1);
            }
        }
    }
}
