package studio.deepsink.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

final class ChatImages {
    static final int MAX_EDGE = 1800;
    private static final int MAX_JPEG_BYTES = 768 * 1024;
    private static final Pattern FILE_NAME = Pattern.compile("[0-9a-f-]{36}\\.jpg");
    private final File directory;

    ChatImages(File filesDir) { directory = new File(filesDir, "chat-images"); }

    String save(Bitmap bitmap) throws IOException {
        return save(bitmap, UUID.randomUUID() + ".jpg");
    }

    String save(Bitmap bitmap, String name) throws IOException {
        byte[] bytes = encode(bitmap);
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Could not create image directory");
        }
        File temporary = File.createTempFile("image-", ".tmp", directory);
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) { out.write(bytes); }
            if (!temporary.renameTo(new File(directory, name))) throw new IOException("Could not save image");
            return name;
        } finally {
            temporary.delete();
        }
    }

    private static byte[] encode(Bitmap bitmap) throws IOException {
        Bitmap image = bitmap;
        try {
            if (bitmap.hasAlpha()) {
                image = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(image);
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(bitmap, 0, 0, null);
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            while (true) {
                for (int quality : new int[]{88, 76, 64}) {
                    output.reset();
                    if (!image.compress(Bitmap.CompressFormat.JPEG, quality, output)) throw new IOException("Could not encode JPEG");
                    if (output.size() <= MAX_JPEG_BYTES) return output.toByteArray();
                }
                Bitmap smaller = Bitmap.createScaledBitmap(image, Math.max(1, image.getWidth() * 3 / 4),
                        Math.max(1, image.getHeight() * 3 / 4), true);
                if (smaller == image) throw new IOException("Image is too large");
                if (image != bitmap) image.recycle();
                image = smaller;
            }
        } finally {
            if (image != bitmap) image.recycle();
        }
    }

    File file(String name) {
        if (!FILE_NAME.matcher(name).matches()) return null;
        return new File(directory, name);
    }

    long encodedLength(ChatStore.Media media) {
        File photo = file(media.imageFile());
        long size = photo == null ? 0 : photo.length();
        return size > 0 && size <= MAX_JPEG_BYTES ? (size + 2) / 3 * 4 : media.preview().length();
    }

    String imageData(ChatStore.Media media) throws IOException {
        File file = file(media.imageFile());
        long size = file == null ? 0 : file.length();
        if (size == 0) return media.preview();
        if (size > MAX_JPEG_BYTES) throw new IOException("Image is too large");
        byte[] bytes = new byte[(int) size];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) { in.readFully(bytes); }
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    void discard(List<ChatStore.Media> media) {
        for (ChatStore.Media item : media) {
            File photo = file(item.imageFile());
            if (photo != null) photo.delete();
        }
    }
}
