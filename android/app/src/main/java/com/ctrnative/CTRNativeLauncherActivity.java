package com.ctrnative;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * The screen the app opens on: pick the disc, change the settings, then play.
 *
 * It stays rather than getting out of the way once a disc exists. Settings used
 * to live only in ctrds.cfg or behind Select during a race, neither of which is
 * reachable when you just want to change the resolution before starting.
 */
public final class CTRNativeLauncherActivity extends Activity {
    private static final int REQUEST_DISC_IMAGE = 1001;
    private static final int COPY_BUFFER_SIZE = 1024 * 1024;
    private static final int RAW_SECTOR_SIZE = 2352;
    private static final int PVD_LBA = 16;
    private static final int FORM1_DATA_OFFSET = 24;

    private static final int COLOR_BACKGROUND = Color.rgb(18, 18, 18);
    private static final int COLOR_PANEL = Color.rgb(30, 30, 34);
    private static final int COLOR_MUTED = Color.rgb(150, 155, 165);
    private static final int COLOR_ACCENT = Color.rgb(255, 150, 60);
    private static final int COLOR_WARN = Color.rgb(255, 160, 122);

    private Button importButton;
    private ProgressBar importProgress;
    private TextView statusText;
    private TextView discText;
    private Button playButton;
    private boolean importInProgress;
    private View discSection;
    private View homePage;
    private View settingsPage;
    private ScrollView scroller;

    private CTRDSSettings settings;
    private final List<TextView> optionValues = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Before anything else that could throw.
        CTRCrashLog.install(getApplicationContext());

        settings = new CTRDSSettings(getConfigFile());
        buildLauncherView();
    }

    @Override
    protected void onResume() {
        super.onResume();

        // The game rewrites this file whenever a setting is changed from the
        // in-game menu, so coming back from a session means re-reading it rather
        // than showing what the launcher last knew.
        if (settings != null) {
            settings = new CTRDSSettings(getConfigFile());
            refreshOptionButtons();
            refreshDiscStatus();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.view.WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(android.view.WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private File getStorageRoot() {
        File root = getExternalFilesDir(null);
        return (root != null) ? root : getFilesDir();
    }

    private File getAssetDirectory() {
        return new File(getStorageRoot(), "assets");
    }

    private File getImportedBinImage() {
        return new File(getAssetDirectory(), "ctr-u.bin");
    }

    private File getImportedChdImage() {
        return new File(getAssetDirectory(), "ctr-u.chd");
    }

    /** Whichever of the two kinds of disc image is actually present. */
    private File getImportedDiscImage() {
        File chd = getImportedChdImage();
        return chd.isFile() ? chd : getImportedBinImage();
    }

    /**
     * A CHD is a compressed disc image and cannot be checked the way a raw BIN
     * is -- its sectors are inside compressed hunks. The header magic is enough
     * to tell what it is; whether it holds the right game is a question for the
     * native side, which reads its filesystem.
     */
    private boolean isChdImage(File image) {
        if (!image.isFile() || (image.length() < 16)) {
            return false;
        }

        byte[] magic = new byte[8];
        try (RandomAccessFile file = new RandomAccessFile(image, "r")) {
            file.readFully(magic);
        } catch (IOException exception) {
            return false;
        }

        return (magic[0] == 'M') && (magic[1] == 'C') && (magic[2] == 'o') && (magic[3] == 'm')
                && (magic[4] == 'p') && (magic[5] == 'r') && (magic[6] == 'H') && (magic[7] == 'D');
    }

    private boolean isUsableDiscImage(File image) {
        return isChdImage(image) || isRetailDiscImage(image);
    }

    private File getConfigFile() {
        return new File(getAssetDirectory(), "ctrds.cfg");
    }

    /** Rounded skin: solid orange for PLAY, dark with an orange edge otherwise. */
    private void skin(Button b, boolean primary) {
        android.graphics.drawable.GradientDrawable shape =
                new android.graphics.drawable.GradientDrawable();
        shape.setColor(primary ? COLOR_ACCENT : Color.rgb(44, 42, 50));
        shape.setCornerRadius(dp(12));
        shape.setStroke(dp(2), COLOR_ACCENT);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(90, 255, 255, 255)),
                shape, null));
        b.setTextColor(primary ? Color.BLACK : Color.WHITE);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView makeText(String text, float size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(size);
        view.setGravity(Gravity.CENTER);
        view.setMaxWidth(dp(720));
        return view;
    }

    private TextView makeSectionLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(COLOR_ACCENT);
        label.setTextSize(12.0f);
        label.setLetterSpacing(0.18f);
        label.setGravity(Gravity.START);
        return label;
    }

    private LinearLayout makePanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(COLOR_PANEL);
        panel.setPadding(dp(16), dp(14), dp(16), dp(14));
        return panel;
    }

    private LinearLayout.LayoutParams stacked(int bottomMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(bottomMarginDp);
        return params;
    }

    private void buildLauncherView() {
        // Draw under the camera cutout too, so no black bar is left at the side.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BACKGROUND);
        root.addView(checkerStrip(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(12)));

        scroller = new ScrollView(this);
        scroller.setFillViewport(true);
        scroller.addView(buildHomePage(), new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        homePage = scroller;
        settingsPage = buildSettingsPage();
        settingsPage.setVisibility(View.GONE);

        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f);
        root.addView(homePage, fill);
        root.addView(settingsPage, new LinearLayout.LayoutParams(fill));
        setContentView(root);

        refreshDiscStatus();
    }

    /** The black and white racing flag along the top edge. */
    private View checkerStrip() {
        int cell = dp(6);
        android.graphics.Bitmap tile = android.graphics.Bitmap.createBitmap(
                cell * 2, cell * 2, android.graphics.Bitmap.Config.ARGB_8888);
        for (int x = 0; x < cell * 2; x++) {
            for (int y = 0; y < cell * 2; y++) {
                tile.setPixel(x, y, ((x < cell) == (y < cell)) ? Color.WHITE : Color.BLACK);
            }
        }
        android.graphics.drawable.BitmapDrawable flag =
                new android.graphics.drawable.BitmapDrawable(getResources(), tile);
        flag.setTileModeXY(android.graphics.Shader.TileMode.REPEAT,
                android.graphics.Shader.TileMode.REPEAT);
        View strip = new View(this);
        strip.setBackground(flag);
        return strip;
    }

    /** A slanted game-menu button; orange when primary or selected. */
    private void slant(Button b, boolean selected) {
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(90, 255, 255, 255)),
                new SlantDrawable(selected ? COLOR_ACCENT : Color.rgb(44, 42, 50), dp(10)), null));
        b.setTextColor(selected ? Color.BLACK : Color.WHITE);
        b.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD_ITALIC);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(dp(22), dp(6), dp(18), dp(6));
        b.setAllCaps(true);
        b.setStateListAnimator(null);
    }

    private static final class SlantDrawable extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final int lean;

        SlantDrawable(int color, int lean) {
            paint.setColor(color);
            this.lean = lean;
        }

        @Override
        public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect r = getBounds();
            path.reset();
            path.moveTo(r.left + lean, r.top);
            path.lineTo(r.right, r.top);
            path.lineTo(r.right - lean, r.bottom);
            path.lineTo(r.left, r.bottom);
            path.close();
            canvas.drawPath(path, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter filter) {
            paint.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    /** Title, the disc picker while no disc is loaded, PLAY and the settings button. */
    private LinearLayout buildHomePage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER_VERTICAL);
        page.setPadding(dp(56), dp(16), dp(56), dp(16));

        TextView title = makeText("CRASH TEAM RACING", 34.0f, COLOR_ACCENT);
        title.setGravity(Gravity.START);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD_ITALIC);
        page.addView(title, stacked(2));
        TextView subtitle = makeText(getString(R.string.launcher_subtitle), 14.0f, COLOR_MUTED);
        subtitle.setGravity(Gravity.START);
        page.addView(subtitle, stacked(18));

        LinearLayout disc = new LinearLayout(this);
        disc.setOrientation(LinearLayout.VERTICAL);
        disc.addView(makeSectionLabel(getString(R.string.launcher_disc_section)), stacked(8));
        disc.addView(buildDiscPanel(), stacked(18));
        discSection = disc;
        page.addView(disc, stacked(0));

        playButton = new Button(this);
        slant(playButton, true);
        playButton.setText(R.string.launcher_play);
        playButton.setTextSize(24.0f);
        playButton.setOnClickListener(view -> startGame());
        page.addView(playButton, menuButton());

        Button settingsButton = new Button(this);
        slant(settingsButton, false);
        settingsButton.setText("Pengaturan");
        settingsButton.setOnClickListener(view -> showSettings(true));
        page.addView(settingsButton, menuButton());

        Button layoutButton = new Button(this);
        slant(layoutButton, false);
        layoutButton.setText("Atur posisi tombol sentuh");
        layoutButton.setOnClickListener(view -> CTRTouchOverlay.showEditor(this));
        page.addView(layoutButton, menuButton());

        TextView credits = makeText("Sumber asli: github.com/Ufoex/ctr-native-fusion (GPL-3.0)\n"
                + "Port Android awal: Simon Butt (Simon358)\n"
                + "Dekompilasi: CTR-ModSDK", 12.0f, COLOR_MUTED);
        credits.setGravity(Gravity.START);
        page.addView(credits, stacked(0));

        return page;
    }

    private String hapticLabel() {
        return CTRTouchOverlay.HAPTIC_NAMES[CTRTouchOverlay.hapticLevel(this)];
    }

    private String shockLabel() {
        return CTRTouchOverlay.HAPTIC_NAMES[CTRTouchOverlay.shockLevel(this)];
    }

    private String padUiLabel() {
        return CTRTouchOverlay.menuButtonWithPad(this) ? "Tombol MENU" : "Sembunyikan";
    }

    private static final String[] TAB_NAMES =
            { "Tampilan", "Grafis", "Kontrol", "Balap", "Game", "Data" };

    /** Which ctrds.cfg keys each of the first five tabs shows. */
    private static final String[][] TAB_KEYS = {
        { "internal_scale", "target_fps", "aspect_mode", "show_fps", "increase_draw_distance" },
        { "fxaa", "crt", "dither", "hd_art" },
        { "touch_controls", "swap_face_buttons" },
        { "speed_stat_multiplier", "turn_stat_multiplier",
                "jump_stat_multiplier", "gravity_stat_multiplier" },
        { "unlock_all_characters", "unlock_all_gates", "unlock_all_portals",
                "skip_intro", "skip_hints" },
    };

    /** Back and title on top, category tabs on the left, the chosen category on the right. */
    private LinearLayout buildSettingsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(32), dp(10), dp(32), dp(10));
        optionValues.clear();

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("PENGATURAN");
        title.setTextSize(22.0f);
        title.setTextColor(COLOR_ACCENT);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD_ITALIC);
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
        Button back = new Button(this);
        slant(back, false);
        back.setText("\u2039 Kembali");
        back.setOnClickListener(view -> showSettings(false));
        header.addView(back);
        page.addView(header, stacked(8));

        LinearLayout body = new LinearLayout(this);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.VERTICAL);
        android.widget.FrameLayout content = new android.widget.FrameLayout(this);

        final Button[] tabButtons = new Button[TAB_NAMES.length];
        final View[] tabPages = new View[TAB_NAMES.length];
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int index = i;
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            if (i < TAB_KEYS.length) {
                for (String key : TAB_KEYS[i]) {
                    addOptionRow(rows, key);
                }
            }
            if (TAB_NAMES[i].equals("Kontrol")) {
                addControlRows(rows);
            } else if (TAB_NAMES[i].equals("Data")) {
                Button replace = new Button(this);
                skin(replace, false);
                replace.setText(R.string.setup_replace_disc);
                replace.setOnClickListener(view -> selectDiscImage());
                rows.addView(replace, stacked(0));
            }

            ScrollView scroll = new ScrollView(this);
            scroll.addView(rows);
            content.addView(scroll);
            tabPages[i] = scroll;

            Button tab = new Button(this);
            tab.setText(TAB_NAMES[i]);
            tab.setOnClickListener(view -> selectTab(tabButtons, tabPages, index));
            tabButtons[i] = tab;
            tabs.addView(tab, stacked(6));
        }
        selectTab(tabButtons, tabPages, 0);

        // Six tabs do not fit on a short screen, so the column scrolls too.
        ScrollView tabScroll = new ScrollView(this);
        tabScroll.addView(tabs);
        body.addView(tabScroll, new LinearLayout.LayoutParams(
                dp(170), LinearLayout.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.0f);
        contentParams.leftMargin = dp(16);
        body.addView(content, contentParams);
        page.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));
        return page;
    }

    private void selectTab(Button[] tabs, View[] pages, int selected) {
        for (int i = 0; i < tabs.length; i++) {
            slant(tabs[i], i == selected);
            pages[i].setVisibility(i == selected ? View.VISIBLE : View.GONE);
        }
    }

    /** One rounded row: label on the left, the control on the right. */
    private LinearLayout makeRow(LinearLayout rows, String text) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(18), dp(2), dp(8), dp(2));
        android.graphics.drawable.GradientDrawable shape =
                new android.graphics.drawable.GradientDrawable();
        shape.setColor(COLOR_PANEL);
        shape.setCornerRadius(dp(8));
        row.setBackground(shape);

        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(Color.WHITE);
        label.setTextSize(16.0f);
        row.addView(label, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
        rows.addView(row, stacked(6));
        return row;
    }

    private Button arrow(String symbol, String description) {
        Button b = new Button(this);
        b.setText(symbol);
        b.setTextSize(26.0f);
        b.setTextColor(COLOR_ACCENT);
        b.setContentDescription(description);
        android.util.TypedValue ripple = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        b.setBackgroundResource(ripple.resourceId);
        b.setPadding(0, 0, 0, 0);
        b.setStateListAnimator(null);
        return b;
    }

    private void addOptionRow(LinearLayout rows, String key) {
        for (CTRDSSettings.Option option : CTRDSSettings.OPTIONS) {
            if (!option.key.equals(key)) {
                continue;
            }
            LinearLayout row = makeRow(rows, option.label);
            TextView value = new TextView(this);
            value.setText(settings.nameOf(option));
            value.setTextColor(Color.WHITE);
            value.setTextSize(16.0f);
            value.setGravity(Gravity.CENTER);
            value.setTag(option);

            Button previous = arrow("\u2039", option.label + " sebelumnya");
            previous.setOnClickListener(view -> step(option, value, -1));
            Button next = arrow("\u203a", option.label + " berikutnya");
            next.setOnClickListener(view -> step(option, value, 1));

            row.addView(previous, new LinearLayout.LayoutParams(dp(48), dp(48)));
            row.addView(value, new LinearLayout.LayoutParams(
                    dp(120), LinearLayout.LayoutParams.WRAP_CONTENT));
            row.addView(next, new LinearLayout.LayoutParams(dp(48), dp(48)));
            optionValues.add(value);
        }
    }

    private void step(CTRDSSettings.Option option, TextView value, int direction) {
        settings.cycle(option, direction);
        value.setText(settings.nameOf(option));
        settings.save();
    }

    private Button addActionRow(LinearLayout rows, String label, String text) {
        LinearLayout row = makeRow(rows, label);
        Button b = new Button(this);
        skin(b, false);
        b.setText(text);
        row.addView(b, new LinearLayout.LayoutParams(
                dp(216), LinearLayout.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private void addControlRows(LinearLayout rows) {
        addActionRow(rows, "Mapping gamepad", "Atur")
                .setOnClickListener(view -> CTRGamepadMapping.show(this));

        Button haptic = addActionRow(rows, "Getar tombol", hapticLabel());
        haptic.setOnClickListener(view -> {
            CTRTouchOverlay.setHapticLevel(this, (CTRTouchOverlay.hapticLevel(this) + 1)
                    % CTRTouchOverlay.HAPTIC_NAMES.length);
            haptic.setText(hapticLabel());
            CTRTouchOverlay.buzz(this); // feel the new strength right away
        });

        Button shock = addActionRow(rows, "Getar saat kena", shockLabel());
        shock.setOnClickListener(view -> {
            CTRTouchOverlay.setShockLevel(this, (CTRTouchOverlay.shockLevel(this) + 1)
                    % CTRTouchOverlay.HAPTIC_NAMES.length);
            shock.setText(shockLabel());
            CTRTouchOverlay.shock(this, 1f, 250); // feel the new strength right away
        });

        Button pad = addActionRow(rows, "Saat gamepad terhubung", padUiLabel());
        pad.setOnClickListener(view -> {
            CTRTouchOverlay.setMenuButtonWithPad(this,
                    !CTRTouchOverlay.menuButtonWithPad(this));
            pad.setText(padUiLabel());
        });
    }

    private LinearLayout.LayoutParams menuButton() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                dp(320), LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(10);
        return params;
    }

    private void showSettings(boolean show) {
        homePage.setVisibility(show ? View.GONE : View.VISIBLE);
        settingsPage.setVisibility(show ? View.VISIBLE : View.GONE);
        scroller.scrollTo(0, 0);
    }

    @Override
    public void onBackPressed() {
        if ((settingsPage != null) && (settingsPage.getVisibility() == View.VISIBLE)) {
            showSettings(false);
            return;
        }
        super.onBackPressed();
    }

    private LinearLayout buildDiscPanel() {
        LinearLayout panel = makePanel();

        discText = makeText("", 15.0f, COLOR_MUTED);
        discText.setGravity(Gravity.START);
        panel.addView(discText, stacked(10));

        statusText = makeText(getString(R.string.setup_instructions), 13.0f, COLOR_MUTED);
        statusText.setGravity(Gravity.START);
        panel.addView(statusText, stacked(10));

        importProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        importProgress.setMax(100);
        importProgress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        progressParams.bottomMargin = dp(12);
        panel.addView(importProgress, progressParams);

        importButton = new Button(this);
        skin(importButton, false);
        importButton.setOnClickListener(view -> selectDiscImage());
        panel.addView(importButton);

        return panel;
    }

    private void refreshOptionButtons() {
        for (TextView value : optionValues) {
            value.setText(settings.nameOf((CTRDSSettings.Option) value.getTag()));
        }
    }

    private void refreshDiscStatus() {
        if ((discText == null) || (importButton == null) || (playButton == null)) {
            return;
        }

        File disc = getImportedDiscImage();
        boolean present = disc.isFile();
        boolean valid = present && isUsableDiscImage(disc);

        if (valid) {
            int label = isChdImage(disc) ? R.string.launcher_disc_ready_chd : R.string.launcher_disc_ready;
            discText.setText(getString(label, disc.length() / (1024L * 1024L)));
            discText.setTextColor(Color.WHITE);
            statusText.setText(R.string.launcher_disc_replace_hint);
            statusText.setTextColor(COLOR_MUTED);
            importButton.setText(R.string.setup_replace_disc);
        } else {
            discText.setText(getString(present ? R.string.setup_invalid_disc : R.string.setup_no_disc));
            discText.setTextColor(present ? COLOR_WARN : COLOR_MUTED);
            statusText.setText(R.string.setup_instructions);
            statusText.setTextColor(COLOR_MUTED);
            importButton.setText(present ? R.string.setup_replace_disc : R.string.setup_select_disc);
        }

        playButton.setEnabled(valid);
        playButton.setAlpha(valid ? 1.0f : 0.4f);

        // Once a disc is in, the picker is out of the way (it moves to settings).
        discSection.setVisibility((valid && !importInProgress) ? View.GONE : View.VISIBLE);
    }

    private void startGame() {
        if (importInProgress) {
            return;
        }

        settings.save();
        launchGame();
    }

    private void selectDiscImage() {
        if (importInProgress) {
            return;
        }

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(intent, REQUEST_DISC_IMAGE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if ((requestCode != REQUEST_DISC_IMAGE) || (resultCode != RESULT_OK) || (data == null) || (data.getData() == null)) {
            return;
        }

        importDiscImage(data.getData());
    }

    private long querySourceSize(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[] {OpenableColumns.SIZE}, null, null, null)) {
            if ((cursor != null) && cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getLong(0);
            }
        } catch (Exception | Error exception) {
            return -1;
        }

        return -1;
    }

    private void importDiscImage(Uri uri) {
        importInProgress = true;
        // Progress is shown on the home page, also when replacing from settings.
        showSettings(false);
        discSection.setVisibility(View.VISIBLE);
        importButton.setEnabled(false);
        playButton.setEnabled(false);

        long sourceSize = querySourceSize(uri);
        importProgress.setIndeterminate(sourceSize <= 0);
        importProgress.setProgress(0);
        importProgress.setVisibility(View.VISIBLE);
        statusText.setText(R.string.setup_importing_disc);
        statusText.setTextColor(COLOR_MUTED);

        Thread worker = new Thread(() -> copyDiscImage(uri, sourceSize), "CTR disc import");
        worker.start();
    }

    private void copyDiscImage(Uri uri, long sourceSize) {
        File assetDirectory = getAssetDirectory();
        File temporary = new File(assetDirectory, "ctr-u.importing");

        try {
            if (!assetDirectory.isDirectory() && !assetDirectory.mkdirs()) {
                throw new IOException("Could not create the app asset directory");
            }

            if (temporary.exists() && !temporary.delete()) {
                throw new IOException("Could not replace an incomplete import");
            }

            ContentResolver resolver = getContentResolver();
            try (InputStream input = resolver.openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(temporary)) {
                if (input == null) {
                    throw new IOException("The selected file could not be opened");
                }

                byte[] buffer = new byte[COPY_BUFFER_SIZE];
                long copied = 0;
                int lastProgress = -1;
                int read;

                while ((read = input.read(buffer)) != -1) {
                    if (read == 0) {
                        continue;
                    }

                    output.write(buffer, 0, read);
                    copied += read;

                    if (sourceSize > 0) {
                        int progress = (int)Math.min(100, copied * 100 / sourceSize);
                        if (progress != lastProgress) {
                            lastProgress = progress;
                            int displayProgress = progress;
                            runOnUiThread(() -> updateImportProgress(displayProgress));
                        }
                    }
                }

                output.getFD().sync();
            }

            // What it is decides what it gets called, and the native side looks
            // for both names.
            boolean chd = isChdImage(temporary);

            if (!chd && !isRetailDiscImage(temporary)) {
                throw new IOException("The selected file is not a raw NTSC-U BIN or a CHD image");
            }

            File destination = chd ? getImportedChdImage() : getImportedBinImage();
            File other = chd ? getImportedBinImage() : getImportedChdImage();

            // Only one disc image may be left behind, or which one loads becomes
            // a matter of which name the native side happens to look for first.
            if (other.exists() && !other.delete()) {
                throw new IOException("Could not remove the previous disc image");
            }

            if (destination.exists() && !destination.delete()) {
                throw new IOException("Could not replace the previous disc image");
            }

            if (!temporary.renameTo(destination)) {
                throw new IOException("Could not finish the disc image import");
            }

            runOnUiThread(this::finishImport);
        } catch (Exception exception) {
            temporary.delete();
            String detail = exception.getMessage();
            if ((detail == null) || detail.isEmpty()) {
                detail = exception.getClass().getSimpleName();
            }

            String error = detail;
            runOnUiThread(() -> showImportError(error));
        }
    }

    /**
     * Imports land back on the launcher rather than starting the game. Picking a
     * disc is usually the first thing you do, and the settings underneath are
     * the second -- jumping straight into the game skips past them.
     */
    private void finishImport() {
        importInProgress = false;
        importProgress.setVisibility(View.GONE);
        importButton.setEnabled(true);
        refreshDiscStatus();
    }

    private void updateImportProgress(int progress) {
        importProgress.setProgress(progress);
        statusText.setText(getString(R.string.setup_import_progress, progress));
    }

    private void showImportError(String error) {
        importInProgress = false;
        importProgress.setVisibility(View.GONE);
        importButton.setEnabled(true);
        refreshDiscStatus();

        // After refreshDiscStatus, so the reason the import failed is what stays
        // on screen rather than the generic instructions.
        discSection.setVisibility(View.VISIBLE);
        importButton.setText(R.string.setup_select_another_disc);
        statusText.setText(error);
        statusText.setTextColor(COLOR_WARN);
    }

    private boolean isRetailDiscImage(File image) {
        if (!image.isFile() || (image.length() < (long)(PVD_LBA + 1) * RAW_SECTOR_SIZE) || ((image.length() % RAW_SECTOR_SIZE) != 0)) {
            return false;
        }

        byte[] sector = new byte[RAW_SECTOR_SIZE];
        try (RandomAccessFile file = new RandomAccessFile(image, "r")) {
            file.seek((long)PVD_LBA * RAW_SECTOR_SIZE);
            file.readFully(sector);
        } catch (IOException exception) {
            return false;
        }

        if ((sector[0] != 0) || (sector[11] != 0) || (sector[15] != 2)) {
            return false;
        }

        for (int i = 1; i < 11; i++) {
            if ((sector[i] & 0xff) != 0xff) {
                return false;
            }
        }

        return (sector[FORM1_DATA_OFFSET] == 1)
                && (sector[FORM1_DATA_OFFSET + 1] == 'C')
                && (sector[FORM1_DATA_OFFSET + 2] == 'D')
                && (sector[FORM1_DATA_OFFSET + 3] == '0')
                && (sector[FORM1_DATA_OFFSET + 4] == '0')
                && (sector[FORM1_DATA_OFFSET + 5] == '1')
                && (sector[FORM1_DATA_OFFSET + 6] == 1);
    }

    private void launchGame() {
        // Deliberately not finishing: coming back from the game lands on the
        // launcher again, which is where the settings are.
        startActivity(new Intent(this, CTRNativeActivity.class));
    }
}
