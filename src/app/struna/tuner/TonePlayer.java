package app.struna.tuner;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;

/**
 * Plays reference notes recorded from a real acoustic guitar (res/raw/n{midi}.pcm,
 * 22.05 kHz mono 16-bit, pre-tuned to A4 = 440 Hz). Falls back to synthesis if missing.
 */
final class TonePlayer {
    static final int DURATION_MS = 2500;
    private static final int SR = 22050;
    private final Context ctx;
    private final HashMap<Integer, short[]> cache = new HashMap<>();
    private AudioTrack current;

    TonePlayer(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    synchronized void play(int midi, float hz) {
        stopCurrent();
        short[] pcm = load(midi);
        if (pcm == null) pcm = synth(hz);
        try {
            AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, SR,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    pcm.length * 2, AudioTrack.MODE_STATIC);
            track.write(pcm, 0, pcm.length);
            track.play();
            current = track;
        } catch (Exception ignored) { }
    }

    /** Short soft "ding" for the exact-tune moment. */
    void beep() {
        int n = SR * 22 / 100;
        short[] pcm = new short[n];
        for (int i = 0; i < n; i++) {
            double t = (double) i / SR;
            double env = Math.min(1, t / 0.004) * Math.exp(-t * 18);
            double s = Math.sin(2 * Math.PI * 1760 * t) + 0.35 * Math.sin(2 * Math.PI * 2637 * t);
            pcm[i] = (short) (s / 1.35 * env * 0.32 * 32767);
        }
        try {
            final AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, SR,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    n * 2, AudioTrack.MODE_STATIC);
            track.write(pcm, 0, n);
            track.play();
            new Thread(new Runnable() {
                @Override public void run() {
                    try { Thread.sleep(400); } catch (InterruptedException ignored) { }
                    track.release();
                }
            }).start();
        } catch (Exception ignored) { }
    }

    synchronized void stopCurrent() {
        if (current != null) {
            try { current.stop(); } catch (Exception ignored) { }
            current.release();
            current = null;
        }
    }

    private short[] load(int midi) {
        short[] cached = cache.get(midi);
        if (cached != null) return cached;
        int id = ctx.getResources().getIdentifier("n" + midi, "raw", ctx.getPackageName());
        if (id == 0) return null;
        try {
            InputStream in = ctx.getResources().openRawResource(id);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            in.close();
            byte[] b = bo.toByteArray();
            int n = Math.min(b.length / 2, SR * DURATION_MS / 1000);
            short[] pcm = new short[n];
            int fade = SR * 3 / 10;
            for (int i = 0; i < n; i++) {
                int v = (short) ((b[2 * i] & 0xFF) | (b[2 * i + 1] << 8));
                if (i > n - fade) v = v * (n - i) / fade;
                pcm[i] = (short) v;
            }
            cache.put(midi, pcm);
            return pcm;
        } catch (Exception e) {
            return null;
        }
    }

    private static short[] synth(float freq) {
        int n = SR * DURATION_MS / 1000;
        short[] pcm = new short[n];
        double[] amps = {1.0, 0.55, 0.35, 0.22, 0.14, 0.09};
        for (int i = 0; i < n; i++) {
            double t = (double) i / SR, s = 0;
            for (int h = 0; h < amps.length; h++)
                s += amps[h] * Math.exp(-t * (1.6 + h * 0.9)) * Math.sin(2 * Math.PI * freq * (h + 1) * t);
            pcm[i] = (short) (s / 2.4 * Math.min(1, t / 0.006) * 0.85 * 32767);
        }
        return pcm;
    }
}
