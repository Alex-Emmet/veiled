package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.StagedPathSourceImport.PAGE;
import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.LegacyPathProjection;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.persistence.PathSourceScan;

final class LegacyDraftReconciliation {
    static MapDefinition definition(Path legacy, StagedPathSourceImport.Imported draft) throws IOException {
        var input = draft.input();
        var file = legacy.resolve(input.mapId()).resolve(input.filename());
        return MapStore.decodeSource(StrictJson.read(file, MapDefinitionPublication.MAX_DOCUMENT_BYTES),
            input.mapId(), false, file.getParent());
    }

    static Revision install(H2SourceDatabase database, Path legacy, Path worlds, StagedPathSourceImport.Imported published,
            StagedPathSourceImport.Imported draft, UUID actor) throws IOException, SQLException {
        var definition = definition(legacy, draft);
        var templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
        var check = templates.validate(definition.worldTemplateId(), definition.artifactRevision(), true);
        if (!check.valid()) throw new IOException("Draft template is unavailable: " + check.reason());

        var primary = published == null ? draft : published;
        var initial = primary.stagedHead();
        try (var existing = NamedMapDrafts.openPersistedDraft(database, definition.id())) {
            if (existing != null) {
                if (!existing.definition().equals(definition)) {
                    throw new IOException("Existing draft differs from captured input " + definition.id());
                }
                return requireDraftHead(database, initial, definition);
            }
        }

        try (var before = StagedPathSourceImport.openInput(legacy, primary.input());
                var after = StagedPathSourceImport.openInput(legacy, draft.input());
                var document = NamedMapDrafts.encode(definition);
                var archive = document.open()) {
            return database.read(connection -> H2Transactions.write(connection, tx -> {
                if (SourceEdits.lock(tx, initial.mapId()).ordinal() != initial.ordinal()) {
                    throw new SQLException("Staged source head changed before draft import " + definition.id());
                }
                var head = initial;
                if (published != null) {
                    var importer = new Import(tx, initial, draft.input().sha256(), actor);
                    try {
                        importer.apply(before, before::approaches, value -> new Delete(Kind.APPROACH, value.id()));
                        importer.apply(before, before::links, value -> new Delete(Kind.LINK, value.id()));
                        importer.removeMissing(before, before::points, after, after::points, Kind.POINT, value -> value.id());
                        importer.removeMissing(before, before::destinations, after, after::destinations, Kind.DESTINATION, Destination::id);
                        importer.apply(after, after::points, value -> new Put(new Point(value)));
                        importer.apply(after, after::links, value -> new Put(new Link(value)));
                        importer.apply(after, after::destinations, Put::new);
                        importer.apply(after, after::destinations, value -> new Put(after.policy(value.id()).orElseThrow()));
                        importer.apply(after, after::approaches, Put::new);
                    } catch (IOException failure) {
                        throw new SQLException("Could not read legacy draft rows", failure);
                    }
                    head = importer.head;
                }
                NamedMapDrafts.register(tx, definition.id(), initial.mapId());
                NamedMapDrafts.save(tx, initial.mapId(), definition, document, archive);
                return head;
            }));
        }
    }

    static Revision requireDraftHead(H2SourceDatabase database, Revision imported, MapDefinition definition) throws IOException {
        var head = database.repository().draftHead(imported.mapId());
        if (head.ordinal() < imported.ordinal()) throw new IOException("Draft source predates legacy revision");
        try (var view = database.repository().pin(head)) {
            LegacyPathProjection.requireMatches(view, definition, () -> {});
        }
        return head;
    }

    private static final class Import {
        private final Connection connection;
        private final String digest;
        private final UUID actor;
        private Revision head;
        private int batch;

        Import(Connection connection, Revision head, String digest, UUID actor) {
            this.connection = connection;
            this.head = head;
            this.digest = digest;
            this.actor = actor;
        }

        private <T> void apply(View source, PathSourceScan.Read<T> read, Function<T, Change> operation)
                throws IOException, SQLException {
            var scan = new PathSourceScan<>(source.revision(), read, PAGE);
            while (!scan.exhausted()) apply(scan.nextPage().stream().map(operation).toList());
        }

        private <T> void removeMissing(View before, PathSourceScan.Read<T> oldRows, View after, PathSourceScan.Read<T> newRows,
                Kind kind, Function<T, UUID> identity) throws IOException, SQLException {
            var retained = new HashSet<UUID>();
            var incoming = new PathSourceScan<>(after.revision(), newRows, PAGE);
            while (!incoming.exhausted()) for (var row : incoming.nextPage()) retained.add(identity.apply(row));
            var outgoing = new PathSourceScan<>(before.revision(), oldRows, PAGE);
            while (!outgoing.exhausted()) {
                List<Change> removed = outgoing.nextPage().stream().map(identity).filter(id -> !retained.contains(id))
                    .<Change>map(id -> new Delete(kind, id)).toList();
                apply(removed);
            }
        }

        private void apply(List<Change> changes) throws SQLException {
            if (changes.isEmpty()) return;
            var operation = LegacySourceReader.identity("activation-draft/" + digest + "/" + batch++);
            var edit = new Edit(head, operation, actor, changes);
            var outcome = SourceEdits.write(connection, SourceEdits.prepare(edit, changes.size()), changes.size());
            if (outcome.kind() != OutcomeKind.APPLIED) throw new SQLException("Legacy draft merge rejected at " + head);
            head = outcome.committed().orElseThrow();
        }
    }

    private LegacyDraftReconciliation() {}
}
