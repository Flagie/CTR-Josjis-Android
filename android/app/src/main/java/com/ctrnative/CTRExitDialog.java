package com.ctrnative;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** "Quit?" popup in the same look as the launcher. */
final class CTRExitDialog {
    private CTRExitDialog() {
    }

    static Dialog create(Activity a, Runnable onExit, Runnable onControlsChanged) {
        final float d = a.getResources().getDisplayMetrics().density;
        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(30, 30, 34));
        root.addView(new Checker(a), new LinearLayout.LayoutParams(-1, Math.round(14 * d)));

        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * d);
        body.setPadding(pad, Math.round(18 * d), pad, Math.round(20 * d));
        root.addView(body, new LinearLayout.LayoutParams(-1, -2));

        TextView title = new TextView(a);
        title.setText(CTRUi.t(a, "Exit the game?", "Keluar dari game?"));
        title.setTextColor(CTRUi.ACCENT);
        title.setTextSize(22);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD_ITALIC);
        title.setGravity(Gravity.CENTER);
        body.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView note = new TextView(a);
        note.setText(CTRUi.t(a, "You will return to the launcher.",
                "Kamu akan kembali ke menu launcher."));
        note.setTextColor(Color.rgb(150, 155, 165));
        note.setTextSize(14);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, Math.round(6 * d), 0, Math.round(18 * d));
        body.addView(note, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(a);
        body.addView(row, new LinearLayout.LayoutParams(-1, -2));

        Button stay = new Button(a);
        stay.setText(CTRUi.t(a, "Keep playing", "Lanjut main"));
        CTRUi.slant(stay, true);
        stay.setOnClickListener(v -> dialog.dismiss());

        Button exit = new Button(a);
        exit.setText(CTRUi.t(a, "Exit", "Keluar"));
        CTRUi.slant(exit, false);
        exit.setOnClickListener(v -> {
            dialog.dismiss();
            onExit.run();
        });

        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, Math.round(48 * d), 1);
        left.rightMargin = Math.round(8 * d);
        row.addView(stay, left);
        row.addView(exit, new LinearLayout.LayoutParams(0, Math.round(48 * d), 1));

        // One Controls button, the same size as Keep playing. Pressing it swaps
        // in the two choices on the same line, so the popup never grows.
        final Button controls = new Button(a);
        controls.setText(CTRUi.t(a, "Controls", "Kontrol"));
        CTRUi.slant(controls, true);
        final LinearLayout single = new LinearLayout(a);
        single.addView(new View(a), new LinearLayout.LayoutParams(0, 0, 0.5f));
        single.addView(controls, new LinearLayout.LayoutParams(0, Math.round(48 * d), 1));
        single.addView(new View(a), new LinearLayout.LayoutParams(0, 0, 0.5f));
        LinearLayout.LayoutParams singleRow = new LinearLayout.LayoutParams(-1, -2);
        singleRow.topMargin = Math.round(8 * d);
        body.addView(single, singleRow);

        final LinearLayout choice = new LinearLayout(a);
        choice.setVisibility(View.GONE);
        LinearLayout.LayoutParams choiceRow = new LinearLayout.LayoutParams(-1, -2);
        choiceRow.topMargin = Math.round(8 * d);
        body.addView(choice, choiceRow);

        // Anti swing sits with the controls.
        final Button swing = new Button(a);
        swing.setText("Anti swing: " + CTRSteerTuning.antiSwingText(a));
        CTRUi.slant(swing, false);
        swing.setVisibility(View.GONE);
        swing.setOnClickListener(v -> {
            CTRSteerTuning.toggleAntiSwing(a);
            swing.setText("Anti swing: " + CTRSteerTuning.antiSwingText(a));
            CTRNativeActivity.nativeJosjisAntiSwing(CTRSteerTuning.antiSwing(a) ? 1 : 0);
        });
        LinearLayout.LayoutParams swingRow = new LinearLayout.LayoutParams(-1, Math.round(40 * d));
        swingRow.topMargin = Math.round(8 * d);
        body.addView(swing, swingRow);

        final Button touch = new Button(a);
        touch.setText("Touchscreen pad");
        final Button josjis = new Button(a);
        josjis.setText("Josjis mode");
        final Runnable highlight = () -> {
            boolean auto = CTRTouchOverlay.autoDrive(a);
            CTRUi.slant(touch, !auto);
            CTRUi.slant(josjis, auto);
            touch.setTextSize(12);
            josjis.setTextSize(12);
        };
        highlight.run();
        controls.setOnClickListener(v -> {
            single.setVisibility(View.GONE);
            choice.setVisibility(View.VISIBLE);
            swing.setVisibility(View.VISIBLE);
        });
        View.OnClickListener pick = v -> {
            CTRTouchOverlay.setAutoDrive(a, v == josjis);
            highlight.run();
            choice.setVisibility(View.GONE);
            swing.setVisibility(View.GONE);
            single.setVisibility(View.VISIBLE);
            onControlsChanged.run();
        };
        touch.setOnClickListener(pick);
        josjis.setOnClickListener(pick);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, Math.round(48 * d), 1);
        first.rightMargin = Math.round(8 * d);
        choice.addView(touch, first);
        choice.addView(josjis, new LinearLayout.LayoutParams(0, Math.round(48 * d), 1));

        // With Josjis debug on in the launcher, steering tuning sits beside the choices.
        final CTRDSSettings settings = CTRSteerTuning.settings(a);
        final boolean tuning = CTRTouchOverlay.josjisDebug(a);
        if (tuning) {
            root.removeView(body);
            LinearLayout columns = new LinearLayout(a);
            columns.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
            columns.addView(tuningPanel(a, settings),
                    new LinearLayout.LayoutParams(Math.round(280 * d), -2));
            root.addView(columns, new LinearLayout.LayoutParams(-1, -2));
        }

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setDimAmount(0.7f);
        w.setLayout(Math.round((tuning ? 620 : 380) * d), -2);
        return dialog;
    }

    private static View tuningPanel(Activity a, CTRDSSettings settings) {
        final float d = a.getResources().getDisplayMetrics().density;
        final CTRDSSettings.Option turn = CTRSteerTuning.option("josjis_turn");
        final CTRDSSettings.Option drift = CTRSteerTuning.option("josjis_drift");

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(12 * d);
        panel.setPadding(0, pad, pad, pad);

        final Button[] slots = new Button[3];
        final TextView saved = label(a, "");
        final TextView turnValue = label(a, "");
        final TextView driftValue = label(a, "");
        final Runnable refresh = () -> {
            int active = CTRSteerTuning.active(a);
            StringBuilder all = new StringBuilder();
            for (int i = 0; i < 3; i++) {
                CTRUi.slant(slots[i], active == i + 1);
                slots[i].setTextSize(13);
                all.append(i == 0 ? "" : "   ").append(CTRSteerTuning.describe(a, i + 1));
            }
            saved.setText(all);
            turnValue.setText(CTRUi.t(a, "Turn ", "Biasa ") + settings.nameOf(turn));
            driftValue.setText(CTRUi.t(a, "Drift ", "Ngepot ") + settings.nameOf(drift));
        };
        // Both the running game and the config file get the new values.
        final Runnable apply = () -> {
            settings.save();
            try {
                CTRNativeActivity.nativeJosjisSteerValues(settings.get(turn), settings.get(drift));
            } catch (UnsatisfiedLinkError e) {
                android.util.Log.w("JOSJIS", "steer values: " + e);
            }
            refresh.run();
        };

        LinearLayout profiles = new LinearLayout(a);
        for (int i = 0; i < 3; i++) {
            final int slot = i + 1;
            slots[i] = new Button(a);
            slots[i].setText("Profil " + slot);
            slots[i].setOnClickListener(v -> {
                CTRSteerTuning.setActive(a, slot);
                if (CTRSteerTuning.turn(a, slot) != 0) {
                    settings.set(turn, CTRSteerTuning.turn(a, slot));
                    settings.set(drift, CTRSteerTuning.drift(a, slot));
                }
                apply.run();
            });
            profiles.addView(slots[i], new LinearLayout.LayoutParams(0, Math.round(40 * d), 1));
        }
        panel.addView(profiles);
        panel.addView(saved);

        for (int row = 0; row < 2; row++) {
            final CTRDSSettings.Option option = row == 0 ? turn : drift;
            LinearLayout line = new LinearLayout(a);
            line.setGravity(Gravity.CENTER_VERTICAL);
            for (int side = -1; side <= 1; side += 2) {
                final int step = side * 5;
                Button b = new Button(a);
                b.setText(side < 0 ? "\u2212" : "+");
                CTRUi.slant(b, false);
                b.setOnClickListener(v -> {
                    // Stops at the ends instead of wrapping around.
                    int value = Math.max(25, Math.min(100, settings.get(option) + step));
                    settings.set(option, value);
                    apply.run();
                });
                line.addView(b, new LinearLayout.LayoutParams(Math.round(56 * d), Math.round(40 * d)));
                if (side < 0) {
                    line.addView(row == 0 ? turnValue : driftValue,
                            new LinearLayout.LayoutParams(0, -2, 1));
                }
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Math.round(8 * d);
            panel.addView(line, lp);
        }

        Button save = new Button(a);
        save.setText(CTRUi.t(a, "Save to profile", "Simpan ke profil"));
        CTRUi.slant(save, true);
        save.setOnClickListener(v -> {
            boolean ok = CTRSteerTuning.save(a, CTRSteerTuning.active(a),
                    settings.get(turn), settings.get(drift));
            refresh.run();
            android.widget.Toast.makeText(a, ok
                    ? CTRUi.t(a, "Profile saved.", "Profil tersimpan.")
                    : CTRUi.t(a, "Saving failed.", "Gagal menyimpan."),
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.round(40 * d));
        lp.topMargin = Math.round(8 * d);
        panel.addView(save, lp);

        refresh.run();
        return panel;
    }

    private static TextView label(Activity a, String text) {
        TextView view = new TextView(a);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(13);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    /** The checkered flag strip along the top edge. */
    private static final class Checker extends View {
        private final Paint paint = new Paint();

        Checker(Activity a) {
            super(a);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int size = Math.max(1, getHeight() / 2);
            for (int row = 0; row < 2; row++) {
                for (int col = 0; col * size < getWidth(); col++) {
                    paint.setColor((row + col) % 2 == 0 ? Color.WHITE : Color.BLACK);
                    canvas.drawRect(col * size, row * size,
                            (col + 1) * size, (row + 1) * size, paint);
                }
            }
        }
    }
}
