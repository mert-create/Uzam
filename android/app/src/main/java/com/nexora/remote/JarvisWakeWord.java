package com.nexora.remote;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 100% offline, zero-API-key "Jarvis" wake-word engine powered by Vosk.
 * Grammar-restricted so CPU/battery usage stays minimal and false triggers are avoided.
 */
final class JarvisWakeWord {
    private static final String ASSET_DIR = "vosk-jarvis";
    private static final String MODEL_VERSION = "vosk-small-en-us-0.15";
    private static final String GRAMMAR =
            "[\"jarvis\", \"hey jarvis\", \"hi jarvis\", \"ok jarvis\", \"carvis\", \"yarvis\", \"[unk]\"]";
    private static final long WAKE_COOLDOWN_MS = 2500;

    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Consumer<String> statusCallback;
    private final Runnable onWakeCallback;

    private Model model;
    private SpeechService speechService;
    private volatile boolean enabled;
    private volatile boolean paused;
    private volatile boolean loading;
    private long lastWakeTime;

    JarvisWakeWord(Context context, Consumer<String> statusCallback, Runnable onWakeCallback) {
        this.appContext = context.getApplicationContext();
        this.statusCallback = statusCallback;
        this.onWakeCallback = onWakeCallback;
    }

    boolean isEnabled() { return enabled; }
    boolean isLoading() { return loading; }

    void start() {
        enabled = true;
        paused = false;
        if (model != null) {
            startListeningInternal();
            return;
        }
        if (loading) return;
        loading = true;
        postStatus("Jarvis çevrimdışı modeli hazırlanıyor…");
        executor.execute(() -> {
            try {
                File modelDir = unpackAssetsIfNeeded();
                Model loaded = new Model(modelDir.getAbsolutePath());
                main.post(() -> {
                    model = loaded;
                    loading = false;
                    if (enabled && !paused) {
                        startListeningInternal();
                    }
                });
            } catch (Exception error) {
                main.post(() -> {
                    loading = false;
                    enabled = false;
                    statusCallback.accept("Jarvis başlatılamadı: " + error.getMessage());
                });
            }
        });
    }

    void pause() {
        paused = true;
        stopServiceOnly();
    }

    void resume() {
        if (!enabled) return;
        paused = false;
        if (model != null) {
            // Slight delay so Android SpeechRecognizer fully releases AudioRecord first
            main.postDelayed(() -> {
                if (enabled && !paused && model != null) startListeningInternal();
            }, 350);
        }
    }

    void stop() {
        enabled = false;
        paused = false;
        stopServiceOnly();
    }

    void release() {
        stop();
        Model current = model;
        model = null;
        if (current != null) {
            executor.execute(current::close);
        }
        executor.shutdown();
    }

    private void stopServiceOnly() {
        SpeechService current = speechService;
        speechService = null;
        if (current != null) {
            try { current.stop(); } catch (RuntimeException ignored) {}
            try { current.shutdown(); } catch (RuntimeException ignored) {}
        }
    }

    private void startListeningInternal() {
        stopServiceOnly();
        if (model == null || !enabled || paused) return;
        try {
            Recognizer recognizer = new Recognizer(model, 16000.0f, GRAMMAR);
            SpeechService service = new SpeechService(recognizer, 16000.0f);
            speechService = service;
            service.startListening(new RecognitionListener() {
                @Override public void onPartialResult(String hypothesis) { checkWake(hypothesis, "partial"); }
                @Override public void onResult(String hypothesis) { checkWake(hypothesis, "text"); }
                @Override public void onFinalResult(String hypothesis) { checkWake(hypothesis, "text"); }
                @Override public void onError(Exception exception) {
                    main.post(() -> {
                        if (enabled && !paused) {
                            stopServiceOnly();
                            statusCallback.accept("Jarvis dinleme hatası. Tekrar açabilirsiniz.");
                        }
                    });
                }
                @Override public void onTimeout() {}
            });
            postStatus("Jarvis aktif · \"Jarvis\" diyerek sesli komutu başlatabilirsiniz.");
        } catch (IOException | RuntimeException error) {
            stopServiceOnly();
            postStatus("Jarvis mikrofonu açamadı: " + error.getMessage());
        }
    }

    private void checkWake(String json, String field) {
        if (!enabled || paused || json == null) return;
        try {
            String heard = new JSONObject(json).optString(field, "").toLowerCase(Locale.ROOT).trim();
            if (heard.contains("jarvis") || heard.contains("carvis") || heard.contains("yarvis")) {
                long now = SystemClock.elapsedRealtime();
                if (now - lastWakeTime < WAKE_COOLDOWN_MS) return;
                lastWakeTime = now;
                main.post(() -> {
                    if (!enabled || paused) return;
                    pause();
                    onWakeCallback.run();
                });
            }
        } catch (Exception ignored) {}
    }

    private void postStatus(String message) {
        main.post(() -> statusCallback.accept(message));
    }

    private File unpackAssetsIfNeeded() throws IOException {
        File targetDir = new File(appContext.getFilesDir(), ASSET_DIR);
        File uuidFile = new File(targetDir, "uuid");
        if (uuidFile.isFile()) {
            String existing = new String(Files.readAllBytes(uuidFile.toPath()), StandardCharsets.UTF_8).trim();
            if (MODEL_VERSION.equals(existing) && new File(targetDir, "am").isDirectory()) {
                return targetDir;
            }
        }
        deleteRecursive(targetDir);
        copyAssetTree(appContext.getAssets(), ASSET_DIR, targetDir);
        if (!new File(targetDir, "am").isDirectory()) {
            throw new IOException("Jarvis ses modeli paketlenmemiş.");
        }
        return targetDir;
    }

    private static void copyAssetTree(AssetManager assets, String assetPath, File outFile) throws IOException {
        String[] children = assets.list(assetPath);
        if (children != null && children.length > 0) {
            if (!outFile.isDirectory() && !outFile.mkdirs()) {
                throw new IOException("Klasör oluşturulamadı: " + outFile);
            }
            for (String child : children) {
                copyAssetTree(assets, assetPath + "/" + child, new File(outFile, child));
            }
        } else {
            File parent = outFile.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Klasör oluşturulamadı: " + parent);
            }
            try (InputStream in = assets.open(assetPath);
                 FileOutputStream out = new FileOutputStream(outFile)) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
        }
    }

    private static void deleteRecursive(File file) {
        if (!file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursive(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
