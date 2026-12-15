package app.struna.tuner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.Arrays;

/** Whole tuner UI drawn on one canvas: top bar, meter, headstock photo, overlays. */
final class TunerView extends View {

    interface Callbacks {
        void onPlayString(int midi, float hz);
        void onRequestMic();
        void onExit();
        void onInTune(boolean withSound);
    }

    static final String VERSION = "2.1";

    // ---- colours ----
    private static final int BG = 0xFF17191D;
    private static final int GRID = 0xFF22262B;
    private static final int TEXT = 0xFFE9ECEF;
    private static final int TEXT_DIM = 0xFF8A929B;
    private static final int TEXT_FAINT = 0xFF5C646D;
    private static final int GREEN = 0xFF3DDC84;
    private static final int AMBER = 0xFFF5C451;
    private static final int RED = 0xFFFF6B5E;
    private static final int ACCENT = 0xFF4FA8FF;   // blue from the logo
    private static final int ORANGE = 0xFFFF9F1C;   // orange from the logo
    private static final int BTN = 0xFF2B3036;
    private static final int PANEL = 0xFF22262C;

    private static final long HOLD_MS = 1500;       // keep last reading while the string fades
    private static final int MEDIAN = 7;

    private final Callbacks callbacks;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);

    // ---- tuner state ----
    private int tuningIdx = 0;
    private int locked = -1;           // string fixed by a tap, -1 = automatic
    private int activeString = -1;     // string currently shown
    private boolean active;            // a reading is shown (live or held)
    private boolean live;              // sound is being detected right now
    private float targetCents, shownCents, dispCents;
    private float lastHz;
    private long lastPitchAt;
    private int pitchedRun;
    private final boolean[] tuned = new boolean[6];
    private long inTuneSince = -1;
    private long outOfTuneSince = -1;
    private long ignoreUntil;
    private final float[] recentHz = new float[MEDIAN];
    private int recentCount;
    private float lastMedian = -1;
    private float lastLevel;
    private float notePeak;            // loudest level of the current note
    private boolean reliable;          // current frame loud enough to trust
    private int settle;                // frames to skip right after a pluck
    private int stableFrames;          // frames the current note has been consistent
    private float candidate = -1;      // possible new note waiting for confirmation
    private int candCount;
    private boolean soundOn = true;    // signal when the string is exactly in tune
    private boolean inTuneSignalled;
    private final float[] recentCents = new float[12];  // for a clean value to hold
    private int centsCount;
    private final float[] history = new float[120];
    private int historyCount;
    private String message;            // permission / error message
    private final float a4 = 440f;
    private long stringsBlockedUntil;  // string/peg taps disabled (startup melody)

    // ---- splash screen (shown while the startup melody plays) ----
    private static final long MORPH_MS = 1000;           // splash -> main screen transition
    private long splashStart = -1;                       // -1 = no splash
    private long splashMelodyMs;                         // melody length; morph starts 0.5 s before its end
    private static final String[] SPLASH_TEXT = {"Тюнер для", "настройки гитары"};

    // ---- overlays ----
    private boolean menuOpen, aboutOpen;
    private float menuAnim;            // 0 = closed, 1 = open

    // ---- layout ----
    private float W, H, u, cx;
    private final RectF logoBox = new RectF(), tuningPill = new RectF(), menuBox = new RectF();
    private float exitX, exitY, exitR, rowH, soundX;
    private float scaleY, scaleHalf, traceTop, traceBottom, meterBottom;
    private float hy0, nutY;
    private final float[] postX = new float[6], postY = new float[6];
    private final float[] btnX = new float[6], btnY = new float[6];
    private final float[] pegX = new float[6], pegY = new float[6];
    private final float[] nutX = new float[6], endX = new float[6];
    private float btnR, photoScale, photoLeft, photoTop;
    private Bitmap photo, logo;
    private final RectF photoDst = new RectF();
    private final Rect photoSrc = new Rect(), logoSrc = new Rect();

    // ---- coordinates measured on the headstock photo (896 x 1200 px) ----
    // string index 0 = 6th (thickest, low E) ... 5 = 1st (thinnest, high E)
    private static final float PH_W = 896, PH_H = 1200, PH_CX = 448;
    private static final float PH_TOP = 318, PH_NUT = 828, PH_PEG_SPAN = 170;
    private static final float[] PH_POST_X = {388, 388, 386, 513, 512, 512};
    private static final float[] PH_POST_Y = {678, 561, 445, 445, 561, 678};
    private static final float[] PH_PEG_X = {307, 306, 302, 595, 592, 590};
    private static final float[] PH_PEG_Y = {665, 553, 441, 441, 553, 665};
    private static final float[] PH_NUT_X = {387, 412, 438, 462, 487, 511};
    private static final float[] PH_END_X = {382, 410, 437, 464, 489, 514};
    private static final float[] PH_LEAVE_DX = {7, 7, 9, -9, -7, -7};

    TunerView(Context ctx, Callbacks callbacks) {
        super(ctx);
        this.callbacks = callbacks;
        setBackgroundColor(BG);
        setHapticFeedbackEnabled(true);
        Arrays.fill(history, Float.NaN);
    }

    // ================= public API =================

    void setMessage(String msg) { message = msg; invalidate(); }

    void setPhoto(Bitmap bmp) {
        photo = bmp;
        if (bmp != null) photoSrc.set(0, 0, bmp.getWidth(), bmp.getHeight());
        invalidate();
    }

    void setLogo(Bitmap bmp) {
        logo = bmp;
        if (bmp != null) logoSrc.set(0, 0, bmp.getWidth(), bmp.getHeight());
        if (W > 0) layoutTop();
        invalidate();
    }

    Tuning tuning() { return Tuning.ALL[tuningIdx]; }
    int getTuningIdx() { return tuningIdx; }
    void restore(int idx, boolean sound) {
        if (idx >= 0 && idx < Tuning.ALL.length) tuningIdx = idx;
        soundOn = sound;
    }
    boolean isSoundOn() { return soundOn; }

    /** Note the analyser should keep following (-1 = none). */
    float trackHz() {
        // keep following through short gaps (e.g. while our own in-tune signal plays)
        boolean recent = SystemClock.uptimeMillis() - lastPitchAt < 400;
        return active && recent && stableFrames >= 4 ? lastMedian : -1;
    }

    /**
     * Startup melody: ignore the microphone and block the string/peg buttons
     * (no reference tones) while it plays.
     */
    void ignoreFor(long ms) {
        ignoreUntil = SystemClock.uptimeMillis() + ms;
        stringsBlockedUntil = ignoreUntil;
    }

    /**
     * Start the splash screen: logo and caption fade in while the melody plays; 0.5 s before
     * the melody ends the splash morphs into the main screen within 1 s (logo flies to its place
     * in the top bar). The app is ready melodyMs + 0.5 s after launch.
     */
    void startSplash(long melodyMs) { startSplash(melodyMs, 0); }

    /** leadMs: plain black screen before the melody and the logo start. */
    void startSplash(long melodyMs, long leadMs) {
        splashMelodyMs = Math.max(melodyMs, 1200);
        splashStart = SystemClock.uptimeMillis() + leadMs;   // scenario (melody) start
        ignoreFor(leadMs + splashMelodyMs + MORPH_MS / 2);
        invalidate();
    }

    /** Skip the splash immediately (app left during the melody). */
    void endSplash() {
        splashStart = -1;
        ignoreFor(0);
    }

    private boolean splashActive() {
        if (splashStart < 0) return false;
        if (SystemClock.uptimeMillis() - splashStart >= splashMelodyMs + MORPH_MS / 2) {
            splashStart = -1;
            return false;
        }
        return true;
    }

    private static float smooth(float x) {
        x = clamp(x, 0, 1);
        return x * x * (3 - 2 * x);
    }

    private void drawSplash(Canvas c) {
        long t = SystemClock.uptimeMillis() - splashStart;
        if (t < 0) {                       // black lead-in before the melody
            c.drawColor(0xFF000000);
            return;
        }
        long morphStart = splashMelodyMs - MORPH_MS / 2;
        float m = smooth((t - morphStart) / (float) MORPH_MS);     // 0 = splash, 1 = main screen

        // background of the splash fades away, revealing the main screen
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, 0, 0, H,
                withAlpha(0xFF202328, 1 - m), withAlpha(0xFF111316, 1 - m), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        // the splash background comes out of black smoothly
        float fromBlack = 1 - smooth(t / 600f);
        if (fromBlack > 0) {
            p.setColor(withAlpha(0xFF000000, fromBlack));
            c.drawRect(0, 0, W, H, p);
        }

        if (logo == null) return;
        // intro: logo appears and grows slightly, caption follows
        float in = smooth(t / 1300f);
        float capIn = smooth((t - 600) / 1100f);
        float lw0 = 74 * u, lh0 = lw0 * logo.getHeight() / logo.getWidth();
        float scale0 = 0.9f + 0.1f * in;
        float cy0 = H * 0.40f;
        RectF big = new RectF(cx - lw0 * scale0 / 2, cy0 - lh0 * scale0 / 2,
                cx + lw0 * scale0 / 2, cy0 + lh0 * scale0 / 2);
        // morph: the logo flies into its place in the top bar
        RectF r = new RectF(
                big.left + (logoBox.left - big.left) * m,
                big.top + (logoBox.top - big.top) * m,
                big.right + (logoBox.right - big.right) * m,
                big.bottom + (logoBox.bottom - big.bottom) * m);
        bmpPaint.setAlpha((int) (255 * in));
        c.drawBitmap(logo, logoSrc, r, bmpPaint);
        bmpPaint.setAlpha(255);

        // caption under the logo
        float capAlpha = capIn * (1 - smooth(m * 2.2f));
        if (capAlpha > 0.01f) {
            float size = 7.2f * u;
            float y = cy0 + lh0 / 2 + 10 * u + (1 - capIn) * 3 * u;
            for (String line : SPLASH_TEXT) {
                text(c, line, cx, y, size, withAlpha(0xFFF2F3F5, capAlpha), regular, Paint.Align.CENTER);
                y += size * 1.3f;
            }
        }
    }

    /** Back button: close an overlay if one is open. */
    boolean closeOverlay() {
        if (menuOpen || aboutOpen) { menuOpen = false; aboutOpen = false; return true; }
        return false;
    }

    /** Called on the UI thread with each analysis frame (~43 per second). */
    void onPitch(float hz, float level) { onPitch(hz, level, 1f); }

    void onPitch(float hz, float level, float halfD) {
        long now = SystemClock.uptimeMillis();
        // a sharp rise in loudness = a new pluck: start the note tracking afresh
        boolean attack = level > 0.0004f && level > lastLevel * 1.8f;
        boolean rising = level > lastLevel * 1.15f;
        lastLevel = level;
        if (settle > 0 && rising) settle = 2;     // still in the pick transient
        if (attack) { recentCount = 0; lastMedian = -1; stableFrames = 0; candidate = -1; settle = 2; notePeak = 0; }
        if (level > notePeak) notePeak = level;
        reliable = level >= notePeak * 0.06f;
        if (now < ignoreUntil) hz = -1;
        if (hz <= 0) {
            pitchedRun = 0;
            if (live && centsCount > 4) {
                // the last frames before the sound fades are the least reliable:
                // hold the median of the earlier ones
                int n = centsCount - 3;
                float[] tmp = Arrays.copyOf(recentCents, n);
                Arrays.sort(tmp);
                targetCents = tmp[n / 2];
            }
            centsCount = 0;
            live = false;
            if (active && now - lastPitchAt > HOLD_MS) {
                active = false;
                recentCount = 0;
                lastMedian = -1;
                inTuneSince = -1;
                if (locked < 0) activeString = -1;
            }
            pushHistory(Float.NaN);
            return;
        }
        // a single isolated frame is ignored (protects against clicks and noise)
        pitchedRun++;
        if (!active && pitchedRun < 2) return;
        // the first frames after a pluck still contain the pick noise
        if (settle > 0) { settle--; return; }

        boolean noteChanged = lastMedian <= 0;      // first note or a new pluck
        hz = resolveOctave(hz, halfD);
        if (lastMedian > 0) {
            float c = cents(hz, lastMedian);
            if (Math.abs(c) > 80) {
                // a different note without a new pluck (resonance of other strings, overtones):
                // switch only if it keeps sounding for ~1 s
                if (candidate > 0 && Math.abs(cents(hz, candidate)) < 50) candCount++;
                else { candidate = hz; candCount = 1; }
                // early in a note (pick transient) switch quickly; an established note
                // is only abandoned after ~1 s
                if (candCount < (stableFrames < 10 ? 3 : 40)) return;
                noteChanged = true;
                recentCount = 0;
                stableFrames = 0;
                centsCount = 0;
            }
        }
        candidate = -1;
        candCount = 0;
        stableFrames++;
        if (recentCount == MEDIAN) {
            System.arraycopy(recentHz, 1, recentHz, 0, MEDIAN - 1);
            recentCount--;
        }
        recentHz[recentCount++] = hz;
        float[] tmp = Arrays.copyOf(recentHz, recentCount);
        Arrays.sort(tmp);
        float f = tmp[recentCount / 2];
        lastMedian = f;
        lastHz = f;
        lastPitchAt = now;
        live = true;

        Tuning t = tuning();
        int idx = locked;
        // keep the string being tuned; choose again only for a new note or if far off
        if (idx < 0 && activeString >= 0 && !noteChanged
                && Math.abs(cents(f, t.freq(activeString, a4))) < 250) {
            idx = activeString;
        }
        if (idx < 0) {
            idx = 0;
            float best = Float.MAX_VALUE;
            for (int i = 0; i < 6; i++) {
                float c = Math.abs(cents(f, t.freq(i, a4)));
                if (c < best) { best = c; idx = i; }
            }
        }
        if (idx != activeString) { inTuneSince = -1; outOfTuneSince = -1; inTuneSignalled = false; }
        activeString = idx;
        float c = cents(f, t.freq(idx, a4));
        if (active && !reliable && idx == activeString) {
            // weak tail of the note: the string still sounds, keep showing the last reliable value
            live = false;
            lastPitchAt = now;            // the marker stays while the string is heard
            pushHistory(Float.NaN);
            return;
        }
        if (!active) { shownCents = clamp(c, -60, 60); dispCents = c; }
        targetCents = c;
        active = true;
        pushHistory(c);
        if (centsCount == recentCents.length) {
            System.arraycopy(recentCents, 1, recentCents, 0, recentCents.length - 1);
            centsCount--;
        }
        recentCents[centsCount++] = c;

        float ac = Math.abs(c);
        if (ac <= 1.5f) {
            outOfTuneSince = -1;
            if (inTuneSince < 0) inTuneSince = now;
            if (!inTuneSignalled && now - inTuneSince > 350) {
                inTuneSignalled = true;
                tuned[idx] = true;
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                if (callbacks != null) callbacks.onInTune(soundOn);
                if (soundOn) ignoreUntil = now + 150;   // do not analyse our own signal
            }
        } else {
            inTuneSince = -1;
            if (ac > 4) inTuneSignalled = false;
            if (ac > 15) {
                if (outOfTuneSince < 0) outOfTuneSince = now;
                if (now - outOfTuneSince > 700) tuned[idx] = false;
            }
        }
    }

    /**
     * Pitch detectors sometimes report a note an octave too low or too high (weak fundamental,
     * strong overtones). A guitar tuner knows which notes are possible: if the reading is far
     * from every string but its octave lands right on one, use that octave.
     */
    private float resolveOctave(float hz, float halfD) {
        Tuning t = tuning();
        float d1 = nearestStringDistance(hz, t);
        if (locked >= 0) {
            // a string is fixed: take the octave that is closest to it
            float best = hz, bd = Math.abs(cents(hz, t.freq(locked, a4)));
            float[] alt = {hz * 2, hz / 2};
            for (float f : alt) {
                float dd = Math.abs(cents(f, t.freq(locked, a4)));
                if (dd < bd - 300) { bd = dd; best = f; }
            }
            return best;
        }
        if (d1 <= 120) return hz;
        float up = nearestStringDistance(hz * 2, t), down = nearestStringDistance(hz / 2, t);
        boolean downFits = down < 60, upFits = up < 60;
        if (downFits && upFits) {
            // e.g. 164.8 Hz: overtone of the 6th string or "octave too low" of the 1st?
            // if the sound is also periodic at half the period, the real note is higher
            return halfD < 0.35f ? hz * 2 : hz / 2;
        }
        if (downFits) return hz / 2;
        if (upFits) return hz * 2;
        return hz;
    }

    private float nearestStringDistance(float hz, Tuning t) {
        float best = Float.MAX_VALUE;
        for (int i = 0; i < 6; i++) best = Math.min(best, Math.abs(cents(hz, t.freq(i, a4))));
        return best;
    }

    // ================= helpers =================

    private static float cents(float f, float ref) {
        return (float) (1200 * Math.log(f / ref) / Math.log(2));
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private void pushHistory(float c) {
        System.arraycopy(history, 0, history, 1, history.length - 1);
        history[0] = c;
        if (historyCount < history.length) historyCount++;
    }

    private static int colorFor(float c) {
        int a = Math.round(Math.abs(c));
        if (a <= 1) return GREEN;
        if (a <= 10) return AMBER;
        return RED;
    }

    private static int withAlpha(int color, float a) {
        int al = (int) (clamp(a, 0, 1) * 255);
        return (color & 0x00FFFFFF) | (al << 24);
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Typeface tf, Paint.Align align) {
        tp.setTextSize(size);
        tp.setColor(color);
        tp.setTypeface(tf);
        tp.setTextAlign(align);
        float off = -(tp.ascent() + tp.descent()) / 2;
        c.drawText(s, x, y + off, tp);
    }

    private static boolean hit(float x, float y, float cx, float cy, float r) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    // ================= layout =================

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        W = w; H = h;
        u = Math.min(W / 100f, H / 170f);
        cx = W / 2f;

        layoutTop();

        scaleY = 42 * u;
        scaleHalf = 38 * u;
        meterBottom = H * 0.43f;
        traceTop = scaleY + 12 * u;
        traceBottom = meterBottom - 14 * u;

        hy0 = meterBottom + 2 * u;
        float s = (H - 11 * u - hy0) / (PH_NUT - PH_TOP);
        s = Math.min(s, 33 * u / PH_PEG_SPAN);
        if (hy0 + (PH_H - PH_TOP) * s < H) hy0 = H - (PH_H - PH_TOP) * s;
        photoScale = s;
        photoLeft = cx - PH_CX * s;
        photoTop = hy0 - PH_TOP * s;
        photoDst.set(photoLeft, photoTop, photoLeft + PH_W * s, photoTop + PH_H * s);
        nutY = photoTop + PH_NUT * s;
        btnR = 6.5f * u;
        for (int i = 0; i < 6; i++) {
            postX[i] = photoLeft + (PH_POST_X[i] + PH_LEAVE_DX[i]) * s;
            postY[i] = photoTop + PH_POST_Y[i] * s;
            pegX[i] = photoLeft + PH_PEG_X[i] * s;
            pegY[i] = photoTop + PH_PEG_Y[i] * s;
            nutX[i] = photoLeft + PH_NUT_X[i] * s;
            endX[i] = photoLeft + PH_END_X[i] * s;
            btnX[i] = i < 3 ? cx - 42 * u : cx + 42 * u;
            btnY[i] = postY[i];
        }
    }

    private void layoutTop() {
        float left = cx - 48 * u;
        float lh = 17 * u;
        float lw = logo != null ? lh * logo.getWidth() / logo.getHeight() : 23 * u;
        logoBox.set(left, 2 * u, left + lw, 2 * u + lh);
        float cy = 10.5f * u;
        exitR = 4.6f * u;
        exitX = cx + 48 * u - exitR;
        exitY = cy;
        soundX = exitX - 2 * exitR - 2 * u;
        tuningPill.set(logoBox.right + 2.5f * u, cy - 4.6f * u, soundX - exitR - 2 * u, cy + 4.6f * u);
        rowH = 8.8f * u;
        menuBox.set(tuningPill.left - 4 * u, tuningPill.bottom + 1.5f * u, exitX + exitR,
                tuningPill.bottom + 1.5f * u + rowH * Tuning.ALL.length + 2 * u);
    }

    // ================= drawing =================

    @Override
    protected void onDraw(Canvas c) {
        if (W == 0) return;
        c.drawColor(BG);
        float tgt = active ? clamp(targetCents, -60, 60) : 0;
        shownCents += (tgt - shownCents) * (active ? 0.22f : 0.08f);
        dispCents += (targetCents - dispCents) * 0.3f;
        menuAnim += ((menuOpen ? 1f : 0f) - menuAnim) * 0.3f;
        if (Math.abs(menuAnim - (menuOpen ? 1 : 0)) < 0.002f) menuAnim = menuOpen ? 1 : 0;

        drawPhoto(c);
        drawMeter(c);
        drawHeadstock(c);
        drawButtons(c);
        drawTopBar(c);
        if (menuAnim > 0.001f) drawMenu(c);
        if (aboutOpen) drawAbout(c);

        if (message != null) {
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xE6121417);
            c.drawRect(0, 0, W, H, p);
            text(c, message, cx, H * 0.45f, 4.2f * u, TEXT, medium, Paint.Align.CENTER);
            text(c, "Нажмите, чтобы разрешить", cx, H * 0.45f + 8 * u, 3.4f * u, ACCENT, regular, Paint.Align.CENTER);
        }
        if (splashActive()) drawSplash(c);
        postInvalidateOnAnimation();
    }

    private void drawChevron(Canvas c, float x, float y, float size, float openness, int color) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.5f * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(color);
        float dy = size * 0.5f * (1 - 2 * openness);
        Path ch = new Path();
        ch.moveTo(x - size, y - dy);
        ch.lineTo(x, y + dy);
        ch.lineTo(x + size, y - dy);
        c.drawPath(ch, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawTopBar(Canvas c) {
        if (logo != null && splashStart < 0) c.drawBitmap(logo, logoSrc, logoBox, bmpPaint);

        float r = tuningPill.height() / 2;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(menuOpen ? 0xFF323840 : BTN);
        c.drawRoundRect(tuningPill, r, r, p);
        Tuning t = tuning();
        // shrink the name if it does not fit next to the arrow
        float nameSize = 3.4f * u, room = tuningPill.width() - 4 * u - 8 * u;
        tp.setTypeface(medium);
        tp.setTextSize(nameSize);
        float wName = tp.measureText(t.name);
        if (wName > room) nameSize *= room / wName;
        text(c, t.name, tuningPill.left + 4 * u, tuningPill.centerY() - 1.6f * u, nameSize, TEXT, medium, Paint.Align.LEFT);
        text(c, t.spacedLabel(), tuningPill.left + 4 * u, tuningPill.centerY() + 2f * u, 2.7f * u, TEXT_DIM, regular, Paint.Align.LEFT);
        drawChevron(c, tuningPill.right - 4.5f * u, tuningPill.centerY(), 1.3f * u, menuAnim, TEXT_DIM);

        drawSoundButton(c);

        // exit button
        p.setColor(BTN);
        c.drawCircle(exitX, exitY, exitR, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.5f * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(TEXT_DIM);
        float k = 1.4f * u;
        c.drawLine(exitX - k, exitY - k, exitX + k, exitY + k, p);
        c.drawLine(exitX - k, exitY + k, exitX + k, exitY - k, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawSoundButton(Canvas c) {
        float x = soundX, y = exitY, r = exitR;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(BTN);
        c.drawCircle(x, y, r, p);
        int col = soundOn ? GREEN : TEXT_FAINT;
        p.setColor(col);
        float k = 0.9f * u;
        Path sp = new Path();                         // speaker
        sp.moveTo(x - 2.2f * k, y - 0.8f * k);
        sp.lineTo(x - 1.2f * k, y - 0.8f * k);
        sp.lineTo(x + 0.4f * k, y - 2.2f * k);
        sp.lineTo(x + 0.4f * k, y + 2.2f * k);
        sp.lineTo(x - 1.2f * k, y + 0.8f * k);
        sp.lineTo(x - 2.2f * k, y + 0.8f * k);
        sp.close();
        c.drawPath(sp, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.35f * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        if (soundOn) {
            c.drawArc(new RectF(x - 0.6f * k, y - 1.4f * k, x + 2.2f * k, y + 1.4f * k), -50, 100, false, p);
            c.drawArc(new RectF(x - 0.9f * k, y - 2.5f * k, x + 3.3f * k, y + 2.5f * k), -50, 100, false, p);
        } else {
            c.drawLine(x + 1.4f * k, y - 1.1f * k, x + 3.4f * k, y + 1.1f * k, p);
            c.drawLine(x + 1.4f * k, y + 1.1f * k, x + 3.4f * k, y - 1.1f * k, p);
        }
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawMenu(Canvas c) {
        // dim everything below the top bar
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(withAlpha(0xFF000000, 0.55f * menuAnim));
        c.drawRect(0, tuningPill.bottom + u, W, H, p);

        float fullH = menuBox.height();
        float hNow = fullH * menuAnim;
        RectF box = new RectF(menuBox.left, menuBox.top, menuBox.right, menuBox.top + hNow);
        c.save();
        c.clipRect(box.left - u, box.top - u, box.right + u, box.bottom + u);
        p.setColor(PANEL);
        c.drawRoundRect(new RectF(menuBox.left, menuBox.top, menuBox.right, menuBox.bottom), 3 * u, 3 * u, p);
        for (int i = 0; i < Tuning.ALL.length; i++) {
            Tuning t = Tuning.ALL[i];
            float top = menuBox.top + u + i * rowH;
            float cyRow = top + rowH / 2;
            boolean sel = i == tuningIdx;
            if (sel) {
                p.setColor(withAlpha(ACCENT, 0.16f));
                c.drawRoundRect(new RectF(menuBox.left + u, top + 0.4f * u, menuBox.right - u, top + rowH - 0.4f * u), 2 * u, 2 * u, p);
            } else if (i > 0) {
                p.setColor(0xFF2E333A);
                c.drawRect(menuBox.left + 4 * u, top, menuBox.right - 4 * u, top + Math.max(1, 0.12f * u), p);
            }
            text(c, t.name, menuBox.left + 5 * u, cyRow, 3.5f * u, sel ? ACCENT : TEXT, medium, Paint.Align.LEFT);
            text(c, t.spacedLabel(), menuBox.right - 4.5f * u, cyRow, 3.1f * u, sel ? ACCENT : TEXT_DIM, regular, Paint.Align.RIGHT);
        }
        c.restore();
    }

    private void drawAbout(Canvas c) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xF20E1013);
        c.drawRect(0, 0, W, H, p);
        float y = H * 0.12f;
        if (logo != null) {
            float lw = 70 * u, lh = lw * logo.getHeight() / logo.getWidth();
            c.drawBitmap(logo, logoSrc, new RectF(cx - lw / 2, y, cx + lw / 2, y + lh), bmpPaint);
            y += lh + 6 * u;
        }
        text(c, "Версия " + VERSION, cx, y, 3.4f * u, TEXT_DIM, regular, Paint.Align.CENTER);
        y += 10 * u;
        // paragraphs; the last one (credits for the sounds) is shown dimmer
        String[] paras = {
                "Электронный тюнер для настройки акустических и электрогитар. "
                        + "Работает без подключения к сети.",
                "Простой и легкий в использовании тюнер для новичков и гитаристов любого уровня.",
                "2026 © ARTEZ WEB Custom",
        };
        float size = 3.4f * u, maxW = 86 * u;
        for (int pi = 0; pi < paras.length; pi++) {
            for (String line : wrap(paras[pi], size, maxW)) {
                text(c, line, cx, y, size, TEXT, regular, Paint.Align.CENTER);
                y += 5.2f * u;
            }
            y += 3.2f * u;
        }
        // credits for the reference sounds, fixed line breaks
        String[] credits = {
                "Guitar samples:",
                "ARTEZ WEB Custom",
                "University of Iowa",
                "N. P. Brosowsky –",
                "(tonejs-instruments) | CC BY 3.0",
        };
        y += 1.5f * u;
        for (int i = 0; i < credits.length; i++) {
            text(c, credits[i], cx, y, 3.4f * u, TEXT_DIM, medium, Paint.Align.CENTER);
            y += (i == 0 ? 6.0f : 5.0f) * u;
        }
        text(c, "Нажмите, чтобы закрыть", cx, H - 8 * u, 3.2f * u, TEXT_FAINT, regular, Paint.Align.CENTER);
    }

    /** Splits text into lines that fit maxW at the given text size. */
    private java.util.List<String> wrap(String textStr, float size, float maxW) {
        tp.setTextSize(size);
        tp.setTypeface(regular);
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String w : textStr.split(" ")) {
            String test = line.length() == 0 ? w : line + " " + w;
            if (tp.measureText(test) > maxW && line.length() > 0) {
                out.add(line.toString());
                line = new StringBuilder(w);
            } else {
                line = new StringBuilder(test);
            }
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private float xForCents(float cents) {
        return cx + clamp(cents, -50, 50) / 50f * scaleHalf;
    }

    private void drawMeter(Canvas c) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1, 0.15f * u));
        p.setColor(GRID);
        float step = 5 * u;
        float gridTop = 22 * u;
        float gridEnd = Math.max(photoTop, meterBottom - 22 * u);
        for (float x = cx % step; x < W; x += step) c.drawLine(x, gridTop, x, gridEnd, p);
        for (float y = gridTop; y < gridEnd; y += step) c.drawLine(0, y, W, y, p);
        p.setStyle(Paint.Style.FILL);

        // exact zone (±1 cent)
        p.setColor(withAlpha(GREEN, 0.14f));
        c.drawRect(xForCents(-1) - 0.3f * u, scaleY, xForCents(1) + 0.3f * u, traceBottom, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.25f * u);
        p.setColor(0xFF3B424A);
        c.drawLine(cx, scaleY, cx, traceBottom, p);
        // scale line with ticks every 10 cents
        p.setStrokeWidth(0.2f * u);
        p.setColor(0xFF353B43);
        c.drawLine(cx - scaleHalf, scaleY, cx + scaleHalf, scaleY, p);
        for (int ct = -50; ct <= 50; ct += 10) {
            float x = xForCents(ct);
            float len = ct == 0 ? 4.4f * u : (ct % 50 == 0 ? 3.4f * u : 2.2f * u);
            p.setColor(ct == 0 ? TEXT : TEXT_DIM);
            p.setStrokeWidth((ct == 0 ? 0.45f : 0.28f) * u);
            c.drawLine(x, scaleY - len / 2, x, scaleY + len / 2, p);
        }
        text(c, "♭", cx - scaleHalf - 5.5f * u, scaleY, 6f * u, ACCENT, regular, Paint.Align.CENTER);
        text(c, "♯", cx + scaleHalf + 5.5f * u, scaleY, 6f * u, ORANGE, regular, Paint.Align.CENTER);

        float dy = (traceBottom - traceTop) / (history.length - 1);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(0.55f * u);
        for (int i = 0; i + 1 < historyCount; i++) {
            float a = history[i], b = history[i + 1];
            if (Float.isNaN(a) || Float.isNaN(b)) continue;
            float alpha = 1f - (float) i / history.length;
            p.setColor(withAlpha(colorFor(a), alpha * 0.9f));
            c.drawLine(xForCents(a), traceTop + i * dy, xForCents(b), traceTop + (i + 1) * dy, p);
        }
        p.setStrokeCap(Paint.Cap.BUTT);

        // marker: dark inside, coloured ring, live deviation inside, note name above
        float bx = active ? xForCents(shownCents) : cx;
        float br = 8f * u;
        int n = Math.round(Math.abs(dispCents));
        boolean exact = active && n <= 1;
        int col = active ? colorFor(dispCents) : TEXT;
        float fade = active && !live ? 0.7f : 1f;
        p.setStyle(Paint.Style.FILL);
        if (active && live) {
            p.setColor(withAlpha(col, exact ? 0.30f : 0.16f));
            c.drawCircle(bx, scaleY, br * (exact ? 1.55f : 1.35f), p);
        }
        p.setColor(0xFF111316);
        c.drawCircle(bx, scaleY, br, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth((active ? 0.85f : 0.6f) * u);
        p.setColor(withAlpha(col, fade));
        c.drawCircle(bx, scaleY, br, p);
        p.setStyle(Paint.Style.FILL);
        Path tri = new Path();
        tri.moveTo(bx - 1.6f * u, scaleY + br * 0.92f);
        tri.lineTo(bx + 1.6f * u, scaleY + br * 0.92f);
        tri.lineTo(bx, scaleY + br + 2.4f * u);
        tri.close();
        c.drawPath(tri, p);

        if (active) {
            String mark;
            float size;
            if (exact) { mark = "!"; size = 8.5f * u; }
            else {
                String num = n > 99 ? "99+" : String.valueOf(n);
                mark = dispCents < 0 ? "♭" + num : num + "♯";
                size = (mark.length() > 3 ? 4.4f : 5.4f) * u;
            }
            text(c, mark, bx, scaleY, size, withAlpha(col, fade), medium, Paint.Align.CENTER);
        }
        Tuning t = tuning();
        int s = active ? activeString : locked;
        if (s >= 0) {
            text(c, t.notes[s], bx, scaleY - br - 4.2f * u, 5.2f * u, active ? withAlpha(col, fade) : TEXT, medium, Paint.Align.CENTER);
        }

        if (active) {
            String hint;
            if (exact) hint = "ОК";
            else if (dispCents < 0) hint = "Подтяните струну ↑";
            else hint = "Ослабьте струну ↓";
            text(c, hint, cx, meterBottom - 9 * u, 4.6f * u, withAlpha(col, fade), medium, Paint.Align.CENTER);
            String hz = String.format(java.util.Locale.US, "%.1f Гц", lastHz);
            int cr = Math.round(dispCents);
            String ct = (cr > 0 ? "+" : "") + cr;
            text(c, hz, cx - 4 * u, meterBottom - 2.5f * u, 3.3f * u, TEXT_DIM, regular, Paint.Align.RIGHT);
            text(c, ct, cx + 4 * u, meterBottom - 2.5f * u, 3.3f * u, TEXT_DIM, regular, Paint.Align.LEFT);
        }
    }

    private int highlighted() {
        if (active) return activeString;
        return locked;
    }

    private void drawPhoto(Canvas c) {
        float fadeTop = Math.max(photoTop, meterBottom - 22 * u);
        float fadeEnd = hy0 + 1 * u;
        if (photo != null) {
            c.save();
            c.clipRect(0, fadeTop, W, H);
            c.drawBitmap(photo, photoSrc, photoDst, bmpPaint);
            c.restore();
        }
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, fadeTop, 0, fadeEnd, BG, withAlpha(BG, 0), Shader.TileMode.CLAMP));
        c.drawRect(0, fadeTop, W, fadeEnd, p);
        p.setShader(null);
    }

    private void drawHeadstock(Canvas c) {
        float bottomY = photoTop + PH_H * photoScale;
        int hl = highlighted();
        if (hl < 0) return;
        int col = active ? colorFor(targetCents) : ACCENT;
        float[] widths = {0.62f, 0.54f, 0.46f, 0.38f, 0.30f, 0.26f};
        float wob = live ? (float) Math.sin(SystemClock.uptimeMillis() / 18.0) * 0.3f * u : 0;
        float bend = Math.min(bottomY, H);
        float endXi = nutX[hl] + (endX[hl] - nutX[hl]) * (bend - nutY) / (bottomY - nutY);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(widths[hl] * u * 5f);
        p.setColor(withAlpha(col, 0.20f));
        c.drawLine(postX[hl], postY[hl], nutX[hl], nutY, p);
        c.drawLine(nutX[hl], nutY, endXi + wob, bend, p);
        p.setStrokeWidth(Math.max(1.5f, widths[hl] * u * 1.3f));
        p.setColor(col);
        c.drawLine(postX[hl], postY[hl], nutX[hl], nutY, p);
        c.drawLine(nutX[hl], nutY, endXi + wob, bend, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStrokeWidth(0.5f * u);
        p.setColor(withAlpha(col, 0.9f));
        float postCx = postX[hl] - PH_LEAVE_DX[hl] * photoScale;
        c.drawCircle(postCx, postY[hl], 4.2f * u, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawButtons(Canvas c) {
        Tuning t = tuning();
        int hl = highlighted();
        for (int i = 0; i < 6; i++) {
            float x = btnX[i], y = btnY[i];
            boolean h = i == hl;
            int fill = BTN, txt = TEXT;
            if (h) { fill = active ? colorFor(targetCents) : ACCENT; txt = 0xFF101316; }
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(fill);
            c.drawCircle(x, y, btnR, p);
            if (h) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(0.5f * u);
                p.setColor(withAlpha(fill, 0.5f));
                c.drawCircle(x, y, btnR + 1.3f * u, p);
                p.setStyle(Paint.Style.FILL);
            }
            text(c, t.notes[i], x, y - 0.3f * u, 4.8f * u, txt, medium, Paint.Align.CENTER);
            // string number: 1 = thinnest, 6 = thickest
            text(c, String.valueOf(6 - i), x, y + btnR + 3f * u, 2.6f * u, TEXT_FAINT, regular, Paint.Align.CENTER);

            float bxb = x + btnR * 0.72f, byb = y - btnR * 0.72f, rb = 2.1f * u;
            if (i == locked) drawLockBadge(c, x - btnR * 0.72f, byb, rb);
            if (tuned[i]) drawCheckBadge(c, bxb, byb, rb);
        }
    }

    private void drawCheckBadge(Canvas c, float x, float y, float r) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(GREEN);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.45f * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xFF0F2A1B);
        Path ck = new Path();
        ck.moveTo(x - r * 0.45f, y + r * 0.02f);
        ck.lineTo(x - r * 0.1f, y + r * 0.38f);
        ck.lineTo(x + r * 0.48f, y - r * 0.32f);
        c.drawPath(ck, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawLockBadge(Canvas c, float x, float y, float r) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(ACCENT);
        c.drawCircle(x, y, r, p);
        p.setColor(0xFF0B1A2A);
        c.drawRect(x - r * 0.42f, y - r * 0.05f, x + r * 0.42f, y + r * 0.48f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(0.3f * u);
        c.drawArc(new RectF(x - r * 0.28f, y - r * 0.5f, x + r * 0.28f, y + r * 0.1f), 180, 180, false, p);
        p.setStyle(Paint.Style.FILL);
    }

    // ================= touch =================

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
        if (e.getAction() != MotionEvent.ACTION_UP) return true;
        float x = e.getX(), y = e.getY();
        if (splashActive()) return true;          // splash: app not ready yet
        if (message != null) { callbacks.onRequestMic(); return true; }
        if (aboutOpen) { aboutOpen = false; return true; }

        if (hit(x, y, exitX, exitY, exitR + 2 * u)) {
            callbacks.onExit();
            return true;
        }
        if (hit(x, y, soundX, exitY, exitR + 1.2f * u)) {
            soundOn = !soundOn;
            click();
            return true;
        }
        RectF tr = new RectF(tuningPill); tr.inset(-u, -2 * u);
        if (tr.contains(x, y)) {
            menuOpen = !menuOpen;
            click();
            return true;
        }
        if (menuOpen) {
            if (menuBox.contains(x, y)) {
                int i = (int) ((y - menuBox.top - u) / rowH);
                if (i >= 0 && i < Tuning.ALL.length) {
                    if (i != tuningIdx) {
                        tuningIdx = i;
                        Arrays.fill(tuned, false);
                        resetDetection();
                    }
                    click();
                }
            }
            menuOpen = false;
            return true;
        }
        RectF lb = new RectF(logoBox); lb.inset(-u, -u);
        if (lb.contains(x, y)) {
            aboutOpen = true;
            click();
            return true;
        }
        if (SystemClock.uptimeMillis() < stringsBlockedUntil) return true;   // melody is playing
        for (int i = 0; i < 6; i++) {
            if (hit(x, y, btnX[i], btnY[i], btnR * 1.5f)
                    || hit(x, y, pegX[i], pegY[i], 6 * u)
                    || hit(x, y, postX[i] - PH_LEAVE_DX[i] * photoScale, postY[i], 5 * u)) {
                click();
                if (locked == i) {
                    // second tap: back to automatic detection
                    locked = -1;
                    resetDetection();
                    return true;
                }
                locked = i;
                resetDetection();
                activeString = i;
                Tuning t = tuning();
                ignoreUntil = SystemClock.uptimeMillis() + TonePlayer.DURATION_MS + 250;
                callbacks.onPlayString(t.midi[i], t.freq(i, a4));
                return true;
            }
        }
        return true;
    }

    private void click() {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private void resetDetection() {
        active = false;
        live = false;
        recentCount = 0;
        lastMedian = -1;
        pitchedRun = 0;
        inTuneSince = -1;
        outOfTuneSince = -1;
        activeString = locked;
        stableFrames = 0;
        candidate = -1;
        settle = 0;
        centsCount = 0;
        Arrays.fill(history, Float.NaN);
    }
}
