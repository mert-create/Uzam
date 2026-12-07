package com.nexora.remote;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONException;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** One complete view of the deck. Only matching previews survive a state update. */
final class PresentationFrames {
    static final PresentationFrames EMPTY = new PresentationFrames(null, null, null);
    private static final int MAX_STATE_BYTES = 512 * 1024;
    private static final int MAX_PREVIEW_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PREVIEW_EDGE = 2048;
    private final PresentationState state;
    private final Bitmap current;
    private final Bitmap next;

    private PresentationFrames(PresentationState state, Bitmap current, Bitmap next) {
        this.state = state;
        this.current = current;
        this.next = next;
    }

    PresentationFrames readState(DataInputStream input) throws IOException {
        byte[] payload = readPayload(input, MAX_STATE_BYTES);
        PresentationState updated;
        try {
            updated = new PresentationState(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(payload)).toString());
        } catch (JSONException error) {
            throw new IOException("Geçersiz sunum durumu.", error);
        }
        boolean sameDeck = state != null && updated.powerPointOpen && state.powerPointOpen
                && updated.presentationName.equals(state.presentationName);
        return new PresentationFrames(updated,
                sameDeck && state.previewSlide(0) == updated.previewSlide(0) ? current : null,
                sameDeck && state.previewSlide(1) == updated.previewSlide(1) ? next : null);
    }

    PresentationFrames readPreview(DataInputStream input) throws IOException {
        int kind = input.readUnsignedByte();
        if (kind > 1) throw new IOException("Geçersiz önizleme türü.");
        int slide = input.readUnsignedShort();
        byte[] jpeg = readPayload(input, MAX_PREVIEW_BYTES);
        if (state == null) return this;
        int expected = state.previewSlide(kind);
        if (slide != expected && !(slide == 0 && jpeg.length == 0)) return this;
        Bitmap image = slide == 0 || jpeg.length == 0 ? null : decodePreview(jpeg);
        return kind == 0 ? new PresentationFrames(state, image, next)
                : new PresentationFrames(state, current, image);
    }

    private static byte[] readPayload(DataInputStream input, int maximum) throws IOException {
        int size = input.readInt();
        if (size < 0 || size > maximum) throw new IOException("Geçersiz sunum paketi boyutu.");
        byte[] payload = new byte[size];
        input.readFully(payload);
        return payload;
    }

    private static Bitmap decodePreview(byte[] jpeg) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        int edge = Math.max(options.outWidth, options.outHeight);
        options.inSampleSize = 1;
        while (edge / options.inSampleSize > MAX_PREVIEW_EDGE) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
    }

    void deliver(RemoteActivity.PresentationListener listener) {
        if (state != null) listener.onPresentationFrames(state, current, next);
    }
}
