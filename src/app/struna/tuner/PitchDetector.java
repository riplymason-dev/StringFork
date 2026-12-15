package app.struna.tuner;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;

/** Reads the microphone on a background thread and reports detected pitch. */
final class PitchDetector implements Runnable {

    interface Listener {
        /** hz <= 0 means silence / no clear pitch. Called on the audio thread. */
        void onPitch(float hz, float level, float halfD);
        void onError(String message);
    }

    static final int SAMPLE_RATE = 44100;

    private final Listener listener;
    private final boolean unprocessedSupported;
    private volatile boolean running;
    private volatile float hint = -1;
    private Thread thread;

    PitchDetector(Context ctx, Listener listener) {
        this.listener = listener;
        boolean un = false;
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                un = "true".equals(am.getProperty("android.media.property.SUPPORT_AUDIO_SOURCE_UNPROCESSED"));
            } catch (Throwable ignored) { }
        }
        unprocessedSupported = un;
    }

    void setHint(float hz) { hint = hz; }

    void start() {
        if (running) return;
        running = true;
        thread = new Thread(this, "pitch");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    void stop() {
        running = false;
        if (thread != null) {
            try { thread.join(500); } catch (InterruptedException ignored) { }
            thread = null;
        }
    }

    private AudioRecord open(int source, int bufBytes) {
        try {
            AudioRecord r = new AudioRecord(source, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) return r;
            r.release();
        } catch (Exception ignored) { }
        return null;
    }

    /** Turn off voice processing that suppresses sustained tones; keep/enable gain control. */
    private static void tuneEffects(int session) {
        try {
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor ns = NoiseSuppressor.create(session);
                if (ns != null) ns.setEnabled(false);
            }
        } catch (Throwable ignored) { }
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler aec = AcousticEchoCanceler.create(session);
                if (aec != null) aec.setEnabled(false);
            }
        } catch (Throwable ignored) { }
        try {
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl agc = AutomaticGainControl.create(session);
                if (agc != null) agc.setEnabled(true);
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void run() {
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(minBuf, PitchCore.WINDOW * 4);
        // VOICE_RECOGNITION: by the Android compatibility rules (CDD 5.4.2) noise reduction and
        // automatic gain control must be OFF, response flat ±3 dB 100–4000 Hz, and sensitivity
        // ~18 dB higher than UNPROCESSED (90 dB SPL -> RMS 2500 vs 94 dB SPL -> RMS 520).
        // This is the same on every certified phone. Fallbacks: MIC (effects off), UNPROCESSED.
        AudioRecord rec = open(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufBytes);
        if (rec == null) rec = open(MediaRecorder.AudioSource.MIC, bufBytes);
        if (rec == null && unprocessedSupported) rec = open(9 /* UNPROCESSED */, bufBytes);
        if (rec == null) rec = open(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufBytes);
        if (rec == null) rec = open(MediaRecorder.AudioSource.DEFAULT, bufBytes);
        if (rec == null) {
            listener.onError("Не удалось открыть микрофон");
            running = false;
            return;
        }
        tuneEffects(rec.getAudioSessionId());
        PitchCore core = new PitchCore(SAMPLE_RATE);
        short[] chunk = new short[PitchCore.HOP];
        float[] f = new float[PitchCore.HOP];
        try {
            rec.startRecording();
            while (running) {
                int got = 0;
                while (got < chunk.length && running) {
                    int r = rec.read(chunk, got, chunk.length - got);
                    if (r < 0) { listener.onError("Ошибка чтения микрофона"); running = false; break; }
                    got += r;
                }
                if (!running) break;
                for (int i = 0; i < chunk.length; i++) f[i] = chunk[i] / 32768f;
                core.setHint(hint);
                float hz = core.process(f);
                listener.onPitch(hz, core.lastRms(), core.lastHalfD());
            }
        } finally {
            try { rec.stop(); } catch (Exception ignored) { }
            rec.release();
        }
    }
}
