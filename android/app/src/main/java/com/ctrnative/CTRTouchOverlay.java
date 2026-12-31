package com.ctrnative;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/**
 * On-screen controls, shown only when no physical gamepad is connected.
 *
 * Drawn here rather than in the renderer: this way it sits at panel resolution
 * instead of the emulated 512x216, hit-testing is in the same coordinates as the
 * drawing, and none of it touches the PSX graphics pipeline.
 *
 * The button mask handed to native is active-low in PSX bit order, matching what
 * the pad itself produces, so the native side needs no translation.
 */
public class CTRTouchOverlay extends View {

    // PSX button bits. Same order as RAW_BTN_* in namespace_Gamepad.h.
    private static final int BTN_SELECT   = 0x0001;
    private static final int BTN_START    = 0x0008;
    private static final int BTN_UP       = 0x0010;
    private static final int BTN_RIGHT    = 0x0020;
    private static final int BTN_DOWN     = 0x0040;
    private static final int BTN_LEFT     = 0x0080;
    private static final int BTN_L2       = 0x0100;
    private static final int BTN_R2       = 0x0200;
    private static final int BTN_L1       = 0x0400;
    private static final int BTN_R1       = 0x0800;
    private static final int BTN_TRIANGLE = 0x1000;
    private static final int BTN_CIRCLE   = 0x2000;
    private static final int BTN_CROSS    = 0x4000;
    private static final int BTN_SQUARE   = 0x8000;

    private static final int ALL_RELEASED = 0xFFFF;

    /** Not a pad button: opens the port's settings list. Gamepad use only. */
    private static final int BTN_MENU = 0;

    static final String[] HAPTIC_NAMES = { "Mati", "Ringan", "Sedang", "Kuat" };
    private static final int[] HAPTIC_MS = { 0, 15, 28, 45 };
    private static final int[] HAPTIC_AMPLITUDE = { 0, 70, 150, 255 };

    static int hapticLevel(Context context) {
        return context.getSharedPreferences("haptic", Context.MODE_PRIVATE)
                .getInt("level", 2);
    }

    static void setHapticLevel(Context context, int level) {
        context.getSharedPreferences("haptic", Context.MODE_PRIVATE)
                .edit().putInt("level", level).apply();
    }

    /** One short buzz at the chosen strength. */
    @SuppressWarnings("deprecation")
    static void buzz(Context context) {
        final int level = hapticLevel(context);
        final android.os.Vibrator v =
                (android.os.Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        if (level <= 0 || level >= HAPTIC_MS.length || v == null || !v.hasVibrator()) {
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            v.vibrate(android.os.VibrationEffect.createOneShot(HAPTIC_MS[level],
                    v.hasAmplitudeControl() ? HAPTIC_AMPLITUDE[level]
                            : android.os.VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            v.vibrate(HAPTIC_MS[level]);
        }
    }
    private static final int[] SHOCK_AMPLITUDE = { 0, 80, 160, 255 };

    /** Strength of the hit/crash vibration, same names as HAPTIC_NAMES. */
    static int shockLevel(Context context) {
        return context.getSharedPreferences("haptic", Context.MODE_PRIVATE)
                .getInt("shock", 1);
    }

    static void setShockLevel(Context context, int level) {
        context.getSharedPreferences("haptic", Context.MODE_PRIVATE)
                .edit().putInt("shock", level).apply();
    }

    /** Vibrates for ms at the chosen shock strength; scale is the game's 0..1.
     *  Level 0 = Off, Level 1..3 = Jump, NOS, crash, and hit. */
    @SuppressWarnings("deprecation")
    static void shock(Context context, float scale, int ms) {
        final int level = shockLevel(context);
        if (level <= 0) {
            return;
        }
        vibrateShock(context, level, scale, ms);
    }

    /** Action vibration (Jump & NOS) controlled by Getar Hit; active at level >= 1. */
    static void shockAction(Context context, int ms) {
        final int level = shockLevel(context);
        if (level <= 0) {
            return;
        }
        vibrateShock(context, level, 1f, ms);
    }

    @SuppressWarnings("deprecation")
    private static void vibrateShock(Context context, int level, float scale, int ms) {
        final android.os.Vibrator v =
                (android.os.Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        if (level >= SHOCK_AMPLITUDE.length || v == null || !v.hasVibrator()) {
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 26 && v.hasAmplitudeControl()) {
            v.vibrate(android.os.VibrationEffect.createOneShot(ms,
                    Math.max(1, Math.round(SHOCK_AMPLITUDE[level] * scale))));
        } else {
            // No amplitude control: strength can only be expressed as length.
            v.vibrate(Math.max(10, ms * level / 3));
        }
    }

    private boolean menuOnly = false;

    // Experimental: the kart accelerates by itself and two buttons steer.
    static boolean autoDrive(Context context) {
        return context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .getBoolean("auto_drive", true);
    }

    static void setAutoDrive(Context context, boolean on) {
        context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .edit().putBoolean("auto_drive", on).apply();
    }

    // Auto drive: hold one half to steer, tap the other to drift and boost.
    // Skills (fire) sit at the top, the brake is a bar along the bottom.
    private final android.graphics.RectF skillLeft = new android.graphics.RectF();
    private final android.graphics.RectF skillRight = new android.graphics.RectF();
    private final android.graphics.RectF brakeBar = new android.graphics.RectF();
    private final android.graphics.RectF pauseBox = new android.graphics.RectF();
    private int steerId = -1;
    private int steerDir;          // -1 left, +1 right
    private int tapId = -1;        // finger on the other half
    // Where each finger is, which after a slide can differ from steerDir.
    private int steerHalf;         // -1 left half, +1 right half
    private int tapHalf;
    // The held finger works like a slider: full lock one way, easing through
    // straight to full lock the other way as it slides.
    private float slidePos;
    private float slideLast = Float.NaN;
    private int slidePct = 100;    // how hard to turn, 0 to 100
    private int sentSlidePct = 100;
    // Shares of the screen width: from straight to full lock, and the slack
    // at each end so a resting thumb does not ease off.
    private static final float SLIDE_HALF = 0.12f;
    private static final float SLIDE_SLACK = 0.015f;

    private void resetSlide(float x) {
        slidePos = steerDir * getWidth() * (SLIDE_HALF + SLIDE_SLACK);
        slideLast = x;
        slidePct = 100;
    }
    // Both halves touched almost at once is a hop, not steering or a tap.
    private static final long JUMP_GAP_MS = 100;
    private static final long JUMP_HOLD_MS = 120;
    private long steerDownAt = 0;
    private long jumpUntil = 0;
    private int nitro;             // taps in this steering hold: 1 small, 2 medium, 3 big
    // Every nos needs the pressure meter to fill first. A tap before it is
    // full empties it again, so spamming never gets anything.
    private static final long NOS_CHARGE_MS = 700;
    private long chargeFrom = 0;

    private float nosCharge() {
        final long held = android.os.SystemClock.uptimeMillis() - chargeFrom;
        return Math.min(1f, held / (float) NOS_CHARGE_MS);
    }
    // Fingers that lost the steering but are still on the glass: they do nothing
    // until lifted, so ACTION_MOVE cannot claim them again as a nitro tap.
    private final java.util.HashSet<Integer> spentIds = new java.util.HashSet<>();
    private int skillLeftId = -1;
    private int skillRightId = -1;
    private int brakeId = -1;
    private int pauseId = -1;

    private boolean driftFirst;    // option: the first tap drifts, later taps are nos
    private boolean drifting;      // R1 held until the steering finger lets go

    static boolean josjisDriftFirst(Context context) {
        return context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .getBoolean("josjis_drift_first", true);
    }

    static void setJosjisDriftFirst(Context context, boolean on) {
        context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .edit().putBoolean("josjis_drift_first", on).apply();
    }

    // Experimental: an early nos tap hops instead of emptying the meter.
    private long hopGapUntil = 0;  // R1 let go briefly so a held drift can hop again

    static boolean josjisEarlyHop(Context context) {
        // The hop only exists as part of the drift mode.
        return josjisDriftFirst(context)
                && context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                        .getBoolean("josjis_early_hop", true);
    }

    static void setJosjisEarlyHop(Context context, boolean on) {
        context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .edit().putBoolean("josjis_early_hop", on).apply();
    }

    private void layoutDriving(int w, int h) {
        skillLeft.set(w * 0.06f, h * 0.05f, w * 0.18f, h * 0.19f);
        skillRight.set(w * 0.86f, h * 0.19f, w * 0.97f, h * 0.35f);
        brakeBar.set(w * 0.28f, h * 0.88f, w * 0.78f, h * 0.99f);
        pauseBox.set(w * 0.26f, h * 0.02f, w * 0.44f, h * 0.12f);
    }

    private void claimDriving(int id, float x, float y) {
        if (hasItem() && skillRightId < 0 && skillRight.contains(x, y)) {
            skillRightId = id;
        } else if (brakeId < 0 && brakeBar.contains(x, y)) {
            brakeId = id;
        } else if (pauseId < 0 && pauseBox.contains(x, y)) {
            pauseId = id;
        } else {
            final int side = x < getWidth() * 0.5f ? -1 : 1;
            if (steerId < 0) {
                steerId = id;
                steerDir = side;
                steerHalf = side;
                resetSlide(x);
                steerDownAt = android.os.SystemClock.uptimeMillis();
                chargeFrom = steerDownAt;
                postDelayed(this::push, JUMP_GAP_MS);
                debugEvent("tahan " + (side < 0 ? "kiri" : "kanan"));
                return;
            }
            if (tapId < 0 && side != steerHalf) {
                final long now = android.os.SystemClock.uptimeMillis();
                if (nitro == 0 && now - steerDownAt < JUMP_GAP_MS) {
                    jump(id, now);
                    return;
                }
                // The nos fires when this finger lifts. If the steering finger
                // lifts first, this was a change of direction instead.
                tapId = id;
                tapHalf = side;
                tapDownAt = now;
                if (nitro >= 4) {
                    // From the fifth press on (four nos used): a short tap only keeps the turn,
                    // holding it takes over the steering.
                    postDelayed(() -> takeOver(id), TAKE_OVER_MS + 10);
                }
            } else {
                debugEvent("sentuhan diabaikan");
                return;
            }
        }
        buzz(getContext());
    }

    /** Sliding the held steering finger back the other way turns the other way. */
    private void slideSteer(MotionEvent event) {
        final int index = steerId < 0 ? -1 : event.findPointerIndex(steerId);
        if (index < 0 || !driving()) {
            return;
        }
        final float x = event.getX(index);
        steerHalf = x < getWidth() * 0.5f ? -1 : 1;
        if (Float.isNaN(slideLast)) {
            slideLast = x;
            return;
        }
        final float half = getWidth() * SLIDE_HALF;
        final float end = half + getWidth() * SLIDE_SLACK;
        slidePos = Math.max(-end, Math.min(end, slidePos + x - slideLast));
        slideLast = x;

        final float amount = Math.max(-1f, Math.min(1f, slidePos / half));
        // A little past straight before the side changes, so it cannot flicker.
        if (!drifting && amount * steerDir < -0.15f) {
            steerDir = -steerDir;
            chargeFrom = android.os.SystemClock.uptimeMillis();
            nitro = 0;
            debugEvent("geser belok " + (steerDir < 0 ? "kiri" : "kanan"));
            buzz(getContext());
        }
        // While drifting the drift is kept, and sliding past straight counter-steers
        // by degrees (a negative value turns the steering the other way).
        final float turn = amount * steerDir;
        slidePct = Math.round((drifting ? turn : Math.max(0f, turn)) * 100f);
        if (debugOn) {
            logSlide(x);
            invalidate();    // the bar under the finger follows the slide
        }
    }

    private int loggedSlide = 999;

    /** One line per 10% of change, signed: minus is left, plus is right. */
    private void logSlide(float x) {
        final int signed = steerDir * slidePct;
        if (Math.abs(signed - loggedSlide) < 10 && !(signed == 0 && loggedSlide != 0)) {
            return;
        }
        loggedSlide = signed;
        fileLog(String.format(java.util.Locale.US, "  geser %d%% x=%.3f posisi=%.0fpx", signed,
                x / getWidth(), slidePos));
    }

    /** Where the slide is: full left, straight in the middle, full right. */
    private void drawSlideBar(Canvas canvas, Mark mark, float radius, Paint paint) {
        final float half = radius * 2.5f;
        final float y = mark.y + radius * 1.6f;
        final float end = getWidth() * (SLIDE_HALF + SLIDE_SLACK);
        paint.setStrokeWidth(radius * 0.16f);
        paint.setColor(0xCCFFFFFF);
        canvas.drawLine(mark.x - half, y, mark.x + half, y, paint);
        canvas.drawLine(mark.x, y - radius * 0.35f, mark.x, y + radius * 0.35f, paint);
        paint.setColor(0xFF2BFF7A);
        canvas.drawCircle(mark.x + half * Math.max(-1f, Math.min(1f, slidePos / end)), y,
                radius * 0.3f, paint);
    }

    private static final long TAKE_OVER_MS = 250;
    private long tapDownAt = 0;

    /** The tap finger was held after the fourth nos: steer to its side. */
    private void takeOver(int id) {
        if (tapId != id || steerId < 0 || nitro < 4
                || android.os.SystemClock.uptimeMillis() - tapDownAt < TAKE_OVER_MS) {
            return;
        }
        spentIds.add(steerId);
        steerId = id;
        chargeFrom = android.os.SystemClock.uptimeMillis();
        steerDir = tapHalf;
        steerHalf = tapHalf;
        resetSlide(Float.NaN);
        tapId = -1;
        nitro = 0;
        drifting = false;
        debugEvent("pindah belok " + (steerDir < 0 ? "kiri" : "kanan"));
        buzz(getContext());
        push();
        invalidate();
    }

    /** Hop: pulse R1 and consume both fingers so the kart jumps straight. */
    private void jump(int id, long now) {
        if (steerId >= 0) {
            spentIds.add(steerId);
            steerId = -1;
        }
        spentIds.add(id);
        nitro = 0;
        drifting = false;
        jumpUntil = now + JUMP_HOLD_MS;
        // Send the release of R1 even if no finger moves afterwards.
        postDelayed(this::push, JUMP_HOLD_MS + 10);
        debugEvent("lompat");
        shockAction(getContext(), 18);
    }

    private void fireNos() {
        if (driftFirst && !drifting) {
            drifting = true;
            debugEvent("ngepot");
            return;
        }
        if (nitro >= 4) {
            // Four nos per steering hold; more taps only keep the turn.
            debugEvent("nos habis");
            return;
        }
        try {
            if (CTRNativeActivity.nativeJosjisOnGround() == 0) {
                // No nos in mid-air, and the tier is not used up.
                debugEvent("nos ditolak: di udara");
                return;
            }
        } catch (UnsatisfiedLinkError e) {
            return;
        }
        final long now = android.os.SystemClock.uptimeMillis();
        if (nosCharge() < 1f) {
            if (josjisEarlyHop(getContext())) {
                // Hop and keep filling the meter.
                if (drifting) {
                    hopGapUntil = now + 90;
                } else {
                    jumpUntil = now + 90;
                }
                postDelayed(this::push, 100);
                debugEvent("lompat tunggu nos");
                return;
            }
            // Too soon: no nos, the tier is kept, the meter starts over.
            chargeFrom = now;
            invalidate();
            debugEvent("nos terlalu cepat");
            return;
        }
        chargeFrom = now;
        invalidate();
        nitro++;
        try {
            CTRNativeActivity.nativeJosjisBoost(Math.min(nitro, 3)); // 4th = big again
        } catch (UnsatisfiedLinkError e) {
            // Native not loaded yet.
        }
        shockAction(getContext(), 18);
        debugEvent("nos " + nitro);
    }

    private void releaseDriving(int id) {
        // A tap lifted while the steering finger stays down. A cancelled
        // gesture (id < 0) never fires.
        if (id >= 0 && id == tapId && steerId >= 0) {
            fireNos();
        }
        if (steerId >= 0 && (id < 0 || id == steerId)) {
            debugEvent(id < 0 ? "semua sentuhan dibatalkan" : "lepas belok");
        }
        if (id >= 0 && id == steerId && tapId >= 0) {
            // The other finger is still down: it takes over the steering.
            steerId = tapId;
            chargeFrom = android.os.SystemClock.uptimeMillis();
            steerDir = tapHalf;
            steerHalf = tapHalf;
            resetSlide(Float.NaN);
            tapId = -1;
            nitro = 0;
            drifting = false;
            debugEvent("pindah belok " + (steerDir < 0 ? "kiri" : "kanan"));
        } else if (id < 0 || id == steerId) {
            steerId = -1;
            nitro = 0;
            drifting = false;
        }
        if (id < 0 || id == tapId) {
            tapId = -1;
        }
        if (id < 0) {
            spentIds.clear();
        } else {
            spentIds.remove(id);
        }
        if (id < 0 || id == skillLeftId) skillLeftId = -1;
        if (id < 0 || id == skillRightId) skillRightId = -1;
        if (id < 0 || id == brakeId) brakeId = -1;
        if (id < 0 || id == pauseId) pauseId = -1;
    }

    private boolean isDrivingPointer(int id) {
        return id == steerId || id == tapId || id == skillLeftId || id == skillRightId
                || id == brakeId || id == pauseId || spentIds.contains(id);
    }

    private static final int NO_ITEM = 0xf;
    private int heldItem = NO_ITEM;

    /** True while the item box holds (or is rolling) something. */
    private boolean hasItem() {
        return (heldItem & 0xff) != NO_ITEM;
    }

    // What the skill buttons show follows the item box.
    private final Runnable itemPoll = new Runnable() {
        @Override
        public void run() {
            sendSkillPositions();
            if (driving()) {
                int now = NO_ITEM;
                try {
                    now = CTRNativeActivity.nativeJosjisItem();
                } catch (UnsatisfiedLinkError e) {
                    // Native not loaded yet.
                }
                // The roulette keeps spinning, so it is redrawn every time.
                if (now != heldItem || (now & 0xff) == 0x10) {
                    heldItem = now;
                    invalidate();
                }
            }
            postDelayed(this, 120);
        }
    };

    /** Where the game should draw the item icon; zero when not driving. */
    private void sendSkillPositions() {
        final boolean on = driving() && getWidth() > 0 && getHeight() > 0;
        try {
            CTRNativeActivity.nativeJosjisSkillIcons(
                    on ? plates() : 0, on ? packed(skillRight) : 0);
        } catch (UnsatisfiedLinkError e) {
            // Native not loaded yet.
        }
    }

    /** Non-zero while the game should draw START and REM; bits say pressed. */
    private int plates() {
        return 0x100 | (brakeId >= 0 ? 1 : 0) | (pauseId >= 0 ? 2 : 0);
    }

    private int packed(android.graphics.RectF box) {
        final int x = Math.round(box.centerX() * 1000 / getWidth());
        final int y = Math.round(box.centerY() * 1000 / getHeight());
        return (x << 16) | y;
    }

    private void drawDriving(Canvas canvas) {
        // START, REM and the skill box are drawn by the game itself.
        drawSide(canvas, -1);
        drawSide(canvas, 1);
    }

    /** A round item badge: the item held now, or an empty slot. */
    private void drawSkill(Canvas canvas, android.graphics.RectF box, boolean down) {
        final float cx = box.centerX();
        final float cy = box.centerY();
        final float r = Math.min(box.width(), box.height()) * 0.58f;
        final int id = heldItem & 0xff;
        final int count = heldItem >> 8;
        final boolean empty = id == NO_ITEM;
        final float stroke = ring.getStrokeWidth();
        final float textSize = label.getTextSize();

        // With an item the middle stays clear: the game draws its icon there.
        fill.setColor(Color.WHITE);
        fill.setShader(new android.graphics.RadialGradient(cx, cy - r * 0.4f, r * 1.5f,
                down ? Color.argb(235, 255, 190, 90) : Color.argb(150, 70, 66, 90),
                down ? Color.argb(235, 220, 90, 10) : Color.argb(170, 16, 14, 24),
                android.graphics.Shader.TileMode.CLAMP));
        if (empty || down) {
            canvas.drawCircle(cx, cy, r, fill);
        }
        fill.setShader(null);

        ring.setStrokeWidth(stroke * 3f);
        ring.setColor(empty ? Color.argb(110, 255, 255, 255) : Color.rgb(255, 150, 60));
        canvas.drawCircle(cx, cy, r, ring);
        ring.setStrokeWidth(stroke);
        ring.setColor(Color.argb(120, 255, 255, 255));
        canvas.drawCircle(cx, cy, r * 0.84f, ring);

        label.setFakeBoldText(true);
        if (empty) {
            label.setColor(Color.argb(150, 255, 255, 255));
            label.setTextSize(r * 0.34f);
            drawCentered(canvas, "SKILL", cx, cy);
        }

        label.setColor(Color.WHITE);
        label.setTextSize(textSize);
        ring.setStrokeWidth(stroke);
        ring.setColor(Color.argb(150, 255, 255, 255));
    }

    private void drawCentered(Canvas canvas, String text, float x, float y) {
        final Paint.FontMetrics fm = label.getFontMetrics();
        canvas.drawText(text, x, y - (fm.ascent + fm.descent) * 0.5f, label);
    }

    private String itemIcon(int id) {
        switch (id) {
        case 0: return "\uD83D\uDD25";
        case 1: case 0xa: return "\uD83D\uDCA3";
        case 2: case 0xb: return "\uD83D\uDE80";
        case 3: return "\uD83E\uDDE8";
        case 4: return "\uD83E\uDDEA";
        case 5: return "\uD83C\uDF00";
        case 6: return "\uD83D\uDEE1\uFE0F";
        case 7: return "\uD83D\uDC7A";
        case 8: return "\u23F0";
        case 9: return "\uD83D\uDD2E";
        case 0xc: return "\uD83D\uDC7B";
        case 0xd: return "\u26A1";
        case 0x10: // roulette
            final long step = android.os.SystemClock.uptimeMillis() / 120;
            return itemIcon((int) (step % 10));
        default: return "?";
        }
    }

    private String itemName(int id) {
        final Context c = getContext();
        switch (id) {
        case 0: return "TURBO";
        case 1: case 0xa: return CTRUi.t(c, "BOMB", "BOM");
        case 2: case 0xb: return CTRUi.t(c, "MISSILE", "ROKET");
        case 3: return "TNT";
        case 4: return CTRUi.t(c, "BEAKER", "RAMUAN");
        case 5: return CTRUi.t(c, "SPRING", "PER");
        case 6: return CTRUi.t(c, "SHIELD", "PERISAI");
        case 7: return CTRUi.t(c, "MASK", "TOPENG");
        case 8: return CTRUi.t(c, "CLOCK", "JAM");
        case 9: return "WARP";
        case 0xc: return CTRUi.t(c, "INVISIBLE", "SILUMAN");
        case 0xd: return CTRUi.t(c, "ENGINE", "MESIN");
        case 0x10: return CTRUi.t(c, "ROLLING", "ACAK");
        default: return "";
        }
    }

    /** A slanted racing plate, matching the launcher buttons. */
    private void drawPlate(Canvas canvas, android.graphics.RectF box, String caption, int color,
            boolean down) {
        final float lean = box.height() * 0.35f;
        final android.graphics.Path path = new android.graphics.Path();
        path.moveTo(box.left + lean, box.top);
        path.lineTo(box.right, box.top);
        path.lineTo(box.right - lean, box.bottom);
        path.lineTo(box.left, box.bottom);
        path.close();
        fill.setColor(down ? (color & 0x00FFFFFF) | 0xD8000000 : Color.argb(120, 16, 14, 24));
        canvas.drawPath(path, fill);

        // Coloured stripes at both ends.
        fill.setColor((color & 0x00FFFFFF) | 0xD0000000);
        final float w = box.height() * 0.22f;
        canvas.save();
        canvas.clipPath(path);
        for (int i = 0; i < 3; i++) {
            final float step = i * w * 1.8f;
            for (float x : new float[] { box.left + step, box.right - lean - w - step }) {
                final android.graphics.Path s = new android.graphics.Path();
                s.moveTo(x + lean, box.top);
                s.lineTo(x + lean + w, box.top);
                s.lineTo(x + w, box.bottom);
                s.lineTo(x, box.bottom);
                s.close();
                canvas.drawPath(s, fill);
            }
        }
        canvas.restore();

        final float textSize = label.getTextSize();
        label.setTextSize(box.height() * 0.5f);
        label.setTextSkewX(-0.2f);
        label.setFakeBoldText(true);
        label.setColor(Color.WHITE);
        drawCentered(canvas, caption, box.centerX(), box.centerY());
        label.setTextSkewX(0f);
        label.setTextSize(textSize);
    }

    /** A double chevron so the player can see which half is being held. */
    private void drawSide(Canvas canvas, int side) {
        final boolean down = steerId >= 0 && steerDir == side;
        final float cx = getWidth() * (side < 0 ? 0.07f : 0.93f);
        final float cy = getHeight() * 0.60f;
        final float d = getHeight() * 0.06f;
        final float stroke = ring.getStrokeWidth();
        ring.setStrokeWidth(d * 0.32f);
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStrokeJoin(Paint.Join.ROUND);
        ring.setColor(Color.argb(down ? 235 : 90, 255, 150, 60));
        for (int i = 0; i < 2; i++) {
            final float x = cx + side * (i - 0.5f) * d * 0.9f;
            final android.graphics.Path path = new android.graphics.Path();
            path.moveTo(x - side * d * 0.4f, cy - d);
            path.lineTo(x + side * d * 0.4f, cy);
            path.lineTo(x - side * d * 0.4f, cy + d);
            canvas.drawPath(path, ring);
        }
        ring.setStrokeWidth(stroke);
        ring.setColor(Color.argb(150, 255, 255, 255));
    }

    // 0 sharp (full lock at once, default), 1 normal, 2 custom.
    static int josjisSteer(Context context) {
        return context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .getInt("josjis_steer", 0);
    }

    static void setJosjisSteer(Context context, int mode) {
        context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .edit().putInt("josjis_steer", mode).apply();
    }

    private int steerMode = 1;
    private int sentSteerMode = -1;

    static boolean josjisDebug(Context context) {
        return context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .getBoolean("josjis_debug", false);
    }

    static void setJosjisDebug(Context context, boolean on) {
        context.getSharedPreferences("experimental", Context.MODE_PRIVATE)
                .edit().putBoolean("josjis_debug", on).apply();
    }

    // Debug panel: live state plus the last few changes, so one screenshot
    // shows what led to a bug.
    private boolean debugOn = false;
    private static final int DEBUG_LINES = 8;
    private final java.util.ArrayDeque<String> debugLog = new java.util.ArrayDeque<>();
    private long debugStart = 0;

    // The same events, and every finger, kept in a file that the launcher can export.
    static final String JOSJIS_LOG = "josjis_log.txt";
    private boolean logStarted = false;

    private void fileLog(String what) {
        if (!debugOn || !autoDriveOn) {
            return;
        }
        final java.io.File root = getContext().getExternalFilesDir(null);
        if (root == null) {
            return;
        }
        final java.io.File file = new java.io.File(root, JOSJIS_LOG);
        // A new session drops an already large log; writing stops at 3 MB.
        if (!logStarted && file.length() > 512 * 1024) {
            file.delete();
        }
        if (file.length() > 3 * 1024 * 1024) {
            return;
        }
        try (java.io.FileWriter out = new java.io.FileWriter(file, true)) {
            if (!logStarted) {
                out.write("=== sesi " + new java.util.Date() + " layar=" + getWidth() + "x"
                        + getHeight() + " hp=" + android.os.Build.MANUFACTURER + " "
                        + android.os.Build.MODEL + " android=" + android.os.Build.VERSION.SDK_INT
                        + " versi=" + appVersion() + " belok=" + steerMode + "\n");
                logStarted = true;
            }
            out.write(android.os.SystemClock.uptimeMillis() + " " + what + "\n");
        } catch (java.io.IOException e) {
            android.util.Log.w("JOSJIS", "log: " + e);
        }
    }

    private String appVersion() {
        try {
            return getContext().getPackageManager()
                    .getPackageInfo(getContext().getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    // While the log is on, the game's side of the story goes in five times a second.
    private final Runnable gamePoll = new Runnable() {
        @Override
        public void run() {
            if (driving()) {
                try {
                    fileLog(CTRNativeActivity.nativeJosjisState());
                } catch (UnsatisfiedLinkError e) {
                    // Native not loaded yet.
                }
            }
            postDelayed(this, 200);
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        removeCallbacks(gamePoll);
        removeCallbacks(itemPoll);
        post(itemPoll);
        if (debugOn && autoDriveOn) {
            postDelayed(gamePoll, 3000);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(itemPoll);
        removeCallbacks(gamePoll);
        super.onDetachedFromWindow();
    }

    private void logTouch(String what, MotionEvent event, int index) {
        final Mark mark = heldMark(event.getPointerId(index));
        fileLog(String.format(java.util.Locale.US, "%s no=%d #%d x=%.2f y=%.2f", what,
                mark == null ? 0 : mark.number, event.getPointerId(index),
                event.getX(index) / getWidth(), event.getY(index) / getHeight()));
    }

    // Numbered circles where the screen was touched, matching "no=" in the log.
    private static final long MARK_MS = 2000;
    private static final class Mark {
        int number;
        int id;
        float x;
        float y;
        long upAt = -1;     // -1 while the finger is down
        String role = "";
    }
    private final java.util.ArrayList<Mark> marks = new java.util.ArrayList<>();
    private int touchNumber = 0;

    private void addMark(int id, float x, float y) {
        if (!debugOn) {
            return;
        }
        endMarks(id, "batal");     // an id is reused once its finger is gone
        final Mark mark = new Mark();
        mark.number = ++touchNumber;
        mark.id = id;
        mark.x = x;
        mark.y = y;
        marks.add(mark);
    }

    private Mark heldMark(int id) {
        for (Mark mark : marks) {
            if (mark.id == id && mark.upAt < 0) {
                return mark;
            }
        }
        return null;
    }

    private String roleOf(int id) {
        if (id == steerId) return steerDir < 0 ? "BELOK KIRI" : "BELOK KANAN";
        if (id == tapId) return "TAP";
        if (id == skillLeftId || id == skillRightId) return "SKILL";
        if (id == brakeId) return "REM";
        if (id == pauseId) return "START";
        return "diabaikan";
    }

    /** Fixes the label of a lifted finger (id < 0: all of them). */
    private void endMarks(int id, String role) {
        for (Mark mark : marks) {
            if (mark.upAt < 0 && (id < 0 || mark.id == id)) {
                mark.upAt = android.os.SystemClock.uptimeMillis();
                mark.role = role;
            }
        }
    }

    private void drawMarks(Canvas canvas) {
        final long now = android.os.SystemClock.uptimeMillis();
        final float radius = getHeight() * 0.055f;
        final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        text.setShadowLayer(3f, 0f, 0f, Color.BLACK);

        for (int i = marks.size() - 1; i >= 0; i--) {
            if (marks.get(i).upAt >= 0 && now - marks.get(i).upAt > MARK_MS) {
                marks.remove(i);
            }
        }
        boolean fading = false;
        for (Mark mark : marks) {
            final boolean held = mark.upAt < 0;
            fading |= !held;
            final String role = held ? roleOf(mark.id) : mark.role;
            int color = 0xFF9A9A9A;                          // ignored or other
            if (role.startsWith("BELOK")) color = 0xFFFF963C;
            if (role.startsWith("NOS") || role.equals("TAP")) color = 0xFF2FA8FF;
            disc.setColor((color & 0x00FFFFFF) | (held ? 0xE6000000 : 0x80000000));
            canvas.drawCircle(mark.x, mark.y, radius, disc);
            text.setTextSize(radius);
            canvas.drawText(String.valueOf(mark.number), mark.x, mark.y + radius * 0.35f, text);
            text.setTextSize(radius * 0.55f);
            final boolean steering = held && mark.id == steerId;
            canvas.drawText(steering ? role + " " + slidePct + "%" : role, mark.x,
                    mark.y - radius * 1.25f, text);
            if (steering) {
                drawSlideBar(canvas, mark, radius, disc);
            }
        }
        if (fading) {
            postInvalidateDelayed(100);
        }
    }

    private void logState() {
        fileLog("  state belok=#" + steerId + (steerId < 0 ? "" : steerDir < 0 ? " kiri" : " kanan")
                + " tap=#" + tapId + " nos=" + nitro);
    }

    private void debugEvent(String what) {
        if (!debugOn || !autoDriveOn) {
            return;
        }
        final long now = android.os.SystemClock.uptimeMillis();
        if (debugStart == 0) {
            debugStart = now;
        }
        final String line = String.format(java.util.Locale.US, "%.2f %s",
                (now - debugStart) / 1000f, what);
        debugLog.addLast(line);
        while (debugLog.size() > DEBUG_LINES) {
            debugLog.removeFirst();
        }
        android.util.Log.i("JOSJIS", line);
        fileLog(what);
        invalidate();
    }

    /** The buttons currently sent to the game, by name. */
    private static String pressed(int mask) {
        final int[] bits = { BTN_CROSS, BTN_SQUARE, BTN_CIRCLE, BTN_R1, BTN_L1,
                BTN_LEFT, BTN_RIGHT, BTN_START };
        final String[] names = { "X", "REM", "O", "R1", "L1", "KIRI", "KANAN", "START" };
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < bits.length; i++) {
            if ((mask & bits[i]) == 0) {
                out.append(names[i]).append(' ');
            }
        }
        return out.length() == 0 ? "-" : out.toString().trim();
    }

    private boolean autoDriveOn = false;
    private boolean racing = false;

    /** True only during an actual race, with the option on and the controls up. */
    private boolean driving() {
        return autoDriveOn && racing && !menuOnly && !editMode && getVisibility() == VISIBLE;
    }

    /** Picks up a control style changed while the game is running. */
    void reloadMode() {
        release(-1);
        marks.clear();
        autoDriveOn = autoDrive(getContext());
        steerMode = josjisSteer(getContext());
        driftFirst = josjisDriftFirst(getContext());
        push();
        invalidate();
    }

    public void setRacing(boolean now) {
        if (now == racing) {
            return;
        }
        release(-1);
        marks.clear();
        racing = now;
        debugEvent(now ? "balapan mulai" : "balapan berhenti");
        push();
        invalidate();
    }

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        updatePlates();
        // Never leave the gas held while the controls are hidden.
        if (changed == this && autoDriveOn) {
            release(-1);
            push();
        }
    }

    static boolean menuButtonWithPad(Context context) {
        return context.getSharedPreferences("pad_ui", Context.MODE_PRIVATE)
                .getBoolean("menu_button", false);
    }

    static void setMenuButtonWithPad(Context context, boolean on) {
        context.getSharedPreferences("pad_ui", Context.MODE_PRIVATE)
                .edit().putBoolean("menu_button", on).apply();
    }

    public void setMenuOnly(boolean only) {
        if (only == menuOnly) {
            return;
        }
        release(-1);
        menuOnly = only;
        push();
        invalidate();
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** A round button: centre, radius, the bit it presses and its caption. */
    private static final class Btn {
        float cx, cy, r;
        final int bit;
        final String caption;
        int pointerId = -1;
        /** Also pressed by the thumb that is holding X. */
        boolean slid;

        boolean down() {
            return pointerId >= 0 || slid;
        }

        Btn(int bit, String caption) {
            this.bit = bit;
            this.caption = caption;
        }

        boolean contains(float x, float y) {
            final float dx = x - cx;
            final float dy = y - cy;
            // Generous hit area: fingers are imprecise and the art is small.
            final float hit = r * 1.35f;
            return (dx * dx + dy * dy) <= (hit * hit);
        }
    }

    private final Btn[] buttons = {
        new Btn(BTN_CROSS,    "X"),      // accelerate
        new Btn(BTN_SQUARE,   "□"), // brake
        new Btn(BTN_CIRCLE,   "O"),      // fire
        new Btn(BTN_TRIANGLE, "△"), // look back
        new Btn(BTN_L1,       "L1"),     // hop
        new Btn(BTN_R1,       "R1"),     // hop
        new Btn(BTN_L2,       "L2"),
        new Btn(BTN_R2,       "R2"),
        new Btn(BTN_START,    "START"),
        new Btn(BTN_SELECT,   "SELECT"),
        new Btn(BTN_MENU,     "MENU"),
    };

    // Analog stick.
    private float stickCx, stickCy, stickR, knobR;
    private int stickPointerId = -1;
    private float knobX, knobY;

    private int lastMask = ALL_RELEASED;
    private int lastX = 0;
    private int lastY = 0;

    private static final String PREFS = "touch_layout";
    private boolean editMode = false;
    private int dragId = -1;
    private Btn dragBtn; // null while dragging the stick
    private float dragDx, dragDy;

    /** Full-screen layout editor: drag anything, then save or reset. */
    public static void showEditor(Context context) {
        final android.app.Dialog dialog = new android.app.Dialog(context,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        final CTRTouchOverlay view = new CTRTouchOverlay(context);
        view.editMode = true;
        view.raceMode = true; // show every button

        final android.widget.LinearLayout bar = new android.widget.LinearLayout(context);
        final String[] names = { "Simpan", "Reset", "Batal" };
        final String[] english = { "Save", "Reset", "Cancel" };
        float density = context.getResources().getDisplayMetrics().density;
        for (int i = 0; i < names.length; i++) {
            final String name = names[i];
            final android.widget.Button button = new android.widget.Button(context);
            button.setText(CTRUi.t(context, english[i], name));
            CTRUi.slant(button, name.equals("Simpan"));
            button.setOnClickListener(v -> {
                if (name.equals("Reset")) {
                    view.resetLayout();
                    return;
                }
                if (name.equals("Simpan")) {
                    view.saveLayout();
                }
                dialog.dismiss();
            });
            android.widget.LinearLayout.LayoutParams params =
                    new android.widget.LinearLayout.LayoutParams(
                            Math.round(130 * density), Math.round(48 * density));
            params.setMargins(Math.round(5 * density), 0, Math.round(5 * density), 0);
            bar.addView(button, params);
        }

        final android.widget.FrameLayout root = new android.widget.FrameLayout(context);
        root.addView(view);
        root.addView(bar, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER));
        dialog.setContentView(root);
        dialog.getWindow().getDecorView().setSystemUiVisibility(
                SYSTEM_UI_FLAG_FULLSCREEN | SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        dialog.show();
    }

    private android.content.SharedPreferences prefs() {
        return getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Positions are stored as fractions so they survive a size change. */
    private void loadLayout(int w, int h) {
        final android.content.SharedPreferences p = prefs();
        stickCx = p.getFloat("stick_x", stickCx / w) * w;
        stickCy = p.getFloat("stick_y", stickCy / h) * h;
        knobX = stickCx;
        knobY = stickCy;
        for (Btn b : buttons) {
            b.cx = p.getFloat(b.bit + "_x", b.cx / w) * w;
            b.cy = p.getFloat(b.bit + "_y", b.cy / h) * h;
        }
    }

    private void saveLayout() {
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        final android.content.SharedPreferences.Editor e = prefs().edit();
        e.putFloat("stick_x", stickCx / w).putFloat("stick_y", stickCy / h);
        for (Btn b : buttons) {
            e.putFloat(b.bit + "_x", b.cx / w).putFloat(b.bit + "_y", b.cy / h);
        }
        e.apply();
    }

    private void resetLayout() {
        prefs().edit().clear().apply();
        layoutControls(getWidth(), getHeight());
        invalidate();
    }

    private void drag(MotionEvent event) {
        final int action = event.getActionMasked();
        final int index = event.getActionIndex();

        if (action == MotionEvent.ACTION_DOWN) {
            final float x = event.getX(index);
            final float y = event.getY(index);
            dragBtn = null;
            for (Btn b : buttons) {
                if (b.contains(x, y)) {
                    dragBtn = b;
                    break;
                }
            }
            final boolean onStick = Math.hypot(x - stickCx, y - stickCy) <= stickR;
            if (dragBtn == null && !onStick) {
                return;
            }
            dragId = event.getPointerId(index);
            dragDx = (dragBtn != null ? dragBtn.cx : stickCx) - x;
            dragDy = (dragBtn != null ? dragBtn.cy : stickCy) - y;
        } else if (action == MotionEvent.ACTION_MOVE && dragId >= 0) {
            final int i = event.findPointerIndex(dragId);
            if (i < 0) {
                return;
            }
            final float x = Math.max(0, Math.min(getWidth(), event.getX(i) + dragDx));
            final float y = Math.max(0, Math.min(getHeight(), event.getY(i) + dragDy));
            if (dragBtn != null) {
                dragBtn.cx = x;
                dragBtn.cy = y;
            } else {
                stickCx = knobX = x;
                stickCy = knobY = y;
            }
            invalidate();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragId = -1;
        }
    }

    public CTRTouchOverlay(Context context) {
        super(context);
        setFocusable(false);
        setClickable(false);
        autoDriveOn = autoDrive(context);
        steerMode = josjisSteer(context);
        driftFirst = josjisDriftFirst(context);
        debugOn = josjisDebug(context);

        fill.setStyle(Paint.Style.FILL);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(Color.argb(150, 255, 255, 255));
        label.setColor(Color.argb(190, 255, 255, 255));
        label.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutControls(w, h);
    }

    private void layoutControls(int w, int h) {
        // Scale everything off the short edge so the controls stay the same
        // physical size whatever the aspect ratio is.
        final float unit = Math.min(w, h);
        final float r = unit * 0.085f;

        ring.setStrokeWidth(Math.max(2f, unit * 0.005f));
        label.setTextSize(r * 0.72f);

        stickR = unit * 0.20f;
        knobR = stickR * 0.42f;
        // Default positions. Sideways distances are in short-edge units from the
        // left edge, right edge or centre, so they hold on any screen width.
        stickCx = unit * 0.269f;
        stickCy = h * 0.730f;
        knobX = stickCx;
        knobY = stickCy;

        place(BTN_L1, unit * 0.155f, h * 0.155f, r * 0.9f);
        place(BTN_L2, unit * 0.342f, h * 0.155f, r * 0.8f);
        place(BTN_R2, w - unit * 0.342f, h * 0.155f, r * 0.8f);
        place(BTN_R1, w - unit * 0.156f, h * 0.155f, r * 0.9f);
        place(BTN_MENU, w - unit * 0.127f, h * 0.054f, r * 0.72f);

        place(BTN_TRIANGLE, w - unit * 0.249f, h * 0.594f, r);
        place(BTN_SQUARE,   w - unit * 0.406f, h * 0.752f, r);
        place(BTN_CIRCLE,   w - unit * 0.092f, h * 0.752f, r);
        place(BTN_CROSS,    w - unit * 0.249f, h * 0.908f, r);

        place(BTN_SELECT, w * 0.5f - unit * 0.198f, h * 0.920f, r * 0.72f);
        place(BTN_START,  w * 0.5f + unit * 0.237f, h * 0.920f, r * 0.72f);

        loadLayout(w, h);
        layoutDriving(w, h);
    }

    private boolean raceMode = false;
    private boolean onMainMenu = false;

    public void setOnMainMenu(boolean main) {
        if (main == onMainMenu) {
            return;
        }
        release(-1);
        onMainMenu = main;
        push();
        invalidate();
    }

    /** Menus only need the stick, X, triangle and START. */
    // Menus: swipe to move the cursor, tap to confirm. No stick, no X.
    private int swipeId = -1;
    private float swipeX;
    private float swipeY;
    private boolean swiped;
    private long swipeAt;
    private int pulseBit = 0;
    private boolean pulsing = false;
    private final java.util.ArrayDeque<Integer> pulses = new java.util.ArrayDeque<>();

    private boolean swipeMenu() {
        return !raceMode && !editMode && !menuOnly && !driving();
    }

    // In the menus BACK (triangle), START and MENU are drawn by the game, at fixed
    // places. Positions are in its 512x216 screen, see Ctrds_DrawMenuPlates.
    private static int plateBit(int btn) {
        return btn == BTN_TRIANGLE ? 1 : btn == BTN_START ? 2 : btn == BTN_MENU ? 4 : 0;
    }

    private android.graphics.RectF menuPlate(int bit) {
        // BACK bottom right, START top right: clear of the lists and titles.
        final float x = bit == 1 ? 436 : 440;
        final float w = bit == 1 ? 72 : 68;
        final float y = bit == 1 ? 192 : 4;
        // A little taller than the frame, for the finger.
        return new android.graphics.RectF(x / 512f * getWidth(), (y - 4) / 216f * getHeight(),
                (x + w) / 512f * getWidth(), (y + 25) / 216f * getHeight());
    }

    private int sentPlates = -1;

    private void updatePlates() {
        int flags = 0;
        if (swipeMenu() && getVisibility() == VISIBLE) {
            for (Btn b : buttons) {
                final int bit = plateBit(b.bit);
                if (bit != 0 && isShown(b)) {
                    flags |= bit | (b.pointerId >= 0 ? bit << 4 : 0);
                }
            }
        }
        if (flags != sentPlates) {
            try {
                CTRNativeActivity.nativeMenuPlates(flags);
                sentPlates = flags;
            } catch (UnsatisfiedLinkError e) {
                // Native not loaded yet; the next draw tries again.
            }
        }
    }

    private void swipeMove(float x, float y) {
        final float step = getHeight() * 0.09f;
        final float dx = x - swipeX;
        final float dy = y - swipeY;
        if (Math.max(Math.abs(dx), Math.abs(dy)) < step) {
            return;
        }
        swiped = true;
        swipeX = x;
        swipeY = y;
        if (Math.abs(dy) >= Math.abs(dx)) {
            // Like scrolling a list: finger up moves down the list.
            pulse(dy < 0 ? BTN_DOWN : BTN_UP);
        } else {
            pulse(dx < 0 ? BTN_LEFT : BTN_RIGHT);
        }
    }

    /** Queues one short press, long enough for a 30 fps game to see. */
    private void pulse(int bit) {
        if (pulses.size() < 8) {
            pulses.add(bit);
        }
        if (!pulsing) {
            nextPulse();
        }
    }

    private void nextPulse() {
        final Integer bit = pulses.poll();
        pulsing = bit != null;
        if (bit == null) {
            return;
        }
        pulseBit = bit;
        push();
        postDelayed(() -> {
            pulseBit = 0;
            push();
            postDelayed(this::nextPulse, 70);
        }, 70);
    }

    private boolean isShown(Btn b) {
        if (b.bit == BTN_CROSS && swipeMenu()) {
            return false;
        }
        // Auto drive has its own fixed set, see driveButtons.
        if (driving()) {
            return false;
        }
        if (editMode) {
            return true;
        }
        // MENU belongs to the main menu and character select, never gameplay.
        if (b.bit == BTN_MENU) {
            // Hidden on the touch menus for now; kept for play with a gamepad.
            return menuOnly && onMainMenu;
        }
        if (menuOnly) {
            return false;
        }
        return raceMode || b.bit == BTN_CROSS || b.bit == BTN_TRIANGLE || b.bit == BTN_START;
    }

    public void setRaceMode(boolean race) {
        if (race == raceMode) {
            return;
        }
        raceMode = race;
        pulses.clear();
        swipeId = -1;
        stickPointerId = -1;
        for (Btn b : buttons) {
            if (!isShown(b)) {
                b.pointerId = -1;
                b.slid = false;
            }
        }
        push();
        invalidate();
    }

    private void place(int bit, float cx, float cy, float r) {
        for (Btn b : buttons) {
            if (b.bit == bit) {
                b.cx = cx;
                b.cy = cy;
                b.r = r;
                return;
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        if (driving()) {
            drawDriving(canvas);
            if (debugOn) {
                drawMarks(canvas);
            }
            return;
        }

        if (!menuOnly && !swipeMenu()) {
            drawStick(canvas);
        }

        updatePlates();
        for (Btn b : buttons) {
            if (isShown(b) && !(swipeMenu() && plateBit(b.bit) != 0)) {
                drawButton(canvas, b);
            }
        }
    }

    /** Dark well with an orange rim and arrows, and a shaded orange knob. */
    private void drawStick(Canvas canvas) {
        final boolean held = stickPointerId >= 0;
        final float stroke = ring.getStrokeWidth();

        fill.setColor(Color.argb(105, 20, 18, 28));
        canvas.drawCircle(stickCx, stickCy, stickR, fill);
        ring.setColor(Color.argb(210, 255, 150, 60));
        ring.setStrokeWidth(stroke * 2.2f);
        canvas.drawCircle(stickCx, stickCy, stickR, ring);
        ring.setColor(Color.argb(80, 255, 255, 255));
        ring.setStrokeWidth(stroke);
        canvas.drawCircle(stickCx, stickCy, stickR * 0.62f, ring);

        // Four arrows, one path turned a quarter at a time.
        final android.graphics.Path arrow = new android.graphics.Path();
        arrow.moveTo(stickCx, stickCy - stickR * 0.90f);
        arrow.lineTo(stickCx + stickR * 0.11f, stickCy - stickR * 0.74f);
        arrow.lineTo(stickCx - stickR * 0.11f, stickCy - stickR * 0.74f);
        arrow.close();
        fill.setColor(Color.argb(200, 255, 190, 110));
        for (int i = 0; i < 4; i++) {
            canvas.drawPath(arrow, fill);
            canvas.rotate(90f, stickCx, stickCy);
        }

        fill.setColor(Color.WHITE); // full alpha for the shader
        fill.setShader(new android.graphics.RadialGradient(
                knobX - knobR * 0.3f, knobY - knobR * 0.3f, knobR * 1.4f,
                held ? Color.rgb(255, 220, 150) : Color.rgb(255, 180, 90),
                held ? Color.rgb(230, 110, 20) : Color.rgb(150, 70, 20),
                android.graphics.Shader.TileMode.CLAMP));
        canvas.drawCircle(knobX, knobY, knobR, fill);
        fill.setShader(null);

        ring.setColor(Color.argb(230, 255, 255, 255));
        ring.setStrokeWidth(stroke * 1.4f);
        canvas.drawCircle(knobX, knobY, knobR, ring);
        canvas.drawCircle(knobX, knobY, knobR * 0.55f, ring);

        ring.setStrokeWidth(stroke);
        ring.setColor(Color.argb(150, 255, 255, 255));
    }

    /** PlayStation colours for the face buttons, orange for the rest. */
    private static int tint(int bit) {
        switch (bit) {
        case BTN_CROSS:    return Color.rgb(110, 165, 255);
        case BTN_CIRCLE:   return Color.rgb(255, 100, 100);
        case BTN_SQUARE:   return Color.rgb(240, 130, 215);
        case BTN_TRIANGLE: return Color.rgb(80, 220, 160);
        default:           return Color.rgb(255, 150, 60);
        }
    }

    private void drawButton(Canvas canvas, Btn b) {
        final boolean down = b.down();
        final int color = tint(b.bit);
        final boolean face = b.bit == BTN_CROSS || b.bit == BTN_CIRCLE
                || b.bit == BTN_SQUARE || b.bit == BTN_TRIANGLE;
        final boolean small = b.bit == BTN_START || b.bit == BTN_SELECT
                || b.bit == BTN_MENU;

        // Round face buttons; pills for shoulders and START/SELECT.
        final float halfW = face ? b.r : b.r * (small ? 1.45f : 1.15f);
        final float halfH = face ? b.r : b.r * (small ? 0.62f : 0.72f);
        final float corner = halfH;
        final android.graphics.RectF box = new android.graphics.RectF(
                b.cx - halfW, b.cy - halfH, b.cx + halfW, b.cy + halfH);

        fill.setColor(down ? (color & 0x00FFFFFF) | 0xC8000000 : Color.argb(105, 20, 18, 28));
        canvas.drawRoundRect(box, corner, corner, fill);

        final float stroke = ring.getStrokeWidth();
        ring.setColor((color & 0x00FFFFFF) | (down ? 0xFF000000 : 0xC0000000));
        ring.setStrokeWidth(stroke * 1.6f);
        canvas.drawRoundRect(box, corner, corner, ring);

        ring.setColor(down ? Color.WHITE : color);
        ring.setStrokeWidth(stroke * 2.2f);
        ring.setStrokeJoin(Paint.Join.ROUND);
        ring.setStrokeCap(Paint.Cap.ROUND);

        // Symbols are drawn as shapes so they do not depend on the phone's font.
        final float d = b.r * 0.36f;
        if (b.bit == BTN_CROSS) {
            canvas.drawLine(b.cx - d, b.cy - d, b.cx + d, b.cy + d, ring);
            canvas.drawLine(b.cx - d, b.cy + d, b.cx + d, b.cy - d, ring);
        } else if (b.bit == BTN_CIRCLE) {
            canvas.drawCircle(b.cx, b.cy, d * 1.15f, ring);
        } else if (b.bit == BTN_SQUARE) {
            canvas.drawRect(b.cx - d, b.cy - d, b.cx + d, b.cy + d, ring);
        } else if (b.bit == BTN_TRIANGLE) {
            final android.graphics.Path path = new android.graphics.Path();
            path.moveTo(b.cx, b.cy - d * 1.25f);
            path.lineTo(b.cx + d * 1.15f, b.cy + d * 0.8f);
            path.lineTo(b.cx - d * 1.15f, b.cy + d * 0.8f);
            path.close();
            canvas.drawPath(path, ring);
        } else {
            final float size = label.getTextSize();
            label.setTextSize(small ? size * 0.7f : size);
            label.setColor(Color.WHITE);
            label.setFakeBoldText(true);
            final Paint.FontMetrics fm = label.getFontMetrics();
            canvas.drawText(b.caption, b.cx, b.cy - (fm.ascent + fm.descent) * 0.5f, label);
            label.setTextSize(size);
        }

        // Restore the shared paint for the stick.
        ring.setStrokeWidth(stroke);
        ring.setColor(Color.argb(150, 255, 255, 255));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (editMode) {
            drag(event);
            return true;
        }

        final int action = event.getActionMasked();

        // Leave every other touch alone while only MENU is showing.
        if (menuOnly && action == MotionEvent.ACTION_DOWN) {
            boolean hit = false;
            for (Btn b : buttons) {
                hit |= b.bit == BTN_MENU && b.contains(event.getX(), event.getY());
            }
            if (!hit) {
                return false;
            }
        }

        switch (action) {
        case MotionEvent.ACTION_DOWN:
        case MotionEvent.ACTION_POINTER_DOWN: {
            final int index = event.getActionIndex();
            final boolean log = driving();
            if (log) {
                addMark(event.getPointerId(index), event.getX(index), event.getY(index));
                logTouch("sentuh", event, index);
            }
            claim(event.getPointerId(index), event.getX(index), event.getY(index));
            if (log) {
                logState();
            }
            break;
        }

        case MotionEvent.ACTION_MOVE: {
            for (int i = 0; i < event.getPointerCount(); i++) {
                final int id = event.getPointerId(i);
                if (id == stickPointerId) {
                    moveStick(event.getX(i), event.getY(i));
                } else if (id == swipeId) {
                    if (swipeMenu()) {
                        swipeMove(event.getX(i), event.getY(i));
                    }
                } else if (!isClaimed(id)) {
                    // A finger that is down but owns nothing. Normally that
                    // cannot happen, because ACTION_DOWN claims it -- but a
                    // cancelled gesture releases every button while the fingers
                    // are still on the glass, and Android will not send another
                    // ACTION_DOWN for a finger that never left. Without this the
                    // held accelerator stays released until the player lifts
                    // their thumb and presses again, which is seconds of a kart
                    // that will not move with the gas held down.
                    claim(id, event.getX(i), event.getY(i));
                }
            }
            slideSteer(event);
            updateSlide(event);
            break;
        }

        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_POINTER_UP:
        case MotionEvent.ACTION_CANCEL: {
            final int id = (action == MotionEvent.ACTION_CANCEL)
                    ? -1 : event.getPointerId(event.getActionIndex());

            if (action == MotionEvent.ACTION_CANCEL) {
                android.util.Log.i("CTR-DS", "touch gesture cancelled with "
                        + event.getPointerCount() + " pointer(s) still down");
            }

            final boolean log = driving();
            if (log) {
                if (id < 0) {
                    fileLog("batal semua");
                } else {
                    logTouch("angkat", event, event.getActionIndex());
                }
            }
            final String role = id < 0 ? "batal" : roleOf(id);
            final int nosBefore = nitro;
            release(id);
            if (log) {
                endMarks(id, role.equals("TAP") && nitro > nosBefore ? "NOS " + nitro : role);
                logState();
            }
            break;
        }

        default:
            break;
        }

        push();
        invalidate();
        return true;
    }

    private void claim(int pointerId, float x, float y) {
        if (driving()) {
            claimDriving(pointerId, x, y);
            return;
        }

        for (Btn b : buttons) {
            if (isShown(b) && b.pointerId < 0 && (swipeMenu() && plateBit(b.bit) != 0
                    ? menuPlate(plateBit(b.bit)).contains(x, y)
                    : b.contains(x, y))) {
                b.pointerId = pointerId;
                buzz(getContext());
                if (b.bit == BTN_MENU) {
                    // Same path as Android's Back, which native turns into the menu.
                    org.libsdl.app.SDLActivity.onNativeKeyDown(android.view.KeyEvent.KEYCODE_BACK);
                    org.libsdl.app.SDLActivity.onNativeKeyUp(android.view.KeyEvent.KEYCODE_BACK);
                }
                return;
            }
        }

        if (swipeMenu()) {
            if (swipeId < 0) {
                swipeId = pointerId;
                swipeX = x;
                swipeY = y;
                swiped = false;
                swipeAt = android.os.SystemClock.uptimeMillis();
            }
            return;
        }

        // Anything in the lower-left quadrant that missed a button grabs the
        // stick, so the thumb does not have to find the well exactly.
        if (!menuOnly && stickPointerId < 0 && (Math.hypot(x - stickCx, y - stickCy) <= stickR * 1.2f
                || (x < getWidth() * 0.5f && y > getHeight() * 0.35f))) {
            stickPointerId = pointerId;
            moveStick(x, y);
        }
    }

    /**
     * The thumb holding X can roll or slide onto another face button and press
     * both, so firing does not mean letting go of the gas.
     */
    private void updateSlide(MotionEvent event) {
        int index = -1;
        for (Btn b : buttons) {
            if (b.bit == BTN_CROSS && b.pointerId >= 0) {
                index = event.findPointerIndex(b.pointerId);
            }
        }

        for (Btn b : buttons) {
            final boolean other = b.bit == BTN_CIRCLE || b.bit == BTN_SQUARE
                    || b.bit == BTN_TRIANGLE;
            final boolean was = b.slid;
            b.slid = other && index >= 0 && isShown(b)
                    && b.contains(event.getX(index), event.getY(index));
            if (b.slid && !was) {
                buzz(getContext());
            }
        }
    }

    /** Whether this pointer currently owns a button or the stick. */
    private boolean isClaimed(int pointerId) {
        if (pointerId == stickPointerId || pointerId == swipeId || isDrivingPointer(pointerId)) {
            return true;
        }

        for (Btn b : buttons) {
            if (b.pointerId == pointerId) {
                return true;
            }
        }

        return false;
    }

    private void release(int pointerId) {
        if (pointerId < 0) {
            swipeId = -1;
        } else if (pointerId == swipeId) {
            swipeId = -1;
            if (!swiped && swipeMenu()
                    && android.os.SystemClock.uptimeMillis() - swipeAt < 600) {
                buzz(getContext());
                boolean handled = false;
                try {
                    // The name screen picks the letter under the finger itself.
                    handled = CTRNativeActivity.nativeMenuTap(
                            swipeX / getWidth(), swipeY / getHeight()) != 0;
                } catch (UnsatisfiedLinkError e) {
                    // Native not loaded yet.
                }
                if (!handled) {
                    pulse(BTN_CROSS);
                }
            }
        }
        releaseDriving(pointerId);
        for (Btn b : buttons) {
            // Lifting the X thumb drops whatever it had slid onto.
            if (pointerId < 0 || (b.bit == BTN_CROSS && b.pointerId == pointerId)) {
                for (Btn other : buttons) {
                    other.slid = false;
                }
            }
        }

        for (Btn b : buttons) {
            if (pointerId < 0 || b.pointerId == pointerId) {
                b.pointerId = -1;
            }
        }

        if (pointerId < 0 || stickPointerId == pointerId) {
            stickPointerId = -1;
            knobX = stickCx;
            knobY = stickCy;
        }
    }

    private void moveStick(float x, float y) {
        float dx = x - stickCx;
        float dy = y - stickCy;

        final float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len > stickR) {
            dx = dx / len * stickR;
            dy = dy / len * stickR;
        }

        knobX = stickCx + dx;
        knobY = stickCy + dy;
    }

    private boolean antiSwingSent;

    /** Current state to native, only when it actually changed. */
    private void push() {
        updatePlates();
        if (!antiSwingSent) {
            try {
                CTRNativeActivity.nativeJosjisAntiSwing(
                        CTRSteerTuning.antiSwing(getContext()) ? 1 : 0);
                antiSwingSent = true;
            } catch (UnsatisfiedLinkError e) {
                // Native not loaded yet; the next push tries again.
            }
        }

        // The gradual steering lives in the game; it is only on while driving.
        final int wanted = driving() ? steerMode : 0;
        if (wanted != sentSteerMode) {
            try {
                CTRNativeActivity.nativeJosjisSteer(wanted);
                sentSteerMode = wanted;
            } catch (UnsatisfiedLinkError e) {
                // Native not loaded yet; the next push tries again.
            }
        }

        final int slide = driving() && steerId >= 0 ? slidePct : 100;
        if (slide != sentSlidePct) {
            try {
                CTRNativeActivity.nativeJosjisSlide(slide);
                sentSlidePct = slide;
            } catch (UnsatisfiedLinkError e) {
                // Native not loaded yet; the next push tries again.
            }
        }

        // The pressure meter is the game's own turbo bar.
        try {
            CTRNativeActivity.nativeJosjisMeter(driving() && steerId >= 0 && nitro < 4
                    ? (int) Math.min(NOS_CHARGE_MS,
                            android.os.SystemClock.uptimeMillis() - chargeFrom)
                    : -1);
        } catch (UnsatisfiedLinkError e) {
            // Native not loaded yet.
        }

        int mask = ALL_RELEASED;

        for (Btn b : buttons) {
            if (b.down()) {
                mask &= ~b.bit;
            }
        }

        if (pulseBit != 0) {
            mask &= ~pulseBit;
        }

        int ax = 0;
        int ay = 0;

        if (stickPointerId >= 0 && stickR > 0f) {
            final float nx = (knobX - stickCx) / stickR;
            final float ny = (knobY - stickCy) / stickR;

            ax = (int) (nx * 32767f);
            ay = (int) (ny * 32767f);

            // Also drive the d-pad: menus read it, and it is the path both
            // steering modes already go through.
            final float dead = 0.45f;
            if (nx < -dead) mask &= ~BTN_LEFT;
            if (nx >  dead) mask &= ~BTN_RIGHT;
            if (ny < -dead) mask &= ~BTN_UP;
            if (ny >  dead) mask &= ~BTN_DOWN;
        }

        if (driving()) {
            // Gas is held for the player; braking lets go of it.
            if (brakeId >= 0) {
                // Brake plus "down" slows the kart and then backs it up.
                mask &= ~BTN_SQUARE;
                mask &= ~BTN_DOWN;
                ay = 32767;
            } else {
                mask &= ~BTN_CROSS;
            }
            if (drifting && steerId >= 0
                    && android.os.SystemClock.uptimeMillis() >= hopGapUntil) mask &= ~BTN_R1;
            if (skillLeftId >= 0 || skillRightId >= 0) mask &= ~BTN_CIRCLE;
            if (pauseId >= 0) mask &= ~BTN_START;
            final long now = android.os.SystemClock.uptimeMillis();
            if (now < jumpUntil) mask &= ~BTN_R1;
            if (steerId >= 0 && (now - steerDownAt >= JUMP_GAP_MS || drifting || nitro > 0)) {
                mask &= ~(steerDir < 0 ? BTN_LEFT : BTN_RIGHT);
                ax = steerDir * 32767;
            }
        }

        sendSkillPositions();

        if (mask != lastMask || ax != lastX || ay != lastY) {
            lastMask = mask;
            lastX = ax;
            lastY = ay;
            if (driving()) {
                debugEvent("> " + pressed(mask));
            }

            try {
                CTRNativeActivity.nativeTouchInput(mask, ax, ay);
            } catch (UnsatisfiedLinkError e) {
                // Native not loaded yet; the next event will carry the state.
            }
        }
    }
}
