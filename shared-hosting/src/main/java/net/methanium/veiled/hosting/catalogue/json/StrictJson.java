package net.methanium.veiled.hosting.catalogue.json;

import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV1;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV2;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifestV3;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV1;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV2;
import net.methanium.veiled.hosting.catalogue.release.MapReleaseV3;

import com.google.gson.*;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

public final class StrictJson {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private StrictJson() {}

    public static JsonObject read(Path path, int maximumBytes) throws IOException {
        if (Files.size(path) > maximumBytes) throw new IOException("JSON size limit");
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(Math.addExact(maximumBytes, 1));
            if (bytes.length > maximumBytes) throw new IOException("JSON size limit");
            return parse(bytes);
        }
    }

    public static JsonObject parse(byte[] bytes) throws IOException {
        JsonElement value=parseDocument(bytes);
        if (!value.isJsonObject()) throw new IOException("Expected JSON object");
        return value.getAsJsonObject();
    }

    public static JsonElement parseDocument(byte[] bytes) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        try (var reader = new JsonReader(new StringReader(text))) {
            reader.setStrictness(Strictness.STRICT);
            JsonElement value = readValue(reader, 0, new int[] {0});
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Expected one JSON document");
            return value;
        } catch (IllegalStateException | NumberFormatException malformed) {
            throw new IOException("Malformed JSON", malformed);
        }
    }

    private static JsonElement readValue(JsonReader reader, int depth, int[] count) throws IOException {
        if (depth > 64 || ++count[0] > 1_000_000) throw new IOException("JSON structure limit");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                JsonObject object = new JsonObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (name.length() > 512 || object.has(name)) throw new IOException("Duplicate or excessive JSON key");
                    object.add(name, readValue(reader, depth + 1, count));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                JsonArray array = new JsonArray();
                while (reader.hasNext()) array.add(readValue(reader, depth + 1, count));
                reader.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> {
                String number = reader.nextString();
                if (number.length() > 128) throw new IOException("Excessive JSON number");
                yield JsonParser.parseString(number);
            }
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw new IOException("Unexpected JSON token");
        };
    }

    public static long integer(JsonObject object, String name) throws IOException {
        var value = object.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IOException("Invalid integer: " + name);
        try { return value.getAsBigDecimal().longValueExact(); }
        catch (ArithmeticException invalid) { throw new IOException("Invalid integer: " + name, invalid); }
    }

    public static <T> T decode(JsonObject object, Class<T> type) throws IOException {
        try {
            checkShape(object, type);
            T value = GSON.fromJson(object, type);
            if (value == null) throw new IOException("Missing JSON object");
            return value;
        } catch (RuntimeException invalid) { throw new IOException("Invalid " + type.getSimpleName(), invalid); }
    }

    private static void checkShape(JsonObject object, Class<?> type) throws IOException {
        if (!type.isRecord()) throw new IOException("Expected record contract");
        Set<String> names = new HashSet<>();
        for (var field : type.getRecordComponents()) {
            names.add(field.getName());
            var value = object.get(field.getName());
            boolean supportsPanorama = type == MapReleaseV2.class || type == PackageManifestV2.class
                || type == MapReleaseV3.class || type == PackageManifestV3.class;
            boolean optional = (supportsPanorama || type == MapReleaseV1.class || type == PackageManifestV1.class)
                && field.getName().equals("preview") || supportsPanorama && field.getName().equals("panorama")
                || type == PackageManifestV3.class && field.getName().equals("navigationRevision")
                || type == MapCompatibility.class && (field.getName().equals("runtimePreparationFormat")
                    || field.getName().equals("productRevisionFormat"));
            if (value == null || value.isJsonNull()) {
                if (!optional) throw new IOException("Missing field: " + field.getName());
                continue;
            }
            Class<?> fieldType = field.getType();
            if (fieldType == int.class || fieldType == long.class || fieldType == Integer.class || fieldType == Long.class) {
                long number = integer(object, field.getName());
                if ((fieldType == int.class || fieldType == Integer.class) && (number < Integer.MIN_VALUE || number > Integer.MAX_VALUE))
                    throw new IOException("Integer overflow");
            } else if (fieldType == float.class) {
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Float.isFinite(value.getAsFloat()))
                    throw new IOException("Expected finite number");
            } else if (fieldType == String.class) {
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IOException("Expected text");
            } else if(fieldType==java.util.UUID.class) {
                if(!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                    || !java.util.UUID.fromString(value.getAsString()).toString().equals(value.getAsString()))throw new IOException("Expected canonical UUID");
            } else if (fieldType.isRecord()) {
                if (!value.isJsonObject()) throw new IOException("Expected object");
                checkShape(value.getAsJsonObject(), fieldType);
            } else if (fieldType == java.util.List.class) {
                if (!value.isJsonArray()) throw new IOException("Expected array");
                Class<?> elementType = (Class<?>) ((java.lang.reflect.ParameterizedType) field.getGenericType()).getActualTypeArguments()[0];
                for (var element : value.getAsJsonArray()) {
                    if (elementType.isRecord() && element.isJsonObject()) checkShape(element.getAsJsonObject(), elementType);
                    else if (elementType != String.class || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                        throw new IOException("Invalid array member");
                    }
                }
            } else throw new IOException("Unsupported contract field");
        }
        if (!names.containsAll(object.keySet())) throw new IOException("Unknown JSON field");
    }
}
