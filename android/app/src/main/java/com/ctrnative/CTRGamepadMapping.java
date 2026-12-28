package com.ctrnative;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.KeyEvent;
import android.widget.Toast;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/** Asks for each gamepad button and saves the mapping for the game. */
final class CTRGamepadMapping {
    private static final int[] TARGETS = {
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B,
        KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
        KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT,
    };
    private static final String[] NAMES = {
        "A", "B", "X", "Y", "L1", "R1", "L2", "R2", "START", "SELECT"
    };

    /** Writes the mapping where the game reads it: "from to" key codes. */
    private static void write(Activity activity, File file,
                              java.util.Map<Integer, Integer> map) {
        try (FileWriter out = new FileWriter(file)) {
            for (java.util.Map.Entry<Integer, Integer> m : map.entrySet()) {
                out.write(m.getKey() + " " + m.getValue() + "\n");
            }
            Toast.makeText(activity, CTRUi.t(activity, "Mapping saved", "Mapping disimpan"),
                    Toast.LENGTH_SHORT).show();
        } catch (IOException e) {
            Toast.makeText(activity, CTRUi.t(activity, "Saving failed", "Gagal menyimpan"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    static void show(Activity activity, File file) {
        ask(activity, file, 0, new java.util.HashMap<Integer, Integer>());
    }

    private static void ask(Activity activity, File file, int step,
                            java.util.HashMap<Integer, Integer> map) {
        if (step >= TARGETS.length) {
            write(activity, file, map);
            return;
        }

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(CTRUi.t(activity, "Press the button for: ", "Tekan tombol untuk: ") + NAMES[step])
                .setMessage(CTRUi.t(activity, "Press a button on the gamepad.", "Tekan tombol di gamepad."))
                .setPositiveButton(CTRUi.t(activity, "Skip", "Lewati"), (d, w) -> ask(activity, file, step + 1, map))
                .setNegativeButton(CTRUi.t(activity, "Cancel", "Batal"), null)
                .setNeutralButton("Reset", (d, w) -> file.delete())
                .create();
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (!KeyEvent.isGamepadButton(keyCode)) {
                return false;
            }
            if (event.getAction() == KeyEvent.ACTION_UP && !map.containsKey(keyCode)) {
                map.put(keyCode, TARGETS[step]);
                d.dismiss();
                ask(activity, file, step + 1, map);
            }
            return true;
        });
        dialog.show();
    }
}
