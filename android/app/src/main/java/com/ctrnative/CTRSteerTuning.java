package com.ctrnative;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Properties;

/**
 * Soft steering values and their three profiles. The launcher and the game run
 * in separate processes, so the profiles live in a file read on every use.
 */
final class CTRSteerTuning {
    private CTRSteerTuning() {
    }

    private static File root(Context context) {
        File root = context.getExternalFilesDir(null);
        return (root != null) ? root : context.getFilesDir();
    }

    static CTRDSSettings settings(Context context) {
        return new CTRDSSettings(new File(new File(root(context), "assets"), "ctrds.cfg"));
    }

    static CTRDSSettings.Option option(String key) {
        for (CTRDSSettings.Option option : CTRDSSettings.OPTIONS) {
            if (option.key.equals(key)) {
                return option;
            }
        }
        throw new IllegalArgumentException(key);
    }

    private static Properties load(Context context) {
        Properties p = new Properties();
        File file = new File(root(context), "steer_profiles.properties");
        if (file.isFile()) {
            try (FileInputStream in = new FileInputStream(file)) {
                p.load(in);
            } catch (IOException e) {
                android.util.Log.w("JOSJIS", "profiles: " + e);
            }
            return p;
        }
        // Profiles saved by the earlier version were kept in preferences.
        SharedPreferences old =
                context.getSharedPreferences("CTRSteerProfiles", Context.MODE_PRIVATE);
        for (java.util.Map.Entry<String, ?> e : old.getAll().entrySet()) {
            p.setProperty(e.getKey(), String.valueOf(e.getValue()));
        }
        return p;
    }

    private static boolean store(Context context, Properties p) {
        try (FileOutputStream out = new FileOutputStream(
                new File(root(context), "steer_profiles.properties"))) {
            p.store(out, null);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static int number(Properties p, String key, int fallback) {
        try {
            return Integer.parseInt(p.getProperty(key, "").trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static int active(Context context) {
        return number(load(context), "active", 1);
    }

    static void setActive(Context context, int slot) {
        Properties p = load(context);
        p.setProperty("active", Integer.toString(slot));
        store(context, p);
    }

    /** The slot's turning value, or 0 when the slot is empty. */
    static int turn(Context context, int slot) {
        return number(load(context), "turn" + slot, 0);
    }

    static int drift(Context context, int slot) {
        return number(load(context), "drift" + slot, 40);
    }

    /** "1: 75/40" (turning/drifting), or "1: empty". */
    static String describe(Context context, int slot) {
        int turn = turn(context, slot);
        if (turn == 0) {
            return slot + ": " + CTRUi.t(context, "empty", "kosong");
        }
        return slot + ": " + turn + "/" + drift(context, slot);
    }

    /** Anti swing: seconds a drift may last before it is let go; 0 is off. */
    static int driftLimit(Context context) {
        return number(load(context), "drift_limit", 0);
    }

    /** Off, then 2 to 5 seconds, then off again. */
    static void nextDriftLimit(Context context) {
        Properties p = load(context);
        int now = number(p, "drift_limit", 0);
        int next = now == 0 ? 2 : now >= 5 ? 0 : now + 1;
        p.setProperty("drift_limit", Integer.toString(next));
        store(context, p);
    }

    static String driftLimitText(Context context) {
        int seconds = driftLimit(context);
        return seconds == 0 ? CTRUi.t(context, "Off", "Mati")
                : seconds + CTRUi.t(context, " s", " detik");
    }

    /** Saves a slot and writes all three to the Josjis log. */
    static boolean save(Context context, int slot, int turn, int drift) {
        Properties p = load(context);
        p.setProperty("active", Integer.toString(slot));
        p.setProperty("turn" + slot, Integer.toString(turn));
        p.setProperty("drift" + slot, Integer.toString(drift));
        if (!store(context, p)) {
            return false;
        }

        StringBuilder line = new StringBuilder("=== profil belok (biasa/ngepot) ")
                .append(new java.util.Date()).append(" dipakai=").append(slot);
        for (int i = 1; i <= 3; i++) {
            line.append(" | ").append(describe(context, i));
        }
        try (FileWriter out = new FileWriter(
                new File(context.getExternalFilesDir(null), CTRTouchOverlay.JOSJIS_LOG), true)) {
            out.write(line.append('\n').toString());
        } catch (IOException e) {
            android.util.Log.w("JOSJIS", "log: " + e);
        }
        return true;
    }
}
