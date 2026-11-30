package com.nexora.remote;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.function.Consumer;

final class VoiceInput {
    private static final long READY_TIMEOUT_MS = 6000;
    private static final long PROCESS_TIMEOUT_MS = 6000;
    private static final long MAX_SESSION_TIMEOUT_MS = 15000;

    private final Context context;
    private SpeechRecognizer recognizer;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable retry;
    private Runnable watchdog;
    private Runnable maxSessionWatchdog;
    private Runnable onStateChanged;
    private Consumer<Float> onRmsChanged;

    VoiceInput(Context context) {
        this.context = context;
    }

    void setOnStateChanged(Runnable listener) {
        this.onStateChanged = listener;
    }

    void setOnRmsChanged(Consumer<Float> listener) {
        this.onRmsChanged = listener;
    }

    boolean isListening() { return recognizer != null || retry != null; }

    void cancel() {
        clearTimers();
        if (retry != null) {
            main.removeCallbacks(retry);
            retry = null;
        }
        SpeechRecognizer active = recognizer;
        recognizer = null;
        if (active != null) {
            try { active.cancel(); } catch (RuntimeException ignored) {}
            try { active.destroy(); } catch (RuntimeException ignored) {}
        }
        if (onRmsChanged != null) onRmsChanged.accept(0f);
        notifyStateChanged();
    }

    private void clearTimers() {
        if (watchdog != null) {
            main.removeCallbacks(watchdog);
            watchdog = null;
        }
        if (maxSessionWatchdog != null) {
            main.removeCallbacks(maxSessionWatchdog);
            maxSessionWatchdog = null;
        }
    }

    private void armWatchdog(SpeechRecognizer active, long delayMs, Consumer<String> status, String message) {
        if (watchdog != null) main.removeCallbacks(watchdog);
        watchdog = () -> {
            if (recognizer != active) return;
            cancel();
            status.accept(message);
        };
        main.postDelayed(watchdog, delayMs);
    }

    private void notifyStateChanged() {
        if (onStateChanged != null) onStateChanged.run();
    }

    void listen(Consumer<String> status, Consumer<String> result) {
        listen(status, result, true);
    }

    private void listen(Consumer<String> status, Consumer<String> result, boolean allowRetry) {
        cancel();
        boolean en = UzamPrefs.isEnglish(context);
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            status.accept(en ? "Android speech recognition service not found." : "Android konuşma tanıma hizmeti bulunamadı.");
            return;
        }
        try {
            SpeechRecognizer active = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer = active;
            notifyStateChanged();

            maxSessionWatchdog = () -> {
                if (recognizer != active) return;
                cancel();
                status.accept(en ? "Listening timed out, stopped." : "Dinleme zaman aşımına uğradı, durduruldu.");
            };
            main.postDelayed(maxSessionWatchdog, MAX_SESSION_TIMEOUT_MS);
            armWatchdog(active, READY_TIMEOUT_MS, status,
                    en ? "Microphone did not respond, stopped." : "Mikrofon yanıt vermedi, durduruldu. Tekrar deneyin.");

            active.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    if (recognizer != active) return;
                    if (watchdog != null) {
                        main.removeCallbacks(watchdog);
                        watchdog = null;
                    }
                    status.accept(en ? "Listening… (tap to stop)" : "Dinleniyor… (durdurmak için dokunun)");
                }
                @Override public void onEndOfSpeech() {
                    if (recognizer != active) return;
                    status.accept(en ? "Transcribing speech…" : "Konuşma metne çevriliyor…");
                    armWatchdog(active, PROCESS_TIMEOUT_MS, status,
                            en ? "Speech not understood, stopped." : "Ses anlaşılamadı, dinleme durduruldu.");
                }
                @Override public void onResults(Bundle results) {
                    if (recognizer != active) return;
                    cancel();
                    var alternatives = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (alternatives == null || alternatives.isEmpty() || alternatives.get(0).isBlank())
                        status.accept(en ? "Speech not understood. Try again." : "Ses anlaşılamadı. Tekrar deneyin.");
                    else
                        result.accept(alternatives.get(0).trim());
                }
                @Override public void onError(int error) {
                    if (recognizer != active) return;
                    cancel();
                    if (allowRetry && error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                        status.accept(en ? "Preparing speech service…" : "Android konuşma hizmeti yeniden hazırlanıyor…");
                        retry = () -> {
                            retry = null;
                            listen(status, result, false);
                        };
                        notifyStateChanged();
                        main.postDelayed(retry, 500);
                        return;
                    }
                    status.accept(switch (error) {
                        case SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                                en ? "Speech not understood. Try again." : "Ses anlaşılamadı. Tekrar deneyin.";
                        case SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                en ? "Speech service could not reach the network." : "Android konuşma hizmeti ağa erişemedi.";
                        case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                en ? "Selected speech language is unavailable." : "Seçili konuşma dili bu cihazda kullanılamıyor.";
                        case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                en ? "Microphone permission required." : "Mikrofon izni gerekiyor.";
                        default -> en ? "Could not start speech recognition." : "Konuşma tanıma başlatılamadı. Tekrar deneyin.";
                    });
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float value) {
                    if (recognizer == active && onRmsChanged != null) onRmsChanged.accept(value);
                }
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onPartialResults(Bundle results) {}
                @Override public void onEvent(int type, Bundle params) {}
            });
            String speechLang = UzamPrefs.getSpeechLang(context);
            var intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLang)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            status.accept(en ? "Preparing microphone…" : "Mikrofon hazırlanıyor…");
            active.startListening(intent);
        } catch (RuntimeException error) {
            cancel();
            status.accept(en ? "Speech recognition service could not open." : "Android konuşma tanıma hizmeti açılmadı.");
        }
    }
}
