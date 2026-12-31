package com.ctrnative;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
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
    private static final int REQUEST_EXPORT_SAVE = 1002;
    private static final int REQUEST_IMPORT_SAVE = 1003;
    private static final int REQUEST_EXPORT_LOG = 1004;
    private View debugLogRow;
    private View steerSaveRow;
    private View steerProfileRow;
    private Button antiSwingButton;
    private Button steerProfile;
    /** A memory card file is far smaller than this; anything bigger is not a save. */
    private static final int MAX_SAVE_BYTES = 1024 * 1024;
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
        applyHouseDefaults();
        applyJosjisOnDefault();
        applyStretchDefault();
        applySkipIntroDefault();
        applySteerDefault();
        applyAntiSwingDefault();
        buildLauncherView();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ((android.hardware.input.InputManager) getSystemService(INPUT_SERVICE))
                .registerInputDeviceListener(padListener, null);
        updatePadRows();
        // The exit popup in the game can switch the control mode. The game runs
        // in its own process, so ask for the file to be read again.
        getSharedPreferences("experimental", MODE_PRIVATE | MODE_MULTI_PROCESS);
        updateLayoutButton();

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

    /** Menu buttons read from the left; small ones stay centred. */
    private void slant(Button b, boolean selected) {
        CTRUi.slant(b, selected);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    }

    private void skin(Button b, boolean primary) {
        CTRUi.slant(b, primary);
    }

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(CTRUi.wrap(base));
    }

    private String t(String english, String indonesian) {
        return CTRUi.t(this, english, indonesian);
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
        // The cutout mode alone is not enough: the content must also be told not
        // to stay inside the system insets, as the game screen already does.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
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
        homePage = withArtwork(scroller);
        settingsPage = buildSettingsPage();
        settingsPage.setVisibility(View.GONE);

        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f);
        root.addView(homePage, fill);
        root.addView(settingsPage, new LinearLayout.LayoutParams(fill));
        setContentView(root);

        if (reopenSettings) {
            reopenSettings = false;
            showSettings(true);
        }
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
        LinearLayout.LayoutParams badge = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badge.bottomMargin = dp(14);
        page.addView(goldBadge("Port From Flagie"), badge);

        LinearLayout disc = new LinearLayout(this);
        disc.setOrientation(LinearLayout.VERTICAL);
        disc.addView(makeSectionLabel(getString(R.string.launcher_disc_section)), stacked(8));
        disc.addView(buildDiscPanel(), stacked(18));
        discSection = disc;

        playButton = new Button(this);
        slant(playButton, true);
        playButton.setText(R.string.launcher_play);
        playButton.setTextSize(24.0f);
        playButton.setOnClickListener(view -> startGame());
        page.addView(playButton, menuButton());

        Button settingsButton = new Button(this);
        slant(settingsButton, false);
        settingsButton.setText(t("Settings", "Pengaturan"));
        settingsButton.setOnClickListener(view -> showSettings(true));
        page.addView(settingsButton, menuButton());

        layoutButton = new Button(this);
        slant(layoutButton, false);
        layoutButton.setText(t("Edit touch buttons", "Atur posisi tombol sentuh"));
        layoutButton.setOnClickListener(view -> CTRTouchOverlay.showEditor(this));
        page.addView(layoutButton, menuButton());
        updateLayoutButton();

        TextView credits = makeText(t("Original source: ", "Sumber asli: ")
                + "CTR Fusion (GPL-3.0): https://github.com/Ufoex/ctr-native-fusion\n"
                + t("Initial Android port: ", "Port Android awal: ") + "Simon Butt (Simon358)\n"
                + "CTR Native: https://github.com/Simon358/ctr-native-android\n"
                + t("Decompilation: ", "Dekompilasi: ") + "CTR-ModSDK", 12.0f, COLOR_MUTED);
        credits.setGravity(Gravity.START);
        credits.setLinkTextColor(COLOR_ACCENT);
        android.text.util.Linkify.addLinks(credits, android.text.util.Linkify.WEB_URLS);
        page.addView(credits, stacked(0));

        // Left: title and menu. Right: disc, disc status and version.
        LinearLayout columns = new LinearLayout(this);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.addView(page, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.2f));

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.BOTTOM);
        side.setPadding(0, dp(16), dp(48), dp(16));
        side.addView(disc, stacked(0));

        LinearLayout info = makePanel();
        discLine = makeText("", 14.0f, Color.WHITE);
        discLine.setGravity(Gravity.START);
        info.addView(discLine, stacked(0));
        side.addView(info, stacked(10));
        discInfo = info;

        homeLogButton = new Button(this);
        slant(homeLogButton, false);
        homeLogButton.setText(t("Save debug log", "Simpan log debug"));
        homeLogButton.setOnClickListener(view -> exportDebugLog());
        side.addView(homeLogButton, stacked(10));

        TextView version = makeText(versionLabel(), 12.0f, COLOR_MUTED);
        version.setGravity(Gravity.END);
        side.addView(version, stacked(0));

        columns.addView(side, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1.0f));
        return columns;
    }

    private TextView discLine;
    private LinearLayout discInfo;
    private Button homeLogButton;
    private Button layoutButton;

    /** Josjis Movement has no buttons to arrange, so the editor entry is hidden. */
    private void updateLayoutButton() {
        if (layoutButton != null) {
            layoutButton.setVisibility(
                    CTRTouchOverlay.autoDrive(this) ? View.GONE : View.VISIBLE);
        }
    }

    /** The home log button only exists while debug mode is switched on. */
    private void updateHomeLogButton() {
        if (homeLogButton == null) {
            return;
        }
        boolean on = false;
        for (CTRDSSettings.Option option : CTRDSSettings.OPTIONS) {
            if (option.key.equals("debug_mode")) {
                on = option.names[1].equals(settings.nameOf(option));
            }
        }
        homeLogButton.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private String versionLabel() {
        try {
            return t("Version ", "Versi ")
                    + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private String hapticName(int level) {
        String[] english = { "Off", "Light", "Medium", "Strong" };
        return t(english[level], CTRTouchOverlay.HAPTIC_NAMES[level]);
    }

    private String hapticLabel() {
        return hapticName(CTRTouchOverlay.hapticLevel(this));
    }

    private String shockLabel() {
        return hapticName(CTRTouchOverlay.shockLevel(this));
    }

    private String padUiLabel() {
        return CTRTouchOverlay.menuButtonWithPad(this)
                ? t("MENU only", "Tombol MENU") : t("Hide all", "Sembunyikan");
    }

    /** Indonesian wording for the option rows; English comes from CTRDSSettings. */
    private static final String[][] INDONESIAN = {
        { "Resolution", "Resolusi" }, { "Frame cap", "Batas FPS" }, { "Aspect", "Rasio layar" },
        { "Show FPS", "Tampilkan FPS" }, { "CRT filter", "Filter CRT" },
        { "Upscaled 2D art", "Gambar 2D HD" }, { "Swap A/B and X/Y", "Tukar A/B dan X/Y" },
        { "Touch controls", "Tombol sentuh" }, { "Draw distance", "Jarak pandang" },
        { "Speed", "Kecepatan" }, { "Turn", "Belok" }, { "Jump", "Lompat" },
        { "Gravity", "Gravitasi" }, { "Unlock characters", "Buka semua karakter" },
        { "Unlock gates", "Buka semua gerbang" }, { "Unlock portals", "Buka semua portal" },
        { "Skip intro", "Lewati intro" }, { "Skip hints", "Lewati petunjuk" },
        { "Off", "Mati" }, { "On", "Nyala" }, { "Unlimited", "Tanpa batas" },
        { "Auto", "Otomatis" }, { "Always", "Selalu" }, { "Never", "Tidak pernah" },
        { "Far", "Jauh" }, { "Near", "Dekat" }, { "Stretch", "Regangkan" },
        { "Soft", "Halus" }, { "Medium", "Sedang" }, { "Strong", "Kuat" },
        { "Smooth geometry", "Geometri halus" }, { "Debug mode", "Mode debug" },
        { "Custom steering: turning", "Belok Custom: biasa" },
        { "Custom steering: drifting", "Belok Custom: ngepot" },
        { "Test: magenta background", "Tes: latar ungu" },
        { "Test: no screen-as-texture", "Tes: tanpa layar jadi tekstur" },
        { "Test: no heat haze", "Tes: matikan uap panas" },
        { "Custom character (P1)", "Karakter kustom (P1)" },
        { "Model & kart", "Model & kart" },
        { "HUD icon", "Ikon HUD" },
        { "Engine class", "Kelas mesin" },
        { "P1 Speed", "Speed P1" },
        { "P1 Turn", "Turn P1" },
        { "P1 Jump", "Jump P1" },
        { "P1 Gravity", "Gravity P1" },
        { "Default", "Bawaan" },
    };

    private String word(String english) {
        if (CTRUi.indonesian(this)) {
            for (String[] pair : INDONESIAN) {
                if (pair[0].equals(english)) {
                    return pair[1];
                }
            }
        }
        return english;
    }

    /** Set across recreate() so a language change lands back on the settings page. */
    private static boolean reopenSettings;

    private static final String[] TAB_NAMES =
            { "Tampilan", "Grafis", "Kontrol", "Balap", "Kustom", "Game", "Data" };

    private static final String[] TAB_NAMES_EN =
            { "Display", "Graphics", "Controls", "Racing", "Custom", "Game", "Data" };

    /** Which ctrds.cfg keys each tab shows (before Data). */
    private static final String[][] TAB_KEYS = {
        { "internal_scale", "target_fps", "aspect_mode", "stretch_screen", "show_fps" },
        { "increase_draw_distance", "smooth_geometry", "fxaa", "crt", "dither", "hd_art" },
        { "touch_controls", "swap_face_buttons" },
        { "speed_stat_multiplier", "turn_stat_multiplier",
                "jump_stat_multiplier", "gravity_stat_multiplier" },
        { "custom_char_enabled", "custom_char_model", "custom_char_icon",
                "custom_char_engine", "custom_char_speed", "custom_char_turn",
                "custom_char_jump", "custom_char_gravity" },
        { "unlock_all_characters", "unlock_all_gates", "unlock_all_portals",
                "skip_intro", "skip_hints" },
    };

    /** Back and title on top, category tabs on the left, the chosen category on the right. */
    private LinearLayout buildSettingsPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(48), dp(10), dp(48), dp(10));
        optionValues.clear();

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText(t("SETTINGS", "PENGATURAN"));
        title.setTextSize(22.0f);
        title.setTextColor(COLOR_ACCENT);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD_ITALIC);
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
        Button back = new Button(this);
        slant(back, false);
        back.setText(t("\u2039 Back", "\u2039 Kembali"));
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
            if (i == 0) {
                Button language = addActionRow(rows, t("Language", "Bahasa"),
                        t("English", "Indonesia"));
                language.setOnClickListener(view -> {
                    CTRUi.setIndonesian(this, !CTRUi.indonesian(this));
                    reopenSettings = true;
                    recreate();
                });
            }
            if (i < TAB_KEYS.length) {
                for (String key : TAB_KEYS[i]) {
                    addOptionRow(rows, key);
                }
            }
            if (TAB_NAMES[i].equals("Kontrol")) {
                addControlRows(rows);
            } else if (TAB_NAMES[i].equals("Data")) {
                addActionRow(rows, t("Save game", "Save game"), t("Export", "Ekspor"))
                        .setOnClickListener(view -> exportSave());
                addActionRow(rows, t("Save game", "Save game"), t("Import", "Impor"))
                        .setOnClickListener(view -> pickSave());
                Button replace = addActionRow(rows, t("Disc image", "Disc image"),
                        t("Replace", "Ganti"));
                replace.setOnClickListener(view -> selectDiscImage());

                // Everything for debugging lives here.
                for (String key : new String[] { "debug_mode", "debug_magenta",
                        "debug_no_feedback", "debug_no_heat", "debug_screenshot" }) {
                    addOptionRow(rows, key);
                }
                Button debug = addActionRow(rows, "Josjis debug", josjisDebugLabel());
                debug.setOnClickListener(view -> {
                    CTRTouchOverlay.setJosjisDebug(this, !CTRTouchOverlay.josjisDebug(this));
                    debug.setText(josjisDebugLabel());
                    updateDebugRows();
                });
                // One button: it saves the logs of whatever debugging is on.
                Button log = addActionRow(rows, t("Debug log", "Log debug"), t("Save", "Simpan"));
                log.setOnClickListener(view -> exportDebugLog());
                debugLogRow = (View) log.getParent();
                updateDebugRows();
            }

            ScrollView scroll = new ScrollView(this);
            scroll.addView(rows);
            content.addView(scroll);
            tabPages[i] = scroll;

            Button tab = new Button(this);
            tab.setText(t(TAB_NAMES_EN[i], TAB_NAMES[i]));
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

    private TextView smoothValue;
    private TextView rangeValue;
    private int smoothRange = 2; // smooth_geometry: 2 near, 1 far

    private static CTRDSSettings.Option option(String key) {
        for (CTRDSSettings.Option option : CTRDSSettings.OPTIONS) {
            if (option.key.equals(key)) {
                return option;
            }
        }
        throw new IllegalArgumentException(key);
    }

    /** Off / Soft / Medium / Strong, with Near / Far underneath while it is on. */
    private void addSmoothRows(LinearLayout rows) {
        smoothValue = addStepRow(rows, word("Smooth geometry"), direction -> {
            int level = (smoothLevel() + direction + 4) % 4;
            settings.set(option("smooth_geometry"), level == 0 ? 0 : smoothRange);
            if (level != 0) {
                settings.set(option("smooth_strength"), level);
            }
        });
        rangeValue = addStepRow(rows, t("Range", "Jangkauan"), direction -> {
            smoothRange = smoothRange == 2 ? 1 : 2;
            settings.set(option("smooth_geometry"), smoothRange);
        });
        refreshSmoothRows();
    }

    /** 0 off, 1 soft, 2 medium, 3 strong. */
    private int smoothLevel() {
        if (settings.get(option("smooth_geometry")) == 0) {
            return 0;
        }
        CTRDSSettings.Option strength = option("smooth_strength");
        return strength.indexOf(settings.get(strength)) + 1;
    }

    private void refreshSmoothRows() {
        if (smoothValue == null) {
            return;
        }
        int range = settings.get(option("smooth_geometry"));
        if (range != 0) {
            smoothRange = range;
        }
        String[] levels = { "Off", "Soft", "Medium", "Strong" };
        smoothValue.setText(word(levels[smoothLevel()]));
        rangeValue.setText(word(smoothRange == 2 ? "Near" : "Far"));
        ((View) rangeValue.getParent()).setVisibility(range == 0 ? View.GONE : View.VISIBLE);
    }

    private interface Step {
        void move(int direction);
    }

    private TextView addStepRow(LinearLayout rows, String label, Step step) {
        LinearLayout row = makeRow(rows, label);
        TextView value = new TextView(this);
        value.setTextColor(Color.WHITE);
        value.setTextSize(16.0f);
        value.setGravity(Gravity.CENTER);
        for (int direction : new int[] { -1, 1 }) {
            Button button = arrow(direction < 0 ? "\u2039" : "\u203a",
                    label + (direction < 0 ? t(" previous", " sebelumnya")
                            : t(" next", " berikutnya")));
            button.setOnClickListener(view -> {
                step.move(direction);
                settings.save();
                refreshSmoothRows();
            });
            if (direction > 0) {
                row.addView(value, new LinearLayout.LayoutParams(
                        dp(120), LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            row.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        return value;
    }

    private void addOptionRow(LinearLayout rows, String key) {
        if (key.equals("smooth_geometry")) {
            addSmoothRows(rows);
            return;
        }
        for (CTRDSSettings.Option option : CTRDSSettings.OPTIONS) {
            if (!option.key.equals(key)) {
                continue;
            }
            LinearLayout row = makeRow(rows, word(option.label));
            TextView value = new TextView(this);
            value.setText(word(settings.nameOf(option)));
            value.setTextColor(Color.WHITE);
            value.setTextSize(16.0f);
            value.setGravity(Gravity.CENTER);
            value.setTag(option);

            Button previous = arrow("\u2039", word(option.label) + t(" previous", " sebelumnya"));
            previous.setOnClickListener(view -> step(option, value, -1));
            Button next = arrow("\u203a", word(option.label) + t(" next", " berikutnya"));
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
        value.setText(word(settings.nameOf(option)));
        settings.save();
        updateDebugRows();
    }

    /** The test switches and the log button only show while debug mode is on. */
    private void updateDebugRows() {
        updateHomeLogButton();
        if (debugLogRow == null) {
            return;
        }
        boolean on = false;
        for (TextView value : optionValues) {
            CTRDSSettings.Option option = (CTRDSSettings.Option) value.getTag();
            if (option.key.equals("debug_mode")) {
                on = option.names[1].equals(settings.nameOf(option));
            }
        }
        for (TextView value : optionValues) {
            String key = ((CTRDSSettings.Option) value.getTag()).key;
            if (key.equals("debug_magenta") || key.equals("debug_no_feedback")
                    || key.equals("debug_no_heat") || key.equals("debug_screenshot")) {
                ((View) value.getParent()).setVisibility(on ? View.VISIBLE : View.GONE);
            }
            // The steering settings follow the Custom choice.
            if (key.startsWith("josjis_")) {
                ((View) value.getParent()).setVisibility(
                        CTRTouchOverlay.josjisSteer(this) == 2 ? View.VISIBLE : View.GONE);
            }
        }
        final int steer = CTRTouchOverlay.josjisSteer(this) == 2 ? View.VISIBLE : View.GONE;
        debugLogRow.setVisibility(
                on || CTRTouchOverlay.josjisDebug(this) ? View.VISIBLE : View.GONE);
        steerSaveRow.setVisibility(steer);
        steerProfileRow.setVisibility(steer);
        // The popup in the game can change it too.
        antiSwingButton.setText(CTRSteerTuning.antiSwingText(this));
        steerProfile.setText(steerProfileText(CTRSteerTuning.active(this)));
    }

    // Choosing a profile slot copies it into the settings the game reads.
    private String steerProfileText(int slot) {
        return CTRSteerTuning.describe(this, slot);
    }

    private void nextSteerProfile() {
        int slot = (CTRSteerTuning.active(this) % 3) + 1;
        CTRSteerTuning.setActive(this, slot);
        // An empty slot leaves the current values, ready to be saved into it.
        if (CTRSteerTuning.turn(this, slot) != 0) {
            settings.set(CTRSteerTuning.option("josjis_turn"), CTRSteerTuning.turn(this, slot));
            settings.set(CTRSteerTuning.option("josjis_drift"), CTRSteerTuning.drift(this, slot));
            settings.save();
            refreshOptionButtons();
        }
        updateDebugRows();
    }

    private void saveSteerProfile() {
        boolean ok = CTRSteerTuning.save(this, CTRSteerTuning.active(this),
                settings.get(CTRSteerTuning.option("josjis_turn")),
                settings.get(CTRSteerTuning.option("josjis_drift")));
        updateDebugRows();
        toast(ok ? t("Profile saved.", "Profil tersimpan.")
                : t("Saving failed.", "Gagal menyimpan."));
    }

    private File getDebugLog() {
        return new File(getAssetDirectory(), "debug_gfx.txt");
    }

    private File getJosjisLog() {
        File root = getExternalFilesDir(null);
        return root == null ? null : new File(root, CTRTouchOverlay.JOSJIS_LOG);
    }

    private void exportDebugLog() {
        File josjis = getJosjisLog();
        if (!getDebugLog().isFile() && (josjis == null || !josjis.isFile())) {
            toast(t("No log yet. Play first with debug mode on.",
                    "Belum ada log. Main dulu dengan mode debug nyala."));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "ctr-debug.zip");
        startActivityForResult(intent, REQUEST_EXPORT_LOG);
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

    private View mapRow;
    private View padRow;

    private final android.hardware.input.InputManager.InputDeviceListener padListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
                @Override
                public void onInputDeviceAdded(int id) {
                    updatePadRows();
                }

                @Override
                public void onInputDeviceRemoved(int id) {
                    updatePadRows();
                }

                @Override
                public void onInputDeviceChanged(int id) {
                    updatePadRows();
                }
            };

    private static boolean gamepadConnected() {
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && (d.getSources()
                    & android.view.InputDevice.SOURCE_GAMEPAD)
                    == android.view.InputDevice.SOURCE_GAMEPAD) {
                return true;
            }
        }
        return false;
    }

    /** Gamepad-only settings are listed only while a gamepad is connected. */
    private void updatePadRows() {
        int visibility = gamepadConnected() ? View.VISIBLE : View.GONE;
        for (TextView value : optionValues) {
            if (((CTRDSSettings.Option) value.getTag()).key.equals("swap_face_buttons")) {
                ((View) value.getParent()).setVisibility(visibility);
            }
        }
        if (mapRow != null) {
            mapRow.setVisibility(visibility);
        }
        if (padRow != null) {
            padRow.setVisibility(visibility);
        }
    }

    @Override
    protected void onPause() {
        ((android.hardware.input.InputManager) getSystemService(INPUT_SERVICE))
                .unregisterInputDeviceListener(padListener);
        super.onPause();
    }

    /** Home screen artwork behind the menu, darkened on the left for readability. */
    private View withArtwork(View content) {
        final android.widget.ImageView art = new android.widget.ImageView(this) {
            @Override
            protected boolean setFrame(int left, int top, int right, int bottom) {
                android.graphics.drawable.Drawable d = getDrawable();
                if (d != null) {
                    float w = right - left, h = bottom - top;
                    float scale = Math.max(w / d.getIntrinsicWidth(), h / d.getIntrinsicHeight());
                    android.graphics.Matrix m = new android.graphics.Matrix();
                    m.setScale(scale, scale);
                    // Crop less at the top so the logo in the picture stays visible.
                    m.postTranslate((w - d.getIntrinsicWidth() * scale) / 2f,
                            (h - d.getIntrinsicHeight() * scale) * 0.25f);
                    setImageMatrix(m);
                }
                return super.setFrame(left, top, right, bottom);
            }
        };
        art.setScaleType(android.widget.ImageView.ScaleType.MATRIX);
        art.setImageResource(R.drawable.launcher_bg);

        View shade = new View(this);
        shade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] { 0xE6000000, 0x99000000, 0x00000000 }));

        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(art, new android.widget.FrameLayout.LayoutParams(-1, -1));
        frame.addView(shade, new android.widget.FrameLayout.LayoutParams(-1, -1));
        frame.addView(content, new android.widget.FrameLayout.LayoutParams(-1, -1));
        return frame;
    }

    /** Gold badge with a glow and a highlight that slowly sweeps across it. */
    private TextView goldBadge(String text) {
        final android.graphics.Matrix sweep = new android.graphics.Matrix();
        final TextView badge = new TextView(this) {
            private android.graphics.LinearGradient gold;
            private final android.animation.ValueAnimator animator =
                    android.animation.ValueAnimator.ofFloat(0f, 1f);

            @Override
            protected void onSizeChanged(int w, int h, int oldW, int oldH) {
                super.onSizeChanged(w, h, oldW, oldH);
                gold = new android.graphics.LinearGradient(0, 0, w, h,
                        new int[] { 0xFFB8860B, 0xFFFFD700, 0xFFFFF6C2, 0xFFFFD700, 0xFFB8860B },
                        null, android.graphics.Shader.TileMode.MIRROR);
                getPaint().setShader(gold);
            }

            @Override
            protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                animator.setDuration(4000);
                animator.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                animator.setInterpolator(new android.view.animation.LinearInterpolator());
                animator.removeAllUpdateListeners();
                animator.addUpdateListener(a -> {
                    if (gold != null) {
                        // Two widths is one full mirrored period, so the loop is seamless.
                        sweep.setTranslate((Float) a.getAnimatedValue() * getWidth() * 2f, 0);
                        gold.setLocalMatrix(sweep);
                        invalidate();
                    }
                });
                animator.start();
            }

            @Override
            protected void onDetachedFromWindow() {
                animator.cancel();
                super.onDetachedFromWindow();
            }
        };
        badge.setText(text);
        badge.setTextSize(17.0f);
        badge.setTypeface(android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD_ITALIC);
        badge.setPadding(dp(20), dp(6), dp(22), dp(6));
        badge.getPaint().setShadowLayer(dp(6), 0, 0, 0xCCFFC400);

        badge.setBackground(CTRUi.slantFrame(0xB3000000, 0xFFFFD700, dp(2), dp(8)));
        return badge;
    }

    private void addControlRows(LinearLayout rows) {
        Button map = addActionRow(rows, t("Gamepad mapping", "Mapping gamepad"), t("Set", "Atur"));
        map.setOnClickListener(view -> CTRGamepadMapping.show(this, new File(getAssetDirectory(), "padmap.cfg")));
        mapRow = (View) map.getParent();

        Button haptic = addActionRow(rows, t("Button vibration", "Getar tombol"), hapticLabel());
        haptic.setOnClickListener(view -> {
            CTRTouchOverlay.setHapticLevel(this, (CTRTouchOverlay.hapticLevel(this) + 1)
                    % CTRTouchOverlay.HAPTIC_NAMES.length);
            haptic.setText(hapticLabel());
            CTRTouchOverlay.buzz(this); // feel the new strength right away
        });

        Button shock = addActionRow(rows, t("Hit vibration", "Getar saat kena"), shockLabel());
        shock.setOnClickListener(view -> {
            CTRTouchOverlay.setShockLevel(this, (CTRTouchOverlay.shockLevel(this) + 1)
                    % CTRTouchOverlay.HAPTIC_NAMES.length);
            shock.setText(shockLabel());
            CTRTouchOverlay.shock(this, 1f, 250); // feel the new strength right away
        });

        Button auto = addActionRow(rows,
                "Josjis Movement", autoDriveLabel());
        auto.setOnClickListener(view -> {
            CTRTouchOverlay.setAutoDrive(this, !CTRTouchOverlay.autoDrive(this));
            auto.setText(autoDriveLabel());
            updateLayoutButton();
        });

        Button steer = addActionRow(rows, t("Josjis steering", "Belok Josjis"),
                josjisSteerLabel());
        steer.setOnClickListener(view -> {
            // Normal, Sharp, Custom.
            final int mode = CTRTouchOverlay.josjisSteer(this);
            CTRTouchOverlay.setJosjisSteer(this, mode == 1 ? 0 : mode == 0 ? 2 : 1);
            steer.setText(josjisSteerLabel());
            updateDebugRows();
        });

        // Only shown while Custom is picked.
        addOptionRow(rows, "josjis_turn");
        addOptionRow(rows, "josjis_drift");
        steerProfile = addActionRow(rows, t("Steering profile", "Profil belok"), "");
        steerProfile.setOnClickListener(view -> nextSteerProfile());
        steerProfileRow = (View) steerProfile.getParent();
        Button keep = addActionRow(rows, t("Save to profile", "Simpan ke profil"),
                t("Save", "Simpan"));
        keep.setOnClickListener(view -> saveSteerProfile());
        steerSaveRow = (View) keep.getParent();

        Button swing = addActionRow(rows, "Anti swing", CTRSteerTuning.antiSwingText(this));
        swing.setOnClickListener(view -> {
            CTRSteerTuning.toggleAntiSwing(this);
            swing.setText(CTRSteerTuning.antiSwingText(this));
        });
        antiSwingButton = swing;

        Button tap = addActionRow(rows, t("Josjis tap", "Tap Josjis"), josjisTapLabel());
        tap.setOnClickListener(view -> {
            // Nos -> drift then nos -> drift, hop on early taps -> Nos.
            final boolean drift = CTRTouchOverlay.josjisDriftFirst(this);
            final boolean hop = CTRTouchOverlay.josjisEarlyHop(this);
            CTRTouchOverlay.setJosjisDriftFirst(this, !hop);
            CTRTouchOverlay.setJosjisEarlyHop(this, drift && !hop);
            tap.setText(josjisTapLabel());
        });

        Button pad = addActionRow(rows, t("With gamepad", "Saat gamepad terhubung"), padUiLabel());
        pad.setOnClickListener(view -> {
            CTRTouchOverlay.setMenuButtonWithPad(this,
                    !CTRTouchOverlay.menuButtonWithPad(this));
            pad.setText(padUiLabel());
        });
        padRow = (View) pad.getParent();
        updatePadRows();
    }

    /**
     * The defaults this build ships with. Written once, so an existing install
     * gets them too; anything changed afterwards is left alone.
     */
    private void applyHouseDefaults() {
        android.content.SharedPreferences prefs = getSharedPreferences("ui", MODE_PRIVATE);
        if (prefs.getBoolean("house_defaults_1", false)) {
            return;
        }

        String[] keys = { "internal_scale", "target_fps", "aspect_mode",
                "increase_draw_distance", "smooth_geometry", "touch_controls" };
        int[] values = { 4, 30, 3, 0, 2, 0 };
        for (CTRDSSettings.Option option : CTRDSSettings.OPTIONS) {
            for (int i = 0; i < keys.length; i++) {
                if (option.key.equals(keys[i])) {
                    settings.set(option, values[i]);
                }
            }
        }
        if (!settings.save()) {
            return; // try again next start
        }

        CTRTouchOverlay.setJosjisSteer(this, 0); // sharp
        CTRTouchOverlay.setShockLevel(this, 1); // light
        CTRTouchOverlay.setMenuButtonWithPad(this, false); // hide everything
        prefs.edit().putBoolean("house_defaults_1", true).apply();
    }

    private String josjisTapLabel() {
        if (!CTRTouchOverlay.josjisDriftFirst(this)) {
            return t("Nos only", "Nos saja");
        }
        return CTRTouchOverlay.josjisEarlyHop(this)
                ? t("Drift, jump on multi tap", "Ngepot, lompat jika tap terus")
                : t("Drift, then nos", "Ngepot, lalu nos");
    }

    /** Once: the old 75/40 steering default becomes 95/75; other values stay. */
    private void applySteerDefault() {
        android.content.SharedPreferences prefs = getSharedPreferences("ui", MODE_PRIVATE);
        // Once: existing installs move to Sharp, the new default.
        if (!prefs.getBoolean("steer_sharp_1", false)) {
            CTRTouchOverlay.setJosjisSteer(this, 0);
            prefs.edit().putBoolean("steer_sharp_1", true).apply();
        }
        if (prefs.getBoolean("steer_9050", false)) {
            return;
        }
        CTRDSSettings.Option turn = CTRSteerTuning.option("josjis_turn");
        CTRDSSettings.Option drift = CTRSteerTuning.option("josjis_drift");
        if (settings.get(turn) == 75 && settings.get(drift) == 40) {
            settings.set(turn, 95);
            settings.set(drift, 75);
            if (!settings.save()) {
                return; // try again next start
            }
        }
        prefs.edit().putBoolean("steer_9050", true).apply();
    }

    private void applyAntiSwingDefault() {
        android.content.SharedPreferences prefs = getSharedPreferences("ui", MODE_PRIVATE);
        if (prefs.getBoolean("swing_on_1", false)) {
            return;
        }
        if (!CTRSteerTuning.antiSwing(this)) {
            CTRSteerTuning.toggleAntiSwing(this);
        }
        prefs.edit().putBoolean("swing_on_1", true).apply();
    }

    /** Once: Josjis Movement on, also for installs that had it switched off. */
    private void applyJosjisOnDefault() {
        android.content.SharedPreferences prefs = getSharedPreferences("ui", MODE_PRIVATE);
        if (prefs.getBoolean("josjis_on_1", false)) {
            return;
        }
        CTRTouchOverlay.setAutoDrive(this, true);
        prefs.edit().putBoolean("josjis_on_1", true).apply();
    }

    /** Once: Stretch on for existing installs, whose config still says off. */
    private void applyStretchDefault() {
        android.content.SharedPreferences prefs = getSharedPreferences("ui", MODE_PRIVATE);
        if (prefs.getBoolean("stretch_on_1", false)) {
            return;
        }
        settings.set(CTRSteerTuning.option("stretch_screen"), 1);
        if (!settings.save()) {
            return; // try again next start
        }
        prefs.edit().putBoolean("stretch_on_1", true).apply();
    }

    /** Once: Skip intro on for existing installs, whose config still says off. */
    private void applySkipIntroDefault() {
        android.content.SharedPreferences prefs = getSharedPreferences("ui", MODE_PRIVATE);
        if (prefs.getBoolean("skip_intro_on_1", false)) {
            return;
        }
        settings.set(CTRSteerTuning.option("skip_intro"), 1);
        if (!settings.save()) {
            return; // try again next start
        }
        prefs.edit().putBoolean("skip_intro_on_1", true).apply();
    }

    private String josjisDebugLabel() {
        return CTRTouchOverlay.josjisDebug(this) ? t("On", "Nyala") : t("Off", "Mati");
    }

    private String josjisSteerLabel() {
        switch (CTRTouchOverlay.josjisSteer(this)) {
        case 0:
            return t("Sharp", "Tajam");
        case 2:
            return "Custom";
        default:
            return "Normal";
        }
    }

    private String autoDriveLabel() {
        return CTRTouchOverlay.autoDrive(this) ? t("On", "Nyala") : t("Off", "Mati");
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
        refreshSmoothRows();
        for (TextView value : optionValues) {
            value.setText(word(settings.nameOf((CTRDSSettings.Option) value.getTag())));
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

        updateHomeLogButton();
        if (discLine != null) {
            discLine.setText(valid ? "\u2713 " + discText.getText() : "");
            discInfo.setVisibility(View.GONE);
        }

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

    /** The game keeps its memory cards in memcards/slot0 and slot1. */
    private File getSaveRoot() {
        return new File(getStorageRoot(), "memcards");
    }

    private Map<String, File> findSaves() {
        Map<String, File> saves = new LinkedHashMap<>();
        for (String slot : new String[] { "slot0", "slot1" }) {
            File[] files = new File(getSaveRoot(), slot).listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isFile()) {
                        saves.put(slot + "/" + file.getName(), file);
                    }
                }
            }
        }
        return saves;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private void exportSave() {
        if (findSaves().isEmpty()) {
            toast(t("There is no save game yet.", "Belum ada save game."));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "ctr-save.zip");
        startActivityForResult(intent, REQUEST_EXPORT_SAVE);
    }

    private void writeSaveZip(Uri uri) {
        try (ZipOutputStream zip = new ZipOutputStream(
                getContentResolver().openOutputStream(uri))) {
            for (Map.Entry<String, File> save : findSaves().entrySet()) {
                zip.putNextEntry(new ZipEntry(save.getKey()));
                try (InputStream in = new FileInputStream(save.getValue())) {
                    copy(in, zip);
                }
                zip.closeEntry();
            }
        } catch (IOException | RuntimeException e) {
            toast(t("Export failed.", "Ekspor gagal."));
            return;
        }
        toast(t("Save game exported.", "Save game diekspor."));
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[8192];
        int total = 0;
        int count;
        while ((count = in.read(buffer)) != -1) {
            total += count;
            if (total > MAX_SAVE_BYTES) {
                throw new IOException("too large");
            }
            out.write(buffer, 0, count);
        }
    }

    private void pickSave() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_IMPORT_SAVE);
    }

    /** Reads the whole zip first, so a bad file never leaves a half-written save. */
    private void readSaveZip(Uri uri) {
        final Map<String, byte[]> saves = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(getContentResolver().openInputStream(uri))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                // Only files directly inside a slot, so no path can escape the folder.
                if (!entry.getName().matches("slot[01]/[A-Za-z0-9_-]+") || (saves.size() >= 64)) {
                    continue;
                }
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                copy(zip, bytes);
                saves.put(entry.getName(), bytes.toByteArray());
            }
        } catch (IOException | RuntimeException e) {
            saves.clear();
        }

        if (saves.isEmpty()) {
            toast(t("No save game found in this file.", "Tidak ada save game di file ini."));
            return;
        }

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(t("Import this save? Saves with the same name will be replaced.",
                        "Impor save ini? Save dengan nama sama akan diganti."))
                .setPositiveButton(t("Import", "Impor"), (dialog, which) -> writeSaves(saves))
                .setNegativeButton(t("Cancel", "Batal"), null)
                .show();
    }

    private void writeSaves(Map<String, byte[]> saves) {
        try {
            // Keep the saves being replaced in memcards_backup.
            File backup = new File(getStorageRoot(), "memcards_backup");
            for (Map.Entry<String, File> old : findSaves().entrySet()) {
                File target = new File(backup, old.getKey());
                target.getParentFile().mkdirs();
                try (InputStream in = new FileInputStream(old.getValue());
                        OutputStream out = new FileOutputStream(target)) {
                    copy(in, out);
                }
            }
            for (Map.Entry<String, byte[]> save : saves.entrySet()) {
                File target = new File(getSaveRoot(), save.getKey());
                target.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(target)) {
                    out.write(save.getValue());
                }
            }
        } catch (IOException e) {
            toast(t("Import failed.", "Impor gagal."));
            return;
        }
        toast(t("Save game imported.", "Save game diimpor."));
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

        if ((requestCode == REQUEST_EXPORT_SAVE) || (requestCode == REQUEST_IMPORT_SAVE)) {
            if ((resultCode == RESULT_OK) && (data != null) && (data.getData() != null)) {
                if (requestCode == REQUEST_EXPORT_SAVE) {
                    writeSaveZip(data.getData());
                } else {
                    readSaveZip(data.getData());
                }
            }
            return;
        }

        if (requestCode == REQUEST_EXPORT_LOG) {
            if ((resultCode == RESULT_OK) && (data != null) && (data.getData() != null)) {
                try (ZipOutputStream zip = new ZipOutputStream(
                        getContentResolver().openOutputStream(data.getData()))) {
                    final boolean includeShots = settings.get(
                            CTRSteerTuning.option("debug_screenshot")) != 0;
                    final boolean debugMode =
                            settings.get(CTRSteerTuning.option("debug_mode")) != 0;
                    File[] files = getAssetDirectory().listFiles(
                            (dir, name) -> (debugMode && name.equals("debug_gfx.txt"))
                                    || name.equals("ctrds.cfg")
                                    || (includeShots && name.matches("debug_\\d\\d\\.bmp")));
                    if (files == null) {
                        throw new IOException("no files");
                    }
                    byte[] buffer = new byte[8192];
                    for (File file : files) {
                        zip.putNextEntry(new ZipEntry(file.getName()));
                        try (InputStream in = new FileInputStream(file)) {
                            int count;
                            while ((count = in.read(buffer)) != -1) {
                                zip.write(buffer, 0, count);
                            }
                        }
                        zip.closeEntry();
                    }
                    File josjis = getJosjisLog();
                    if (josjis != null && josjis.isFile() && CTRTouchOverlay.josjisDebug(this)) {
                        zip.putNextEntry(new ZipEntry(josjis.getName()));
                        try (InputStream in = new FileInputStream(josjis)) {
                            int count;
                            while ((count = in.read(buffer)) != -1) {
                                zip.write(buffer, 0, count);
                            }
                        }
                        zip.closeEntry();
                    }
                    addExitReasons(zip);
                    toast(t("Log saved.", "Log disimpan."));
                } catch (IOException | RuntimeException e) {
                    toast(t("Export failed.", "Ekspor gagal."));
                }
            }
            return;
        }

        if ((requestCode != REQUEST_DISC_IMAGE) || (resultCode != RESULT_OK) || (data == null) || (data.getData() == null)) {
            return;
        }

        importDiscImage(data.getData());
    }

    /** Adds crash.txt and Android's own record of why the app's processes ended. */
    private void addExitReasons(ZipOutputStream zip) throws IOException {
        byte[] buffer = new byte[8192];
        int count;
        File root = getExternalFilesDir(null);
        File crash = root == null ? null : new File(root, "crash.txt");
        if (crash != null && crash.isFile()) {
            zip.putNextEntry(new ZipEntry("crash.txt"));
            try (InputStream in = new FileInputStream(crash)) {
                while ((count = in.read(buffer)) != -1) {
                    zip.write(buffer, 0, count);
                }
            }
            zip.closeEntry();
        }
        if (android.os.Build.VERSION.SDK_INT < 30) {
            return;
        }
        android.app.ActivityManager manager =
                (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        StringBuilder text = new StringBuilder();
        int index = 0;
        for (android.app.ApplicationExitInfo info
                : manager.getHistoricalProcessExitReasons(null, 0, 10)) {
            index++;
            text.append(index).append(". time=").append(new java.util.Date(info.getTimestamp()))
                    .append(" process=").append(info.getProcessName())
                    .append(" reason=").append(info.getReason())
                    .append(" status=").append(info.getStatus())
                    .append(" pss=").append(info.getPss())
                    .append(" rss=").append(info.getRss())
                    .append(" description=").append(info.getDescription())
                    .append('\n');
            // The trace (a tombstone for native crashes) is not always there.
            try (InputStream in = info.getTraceInputStream()) {
                if (in != null) {
                    zip.putNextEntry(new ZipEntry("exit_trace_" + index + ".bin"));
                    while ((count = in.read(buffer)) != -1) {
                        zip.write(buffer, 0, count);
                    }
                    zip.closeEntry();
                }
            } catch (IOException e) {
                text.append("   trace unreadable: ").append(e).append('\n');
            }
        }
        zip.putNextEntry(new ZipEntry("exit_reasons.txt"));
        zip.write(text.toString().getBytes("UTF-8"));
        zip.closeEntry();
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
                throw new IOException(t("Could not create the app asset directory",
                        "Folder aset aplikasi tidak bisa dibuat"));
            }

            if (temporary.exists() && !temporary.delete()) {
                throw new IOException(t("Could not replace an incomplete import",
                        "Impor yang belum selesai tidak bisa diganti"));
            }

            ContentResolver resolver = getContentResolver();
            try (InputStream input = resolver.openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(temporary)) {
                if (input == null) {
                    throw new IOException(t("The selected file could not be opened",
                        "File yang dipilih tidak bisa dibuka"));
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
                throw new IOException(t("The selected file is not a raw NTSC-U BIN or a CHD image",
                        "File yang dipilih bukan BIN NTSC-U atau CHD"));
            }

            File destination = chd ? getImportedChdImage() : getImportedBinImage();
            File other = chd ? getImportedBinImage() : getImportedChdImage();

            // Only one disc image may be left behind, or which one loads becomes
            // a matter of which name the native side happens to look for first.
            if (other.exists() && !other.delete()) {
                throw new IOException(t("Could not remove the previous disc image",
                        "Disc image lama tidak bisa dihapus"));
            }

            if (destination.exists() && !destination.delete()) {
                throw new IOException(t("Could not replace the previous disc image",
                        "Disc image lama tidak bisa diganti"));
            }

            if (!temporary.renameTo(destination)) {
                throw new IOException(t("Could not finish the disc image import",
                        "Impor disc image tidak bisa diselesaikan"));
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
