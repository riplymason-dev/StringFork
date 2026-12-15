package app.struna.tuner;

/** Pitch detection with the YIN algorithm (de Cheveigné & Kawahara, 2002). */
final class Yin {
    private final int sampleRate;
    private final int minTau;
    private final int maxTau;
    private final float[] d;
    private final double[] raw;
    private final float threshold;
    private float halfD = 1f;

    Yin(int sampleRate) {
        this.sampleRate = sampleRate;
        this.maxTau = sampleRate / 60;     // lowest detectable ~60 Hz
        this.minTau = sampleRate / 1200;   // highest detectable ~1200 Hz
        this.d = new float[maxTau + 2];
        this.raw = new double[maxTau + 2];
        this.threshold = 0.20f;
    }

    /**
     * After {@link #detect}: look for the period of a known note (the string being tuned)
     * within ±1 semitone. Returns its refined frequency if that note is still clearly
     * present (even when another note is louder), otherwise -1.
     */
    float trackNear(float hz) {
        if (hz <= 0) return -1;
        int lo = Math.max(minTau, (int) (sampleRate / (hz * 1.06f)));
        int hi = Math.min(maxTau - 1, (int) (sampleRate / (hz / 1.06f)) + 1);
        if (hi <= lo + 1) return -1;
        int best = lo;
        for (int t = lo + 1; t <= hi; t++) if (d[t] < d[best]) best = t;
        if (best <= lo || best >= hi || d[best] > 0.30f) return -1;
        // guard: if the signal is just as periodic at half this period, the hint is an
        // octave too low (a periodic signal repeats at 2T too) - do not lock onto it
        int half = best / 2;
        if (half - 2 >= minTau) {
            float m = Float.MAX_VALUE;
            for (int t = half - 2; t <= half + 2; t++) if (d[t] < m) m = d[t];
            if (m < Math.max(0.2f, d[best] + 0.08f)) return -1;
        }
        computeHalf(best);
        double x0 = raw[best - 1], x1 = raw[best], x2 = raw[best + 1];
        double den = x0 + x2 - 2 * x1;
        double sh = den > 0 ? 0.5 * (x0 - x2) / den : 0;
        if (sh > 1) sh = 1; else if (sh < -1) sh = -1;
        return (float) (sampleRate / (best + sh));
    }

    /** How periodic the last result is at HALF its period (0 = perfectly, 1 = not at all). */
    float halfD() { return halfD; }

    private void computeHalf(int tau) {
        int half = tau / 2;
        halfD = 1f;
        if (half - 2 < minTau) return;
        for (int t = half - 2; t <= half + 2; t++) if (d[t] < halfD) halfD = d[t];
    }

    /** @return frequency in Hz, or -1 if no clear pitch. Input must be DC-free. */
    float detect(float[] x, int n) {
        int w = n - maxTau - 1;
        if (w <= 0) return -1;
        d[0] = 1f;
        double running = 0;
        for (int tau = 1; tau <= maxTau; tau++) {
            double s = 0;
            for (int j = 0; j < w; j++) {
                float df = x[j] - x[j + tau];
                s += df * df;
            }
            raw[tau] = s;
            running += s;
            d[tau] = running == 0 ? 1f : (float) (s * tau / running);
        }
        int tauEst = -1;
        for (int tau = minTau; tau < maxTau; tau++) {
            if (d[tau] < threshold) {
                while (tau + 1 < maxTau && d[tau + 1] < d[tau]) tau++;
                tauEst = tau;
                break;
            }
        }
        if (tauEst < 0) {
            // no clear dip under the threshold: accept the best dip if it is reasonably periodic
            float gmin = Float.MAX_VALUE;
            for (int tau = minTau; tau < maxTau; tau++) if (d[tau] < gmin) gmin = d[tau];
            if (gmin > 0.45f) return -1;
            // take the first acceptable dip, not the deepest one: with two strings sounding
            // the deepest dip is often their common "ghost" period far below both notes
            float th2 = Math.max(gmin + 0.06f, 0.38f);
            for (int tau = minTau; tau < maxTau; tau++) {
                if (d[tau] < th2) {
                    while (tau + 1 < maxTau && d[tau + 1] < d[tau]) tau++;
                    tauEst = tau;
                    break;
                }
            }
        }
        if (tauEst < 1) return -1;
        if (tauEst + 1 > maxTau) return -1;
        computeHalf(tauEst);
        // refine on the raw difference function (less biased than the normalised one)
        double x0 = raw[tauEst - 1], x1 = raw[tauEst], x2 = raw[tauEst + 1];
        double denom = x0 + x2 - 2 * x1;
        double shift = denom > 0 ? 0.5 * (x0 - x2) / denom : 0;
        if (shift > 1) shift = 1; else if (shift < -1) shift = -1;
        float better = (float) (tauEst + shift);
        return sampleRate / better;
    }
}
