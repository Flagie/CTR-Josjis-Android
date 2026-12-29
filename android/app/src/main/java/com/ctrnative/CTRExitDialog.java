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

        // One Controls button, the same size as Keep playing. Pressing it swaps
        // in the two choices on the same line, so the popup never grows.
        final Button controls = new Button(a);
        controls.setText(CTRUi.t(a, "Controls", "Kontrol"));
        CTRUi.slant(controls, false);
        final LinearLayout single = new LinearLayout(a);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, Math.round(48 * d), 1);
        half.rightMargin = Math.round(8 * d);
        single.addView(controls, half);
        single.addView(new View(a), new LinearLayout.LayoutParams(0, 0, 1));
        LinearLayout.LayoutParams singleRow = new LinearLayout.LayoutParams(-1, -2);
        singleRow.bottomMargin = Math.round(8 * d);
        body.addView(single, singleRow);

        final LinearLayout choice = new LinearLayout(a);
        choice.setVisibility(View.GONE);
        LinearLayout.LayoutParams choiceRow = new LinearLayout.LayoutParams(-1, -2);
        choiceRow.bottomMargin = Math.round(8 * d);
        body.addView(choice, choiceRow);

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
        });
        View.OnClickListener pick = v -> {
            CTRTouchOverlay.setAutoDrive(a, v == josjis);
            highlight.run();
            choice.setVisibility(View.GONE);
            single.setVisibility(View.VISIBLE);
            onControlsChanged.run();
        };
        touch.setOnClickListener(pick);
        josjis.setOnClickListener(pick);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, Math.round(48 * d), 1);
        first.rightMargin = Math.round(8 * d);
        choice.addView(touch, first);
        choice.addView(josjis, new LinearLayout.LayoutParams(0, Math.round(48 * d), 1));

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

        dialog.setContentView(root);
        Window w = dialog.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setDimAmount(0.7f);
        w.setLayout(Math.round(380 * d), -2);
        return dialog;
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
