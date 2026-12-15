package app.struna.tuner;

/**
 * Audio analysis without Android dependencies: band-pass filtering,
 * adaptive noise gate and YIN pitch detection on a sliding window.
 */
final class PitchCore {
    static final int WINDOW = 4096;
    static final int HOP = 1024;

    private final Yin yin;
    private final Biquad highPass, highPass2, lowPass;
    private final float[] win = new float[WINDOW];
    private final float[] work = new float[WINDOW];
    private float noise = 0.0002f;   // level of frames that contain no pitch
    private volatile float hint = -1; // note currently being tuned (from the UI)
    private float prevRms;
    private int hintPause;            // frames to ignore the hint after a new pluck
    private float lastRms;
    private int filled;

    PitchCore(int sampleRate) {
        yin = new Yin(sampleRate);
        // 4th-order Butterworth high-pass at 60 Hz: suppresses 50 Hz mains hum, keeps low C/D/E
        highPass = Biquad.highPass(sampleRate, 60, 0.5412);
        highPass2 = Biquad.highPass(sampleRate, 60, 1.3066);
        lowPass = Biquad.lowPass(sampleRate, 1400, 0.707);   // keeps fundamentals, tames noise/overtones
    }

    float lastRms() { return lastRms; }

    /** Periodicity at half the reported period (low = the note may really be an octave higher). */
    float lastHalfD() { return yin.halfD(); }

    /** The UI tells us which note it is following; -1 = none. */
    void setHint(float hz) { hint = hz; }

    /** Feed HOP samples in [-1, 1]. Returns frequency in Hz or -1. */
    float process(float[] chunk) {
        System.arraycopy(win, HOP, win, 0, WINDOW - HOP);
        for (int i = 0; i < HOP; i++) {
            win[WINDOW - HOP + i] = lowPass.next(highPass2.next(highPass.next(chunk[i])));
        }
        if (filled < WINDOW) filled += HOP;
        if (filled < WINDOW) return -1;

        double mean = 0;
        for (int i = 0; i < WINDOW; i++) mean += win[i];
        mean /= WINDOW;
        double sq = 0;
        for (int i = 0; i < WINDOW; i++) {
            float v = (float) (win[i] - mean);
            work[i] = v;
            sq += v * v;
        }
        float rms = (float) Math.sqrt(sq / WINDOW);
        lastRms = rms;
        if (rms > 0.0004f && rms > prevRms * 1.8f) hintPause = 6;   // new pluck
        prevRms = rms;
        if (hintPause > 0) hintPause--;

        if (rms < 0.00012f) {                    // (near) digital silence
            if (rms < noise) noise = Math.max(rms, 0.00002f);
            return -1;
        }

        // normalise level (software gain) so quiet strings are analysed like loud ones
        float g = 0.25f / Math.max(rms, 1e-6f);
        for (int i = 0; i < WINDOW; i++) work[i] *= g;
        float hz = yin.detect(work, WINDOW);
        // keep following the string being tuned while it is still audible,
        // even if another string (resonance, neighbour) is louder
        float h = hint;
        boolean tracked = false;
        if (h > 0 && hintPause == 0) {
            float tr = yin.trackNear(h);
            if (tr > 0 && (hz <= 0 || Math.abs(1200 * Math.log(hz / tr) / Math.log(2)) > 30)) {
                hz = tr;
                tracked = true;
            }
        }

        if (hz <= 0) {
            // no pitch in this frame: it tells us how loud the background is.
            // Minimum tracking: falls at once, rises slowly (~3 s), so a fading string
            // whose frames are temporarily unclear cannot push the gate up
            if (rms < noise) noise = rms;
            else noise += (rms - noise) * 0.008f;
            return -1;
        }
        // pitched frame: accept it unless it is barely above the background
        // a NEW note (nothing being followed) must stand clearly above the background (~11 dB),
        // so touching a string or rustle between plucks does not produce a random note;
        // a note that is already being followed may fade much lower
        float factor = h > 0 ? (tracked ? 2.0f : 1.4f) : 3.5f;
        float gate = Math.min(0.004f, Math.max(h > 0 ? 0.00012f : 0.0002f, noise * factor));
        return rms >= gate ? hz : -1;
    }

    /** RBJ biquad filter. */
    static final class Biquad {
        private final double b0, b1, b2, a1, a2;
        private double x1, x2, y1, y2;

        private Biquad(double b0, double b1, double b2, double a0, double a1, double a2) {
            this.b0 = b0 / a0; this.b1 = b1 / a0; this.b2 = b2 / a0;
            this.a1 = a1 / a0; this.a2 = a2 / a0;
        }

        static Biquad highPass(int sr, double f, double q) {
            double w = 2 * Math.PI * f / sr, c = Math.cos(w), al = Math.sin(w) / (2 * q);
            return new Biquad((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al);
        }

        static Biquad lowPass(int sr, double f, double q) {
            double w = 2 * Math.PI * f / sr, c = Math.cos(w), al = Math.sin(w) / (2 * q);
            return new Biquad((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al);
        }

        float next(float x) {
            double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1; x1 = x; y2 = y1; y1 = y;
            return (float) y;
        }
    }
}
