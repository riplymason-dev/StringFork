package app.struna.tuner;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Window;

public class MainActivity extends Activity implements TunerView.Callbacks, PitchDetector.Listener {

    private static final int REQ_MIC = 1;
    private TunerView view;
    private PitchDetector detector;
    private TonePlayer tone;
    private boolean askedOnce;
    private boolean permanentlyDenied;
    private MediaPlayer melody;
    private Runnable melodyStarter;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final long MELODY_DELAY_MS = 500;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        // no FLAG_KEEP_SCREEN_ON: the screen sleeps according to the phone's settings
        w.setStatusBarColor(0xFF17191D);
        w.setNavigationBarColor(0xFF17191D);
        view = new TunerView(this, this);
        view.restore(getPreferences(MODE_PRIVATE).getInt("tuning", 0),
                getPreferences(MODE_PRIVATE).getBoolean("sound", true));
        try {
            view.setPhoto(BitmapFactory.decodeResource(getResources(), R.drawable.headstock));
            view.setLogo(BitmapFactory.decodeResource(getResources(), R.drawable.logo));
        } catch (Throwable ignored) { }
        setContentView(view);
        tone = new TonePlayer(this);
        detector = new PitchDetector(this, this);
        if (state == null) playStartupMelody();   // every new launch of the app
    }

    /** Plays res/raw/startup.* once at launch, if the file is present. */
    private void playStartupMelody() {
        int id = getResources().getIdentifier("startup", "raw", getPackageName());
        MediaPlayer mp = null;
        try {
            if (id != 0) mp = MediaPlayer.create(this, id);
        } catch (Exception ignored) { }
        if (mp == null) {                 // no melody: still show the splash briefly
            view.startSplash(2000, MELODY_DELAY_MS);
            return;
        }
        melody = mp;
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(MediaPlayer m) {
                m.release();
                melody = null;
            }
        });
        // 0.5 s of black screen, then the melody and the splash; the app is ready 0.5 s after
        // the melody ends, the microphone and the buttons are ignored until then
        view.startSplash(mp.getDuration(), MELODY_DELAY_MS);
        final MediaPlayer player = mp;
        melodyStarter = new Runnable() {
            @Override public void run() {
                melodyStarter = null;
                try { player.start(); } catch (Exception e) { view.endSplash(); }
            }
        };
        handler.postDelayed(melodyStarter, MELODY_DELAY_MS);
    }

    private boolean hasMic() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasMic()) {
            view.setMessage(null);
            detector.start();
        } else if (!askedOnce) {
            askedOnce = true;
            onRequestMic();
        } else {
            view.setMessage("Нужен доступ к микрофону");
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        detector.stop();          // microphone is released when the screen turns off
        tone.stopCurrent();
        if (melodyStarter != null) {   // left during the black lead-in: do not start the melody
            handler.removeCallbacks(melodyStarter);
            melodyStarter = null;
        }
        if (melody != null) {     // app left while the startup melody was playing
            try { melody.stop(); } catch (Exception ignored) { }
            melody.release();
            melody = null;
            view.endSplash();
        }
        getPreferences(MODE_PRIVATE).edit()
                .putInt("tuning", view.getTuningIdx())
                .putBoolean("sound", view.isSoundOn())
                .apply();
    }

    @Override
    public void onBackPressed() {
        if (!view.closeOverlay()) super.onBackPressed();
    }

    @Override
    public void onExit() {
        detector.stop();
        tone.stopCurrent();
        if (Build.VERSION.SDK_INT >= 21) finishAndRemoveTask(); else finish();
    }

    @Override
    public void onInTune(boolean withSound) {
        if (withSound) tone.beep();
    }

    @Override
    public void onRequestMic() {
        if (permanentlyDenied) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
            } catch (Exception ignored) { }
            return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code != REQ_MIC) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            view.setMessage(null);
            detector.start();
        } else {
            if (Build.VERSION.SDK_INT >= 23
                    && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                permanentlyDenied = true;
            }
            view.setMessage("Нужен доступ к микрофону");
        }
    }

    @Override
    public void onPlayString(final int midi, final float hz) {
        new Thread(new Runnable() {
            @Override public void run() { tone.play(midi, hz); }
        }).start();
    }

    @Override
    public void onPitch(final float hz, final float level, final float halfD) {
        view.post(new Runnable() {
            @Override public void run() {
                view.onPitch(hz, level, halfD);
                detector.setHint(view.trackHz());
            }
        });
    }

    @Override
    public void onError(final String message) {
        view.post(new Runnable() {
            @Override public void run() { view.setMessage(message); }
        });
    }
}
