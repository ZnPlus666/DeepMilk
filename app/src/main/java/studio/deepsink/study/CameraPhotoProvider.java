package studio.deepsink.study;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/** Keeps captured JPEGs in app-private cache until the user sends or discards them. */
public final class CameraPhotoProvider extends ContentProvider {
    private static final Pattern CAPTURE_NAME = Pattern.compile("[0-9a-f-]{36}\\.jpg");

    private static String authority(Context context) { return context.getPackageName() + ".camera"; }

    private static File directory(Context context) { return new File(context.getCacheDir(), "camera-captures"); }

    static Uri createOutput(Context context) throws IOException {
        File directory = directory(context);
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot create camera cache directory");
        }
        File file = new File(directory, UUID.randomUUID() + ".jpg");
        if (!file.createNewFile()) throw new IOException("Cannot create camera output file");
        return new Uri.Builder().scheme("content").authority(authority(context))
                .appendPath(file.getName()).build();
    }

    static void discard(Context context, Uri uri) {
        File file = outputFile(context, uri);
        if (file != null) file.delete();
    }

    private static File outputFile(Context context, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme()) || !authority(context).equals(uri.getAuthority())
                || uri.getPathSegments().size() != 1) return null;
        String name = uri.getLastPathSegment();
        return name != null && CAPTURE_NAME.matcher(name).matches() ? new File(directory(context), name) : null;
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = outputFile(getContext(), uri);
        if (file == null || !file.isFile()) throw new FileNotFoundException("Unknown camera output");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode) & ~ParcelFileDescriptor.MODE_CREATE);
    }

    @Override public String getType(Uri uri) {
        return outputFile(getContext(), uri) == null ? null : "image/jpeg";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File file = outputFile(getContext(), uri);
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor result = new MatrixCursor(columns);
        if (file == null || !file.isFile()) return result;
        Object[] row = new Object[columns.length];
        for (int index = 0; index < columns.length; index++) {
            row[index] = switch (columns[index]) {
                case OpenableColumns.DISPLAY_NAME -> file.getName();
                case OpenableColumns.SIZE -> file.length();
                default -> null;
            };
        }
        result.addRow(row);
        return result;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
