package com.nexora.remote;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

final class ScreenshotStorage {
    private ScreenshotStorage() {}

    static String save(Context context, byte[] jpeg) {
        String name = "Uzam_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                + "_" + UUID.randomUUID().toString().substring(0, 8) + ".jpg";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                saveToGallery(context, name, jpeg);
                return "Ekran görüntüsü Galeri → Uzam albümüne kaydedildi.";
            }
            File pictures = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES);
            if (pictures == null) throw new IOException("Resim klasörü bulunamadı.");
            try (var output = new FileOutputStream(new File(pictures, name))) {
                output.write(jpeg);
            }
            return "Ekran görüntüsü Uzam’ın resim klasörüne kaydedildi.";
        } catch (IOException | RuntimeException error) {
            return "Ekran görüntüsü telefona kaydedilemedi.";
        }
    }

    private static void saveToGallery(Context context, String name, byte[] jpeg) throws IOException {
        var resolver = context.getContentResolver();
        var values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Uzam");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Galeri kaydı oluşturulamadı.");
        boolean saved = false;
        try {
            try (var output = resolver.openOutputStream(uri)) {
                if (output == null) throw new IOException("Görüntü dosyası açılamadı.");
                output.write(jpeg);
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) != 1)
                throw new IOException("Galeri kaydı tamamlanamadı.");
            saved = true;
        } finally {
            if (!saved) resolver.delete(uri, null, null);
        }
    }
}
