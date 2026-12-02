package net.methanium.veiled.server.setup;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope;

final class LobbyRosterDocumentCodec {
    private static final Gson JSON = new Gson();
    private static final String TYPE = "veiled-lobby-roster-preferences";
    private static final Set<String> FIELDS = Set.of("commitId", "preferenceRevision", "operationId", "operationDigest", "preferences");

    private LobbyRosterDocumentCodec() {}

    record Preference(UUID playerId, String lastKnownName, String state) {}
    record Payload(UUID commitId, long preferenceRevision, UUID operationId, String operationDigest, List<Preference> preferences) {}

    static JsonObject encode(LobbyRosterDocument document) {
        return VersionedJsonEnvelope.wrap(TYPE, payload(document));
    }

    static LobbyRosterDocument decode(JsonObject document) throws IOException {
        var object = VersionedJsonEnvelope.unwrapOrLegacy(document, TYPE, FIELDS);
        var payload = StrictJson.decode(object, Payload.class);
        try {
            var decoded = new LobbyRosterDocument(payload.commitId(), payload.preferenceRevision(), payload.operationId(),
                payload.operationDigest(), payload.preferences().stream().map(value -> new WaitingRoster.Entry(value.playerId(),
                    value.lastKnownName(), JoinState.valueOf(value.state()))).toList());
            if (!payload(decoded).equals(object)) throw new IOException("Noncanonical roster preferences");
            return decoded;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid roster preferences", invalid);
        }
    }

    private static JsonObject payload(LobbyRosterDocument document) {
        return JSON.toJsonTree(new Payload(document.commitId(), document.preferenceRevision(), document.operationId(),
            document.operationDigest(), document.preferences().stream().map(value -> new Preference(value.playerId(),
                value.lastKnownName(), value.state().name())).toList())).getAsJsonObject();
    }
}
