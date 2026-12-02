package net.methanium.veiled.infrastructure.persistence;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.util.Set;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

public final class VersionedJsonEnvelope {
    private static final Set<String> FIELDS = Set.of("documentType", "formatVersion", "payload");

    private VersionedJsonEnvelope() {}

    public static JsonObject wrap(String type, JsonObject payload) {
        var document = new JsonObject();
        document.addProperty("documentType", type);
        document.addProperty("formatVersion", 1);
        document.add("payload", payload.deepCopy());
        return document;
    }

    public static JsonObject unwrapOrLegacy(JsonObject document, String type, Set<String> payloadFields) throws IOException {
        JsonObject payload = document;
        if (FIELDS.stream().anyMatch(document::has)) {
            if (!document.keySet().equals(FIELDS)
                    || !new JsonPrimitive(type).equals(document.get("documentType"))
                    || StrictJson.integer(document, "formatVersion") != 1
                    || !document.get("payload").isJsonObject()) {
                throw new IOException("Unsupported or invalid " + type + " envelope");
            }
            payload = document.getAsJsonObject("payload");
        }
        if (!payload.keySet().equals(payloadFields)) throw new IOException("Invalid " + type + " payload fields");
        return payload.deepCopy();
    }
}
