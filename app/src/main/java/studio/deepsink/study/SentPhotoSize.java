package studio.deepsink.study;

import android.util.Base64;

/** Size in dp of a sent image, independent of display density and decode sampling. */
record SentPhotoSize(int width, int height) {
    static final SentPhotoSize TILE = new SentPhotoSize(74,74);

    static SentPhotoSize fit(int width, int height) {
        if (width <= 0 || height <= 0) return TILE;
        float scale = Math.min(229f / width, 220f / height);
        return new SentPhotoSize(Math.max(1,Math.round(width * scale)),
                Math.max(1,Math.round(height * scale)));
    }

    static SentPhotoSize fromPreview(String preview) {
        // ChatPage, MainActivity and HistoryArchive all store JPEG thumbnails. Limit
        // synchronous work to a small prefix, even for large imported attachments.
        try {
            String prefix = preview.substring(0,Math.min(2048,preview.length()));
            return jpegHeader(Base64.decode(prefix,Base64.DEFAULT));
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static int word(byte[] bytes, int offset) {
        return (bytes[offset] & 255) << 8 | (bytes[offset+1] & 255);
    }

    // Walk segments, not the pixel stream. A missing/unsupported frame uses the async fallback.
    static SentPhotoSize jpegHeader(byte[] bytes) {
        if (bytes.length < 2 || word(bytes,0) != 0xffd8) return null;
        int p = 2;
        while (p < bytes.length && (bytes[p] & 255) == 0xff) {
            do { p++; } while (p < bytes.length && (bytes[p] & 255) == 0xff);
            if (p + 3 > bytes.length) return null;
            int marker = bytes[p++] & 255;
            if (marker == 0xda || marker == 0xd9) return null;
            int length = word(bytes,p);
            if (length < 2 || length > bytes.length-p) return null;
            if (marker == 0xc0 || marker == 0xc1 || marker == 0xc2) {
                if (length < 8) return null;
                int height = word(bytes,p+3), width = word(bytes,p+5);
                return width > 0 && height > 0 ? fit(width,height) : null;
            }
            p += length;
        }
        return null;
    }
}
