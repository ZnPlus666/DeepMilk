package studio.deepsink.study;

import android.util.JsonReader;
import android.util.JsonWriter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Iterator;

final class HistoryJson {
    private static final int MAX_JSON_DEPTH = 128;

    static JSONObject object(JsonReader reader, int depth) throws IOException, JSONException {
        checkDepth(depth);
        JSONObject object = new JSONObject();
        reader.beginObject();
        while (reader.hasNext()) object.put(reader.nextName(), read(reader, depth + 1));
        reader.endObject();
        return object;
    }

    static Object read(JsonReader reader, int depth) throws IOException, JSONException {
        checkDepth(depth);
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> object(reader, depth);
            case BEGIN_ARRAY -> {
                JSONArray array = new JSONArray();
                reader.beginArray();
                while (reader.hasNext()) array.put(read(reader, depth + 1));
                reader.endArray();
                yield array;
            }
            case BOOLEAN -> reader.nextBoolean();
            case STRING -> reader.nextString();
            case NUMBER -> number(reader.nextString());
            case NULL -> {
                reader.nextNull();
                yield JSONObject.NULL;
            }
            default -> throw new JSONException("Invalid history JSON");
        };
    }

    private static Number number(String value) {
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException decimal) {
            return Double.valueOf(value);
        }
    }

    private static void checkDepth(int depth) throws JSONException {
        if (depth > MAX_JSON_DEPTH) throw new JSONException("History JSON nested too deeply");
    }

    static void fields(JsonWriter writer, JSONObject object) throws IOException, JSONException {
        Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            writer.name(key);
            write(writer, object.get(key));
        }
    }

    private static void write(JsonWriter writer, Object value) throws IOException, JSONException {
        if (value == JSONObject.NULL || value == null) writer.nullValue();
        else if (value instanceof JSONObject object) {
            writer.beginObject();
            fields(writer, object);
            writer.endObject();
        } else if (value instanceof JSONArray array) {
            writer.beginArray();
            for (int i = 0; i < array.length(); i++) write(writer, array.get(i));
            writer.endArray();
        } else if (value instanceof Boolean flag) writer.value(flag);
        else if (value instanceof Number number) writer.value(number);
        else writer.value(value.toString());
    }

    private HistoryJson() {}
}
