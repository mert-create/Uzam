package com.nexora.remote;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;
import java.util.UUID;

/**
 * Offline Jarvis greeting speaker: plays a bundled deep, resonant studio neural clip
 * ("Evet efendim" / "Yes sir") with zero TTS lag, and falls back to deep-pitch TextToSpeech
 * only if MediaPlayer fails.
 */
final class JarvisSpeaker {
    private static final long FALLBACK_MS = 2200;

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private TextToSpeech tts;
    private volatile boolean ttsReady;
    private Runnable pendingFinish;
    private Runnable pendingFallback;
    private String activeId;

    JarvisSpeaker(Context context) {
        this.appContext = context.getApplicationContext();
    }

    void speakGreeting(Runnable onFinished) {
        if (!UzamPrefs.isJarvisReplyVoiceEnabled(appContext)) {
            main.post(onFinished);
            return;
        }
        stop();
        boolean en = UzamPrefs.isEnglish(appContext);
        String id = "jarvis-" + UUID.randomUUID();
        activeId = id;
        pendingFinish = onFinished;
        pendingFallback = () -> finishIfMatches(id);
        main.postDelayed(pendingFallback, FALLBACK_MS);

        if (playBundledClip(en ? R.raw.jarvis_en : R.raw.jarvis_tr, id)) {
            return;
        }
        speakTtsFallback(en, id);
    }

    private boolean playBundledClip(int resId, String id) {
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            try (var afd = appContext.getResources().openRawResourceFd(resId)) {
                if (afd == null) {
                    mp.release();
                    return false;
                }
                mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            }
            mp.setOnCompletionListener(done -> {
                releasePlayer(done);
                finishIfMatches(id);
            });
            mp.setOnErrorListener((errPlayer, what, extra) -> {
                releasePlayer(errPlayer);
                finishIfMatches(id);
                return true;
            });
            mp.prepare();
            player = mp;
            mp.start();
            return true;
        } catch (Exception ignored) {
            releasePlayer(player);
            return false;
        }
    }

    private void speakTtsFallback(boolean en, String id) {
        if (tts == null) {
            try {
                tts = new TextToSpeech(appContext, status -> {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    if (ttsReady && tts != null) {
                        tts.setSpeechRate(0.94f);
                        tts.setPitch(0.74f);
                        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                            @Override public void onStart(String utteranceId) {}
                            @Override public void onDone(String utteranceId) { finishIfMatches(utteranceId); }
                            @Override public void onError(String utteranceId) { finishIfMatches(utteranceId); }
                            @Override public void onError(String utteranceId, int errorCode) { finishIfMatches(utteranceId); }
                        });
                        if (id.equals(activeId)) runTts(en, id);
                    } else if (id.equals(activeId)) {
                        finishIfMatches(id);
                    }
                });
            } catch (RuntimeException ignored) {
                finishIfMatches(id);
            }
            return;
        }
        if (ttsReady) runTts(en, id);
        else finishIfMatches(id);
    }

    private void runTts(boolean en, String id) {
        try {
            tts.setLanguage(en ? Locale.UK : new Locale("tr", "TR"));
            int res = tts.speak(en ? "Yes sir" : "Evet efendim", TextToSpeech.QUEUE_FLUSH, null, id);
            if (res != TextToSpeech.SUCCESS) finishIfMatches(id);
        } catch (RuntimeException ignored) {
            finishIfMatches(id);
        }
    }

    void stop() {
        cancelPending();
        releasePlayer(player);
        if (tts != null) {
            try { tts.stop(); } catch (RuntimeException ignored) {}
        }
    }

    void release() {
        stop();
        TextToSpeech engine = tts;
        tts = null;
        ttsReady = false;
        if (engine != null) {
            try { engine.shutdown(); } catch (RuntimeException ignored) {}
        }
    }

    private void releasePlayer(MediaPlayer target) {
        if (target == null) return;
        if (player == target) player = null;
        try {
            if (target.isPlaying()) target.stop();
        } catch (RuntimeException ignored) {}
        try {
            target.release();
        } catch (RuntimeException ignored) {}
    }

    private void cancelPending() {
        activeId = null;
        pendingFinish = null;
        if (pendingFallback != null) {
            main.removeCallbacks(pendingFallback);
            pendingFallback = null;
        }
    }

    private void finishIfMatches(String id) {
        main.post(() -> {
            if (id == null || !id.equals(activeId)) return;
            Runnable next = pendingFinish;
            cancelPending();
            if (next != null) {
                // Brief 90ms pause so speaker tail fades out before mic opens
                main.postDelayed(next, 90);
            }
        });
    }
}
