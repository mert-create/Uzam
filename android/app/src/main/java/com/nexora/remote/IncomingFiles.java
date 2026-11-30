package com.nexora.remote;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;

final class IncomingFiles {
    static final int START = 43;
    static final int CANCEL = 44;
    private static final int MAX_CHUNK = 65536;

    record Progress(String label, int percent) {}

    volatile Progress progress = new Progress("Dosya Gezgini’ndeki seçim bekleniyor…", -1);
    volatile boolean cancelled;

    private final ContentResolver resolver;
    private final ArrayBlockingQueue<byte[]> commands;
    private final byte[] chunk = new byte[MAX_CHUNK];
    private long lastRefresh;
    private int fileCount;
    private int completed;
    private long totalBytes;
    private long received;
    private long remaining;
    private String name;
    private Uri pending;
    private OutputStream output;
    private boolean storageFailed;

    IncomingFiles(Context context, ArrayBlockingQueue<byte[]> commands) {
        resolver = context.getContentResolver();
        this.commands = commands;
    }

    void cancel() {
        cancelled = true;
        replyCancel();
    }

    private void replyCancel() {
        // Reserve the next available slot even if rapid touchpad commands filled the queue.
        byte[] cancel = {(byte) CANCEL, 0, 0};
        while (!commands.offer(cancel)) commands.poll();
    }

    boolean shouldRefresh() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastRefresh < 100) return false;
        lastRefresh = now;
        return true;
    }

    String receive(DataInputStream input) throws IOException {
        switch (input.readUnsignedByte()) {
            case 1 -> {
                fileCount = input.readInt();
                totalBytes = input.readLong();
                if (fileCount < 1 || totalBytes < 0) throw new IOException("Geçersiz dosya listesi.");
                progress = new Progress("Aktarım hazırlanıyor…", 0);
            }
            case 2 -> {
                if (name != null || completed >= fileCount) throw new IOException("Geçersiz dosya sırası.");
                name = readText(input);
                remaining = input.readLong();
                if (name.isBlank() || name.equals(".") || name.equals("..")
                        || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf(0) >= 0
                        || remaining < 0 || remaining > totalBytes - received)
                    throw new IOException("Geçersiz dosya bilgisi.");
                if (!cancelled && !storageFailed) {
                    try {
                        var values = new ContentValues();
                        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                        String mime = java.net.URLConnection.guessContentTypeFromName(name);
                        values.put(MediaStore.Downloads.MIME_TYPE, mime == null ? "application/octet-stream" : mime);
                        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Uzam");
                        values.put(MediaStore.Downloads.IS_PENDING, 1);
                        pending = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                        if (pending == null) throw new IOException("İndirme kaydı açılamadı.");
                        output = resolver.openOutputStream(pending, "w");
                        if (output == null) throw new IOException("Dosya açılamadı.");
                    } catch (IOException | RuntimeException error) {
                        storageFailure();
                    }
                }
                updateProgress();
            }
            case 3 -> {
                int length = input.readInt();
                if (name == null || length <= 0 || length > MAX_CHUNK || length > remaining)
                    throw new IOException("Geçersiz dosya parçası.");
                input.readFully(chunk, 0, length);
                if (output != null && !cancelled && !storageFailed) {
                    try { output.write(chunk, 0, length); }
                    catch (IOException | RuntimeException error) { storageFailure(); }
                }
                remaining -= length;
                received += length;
                updateProgress();
            }
            case 4 -> {
                if (name == null || remaining != 0) throw new IOException("Dosya eksik.");
                if (output != null && !cancelled && !storageFailed) {
                    try {
                        output.close();
                        output = null;
                        var values = new ContentValues();
                        values.put(MediaStore.Downloads.IS_PENDING, 0);
                        if (resolver.update(pending, values, null, null) != 1)
                            throw new IOException("Dosya kaydı tamamlanamadı.");
                        pending = null;
                        completed++;
                    } catch (IOException | RuntimeException error) {
                        storageFailure();
                    }
                }
                discardPartial();
                name = null;
            }
            case 5 -> {
                String hostResult = readText(input);
                discardPartial();
                String saved = completed == 0 ? "" : " " + completed + " dosya İndirilenler → Uzam klasöründe.";
                if (storageFailed) return "Dosya telefona yazılamadı." + saved;
                if (cancelled) return "Aktarım iptal edildi." + saved;
                if (!hostResult.isEmpty()) return hostResult + saved;
                if (completed != fileCount || received != totalBytes) return "Aktarım eksik kaldı." + saved;
                return completed + " dosya İndirilenler → Uzam klasörüne kaydedildi.";
            }
            default -> throw new IOException("Bilinmeyen dosya yanıtı.");
        }
        return null;
    }

    private void updateProgress() {
        int percent = totalBytes == 0 ? 0 : (int) Math.min(100, 100.0 * received / totalBytes);
        progress = new Progress((completed + 1) + "/" + fileCount + " · " + name + "\n%" + percent, percent);
    }

    private static String readText(DataInputStream input) throws IOException {
        int size = input.readUnsignedShort();
        if (size > 2048) throw new IOException("Dosya bilgisi çok uzun.");
        byte[] bytes = new byte[size];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void storageFailure() {
        storageFailed = true;
        discardPartial();
        replyCancel();
    }

    void discardPartial() {
        if (output != null) {
            try { output.close(); }
            catch (IOException | RuntimeException ignored) {}
            output = null;
        }
        if (pending != null) {
            try { resolver.delete(pending, null, null); }
            catch (RuntimeException ignored) {}
            pending = null;
        }
    }
}
