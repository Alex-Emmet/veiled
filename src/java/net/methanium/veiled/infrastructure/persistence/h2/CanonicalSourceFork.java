package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.validation.PathSourceValidation;

final class CanonicalSourceFork {
    static final Allowance PAGE = new Allowance(256, 1024 * 1024, 512);
    private final H2SourceDatabase database;
    private final UUID operation;
    private final UUID actor;
    private final ArrayList<Change> changes = new ArrayList<>(PAGE.rows());
    private Revision target;
    private long batch;

    private CanonicalSourceFork(H2SourceDatabase database, UUID operation, UUID actor) throws SQLException {
        this.database = database;
        this.operation = operation;
        this.actor = actor;
        database.read(connection -> H2Transactions.write(connection, tx -> {
            UUID existing = Jdbc.one(tx, "SELECT map_id FROM map_catalog WHERE map_id = ?", row -> row.getObject(1, UUID.class), operation);
            if (existing == null) H2PathSourceRepository.insertMap(tx, operation);
            return null;
        }));
        target = new Revision(operation, 0);
    }

    static Revision copy(H2SourceDatabase database, View source, UUID operation, UUID actor,
            IoCancellation cancellation) throws IOException, SQLException {
        var sink = new CanonicalSourceFork(database, operation, actor);
        new PathSourceScan<>(source.revision(), source::points, PAGE).visitRows(cancellation::check,
            value -> sink.append(new Point(value)));
        new PathSourceScan<>(source.revision(), source::destinations, PAGE).visitRows(cancellation::check, value -> {
            sink.append(value);
            sink.append(source.policy(value.id()).orElseThrow(() -> new IOException("Destination policy is missing")));
        });
        new PathSourceScan<>(source.revision(), source::links, PAGE).visitRows(cancellation::check,
            value -> sink.append(new Link(value)));
        new PathSourceScan<>(source.revision(), source::approaches, PAGE).visitRows(cancellation::check, sink::append);
        cancellation.check();
        sink.flush();
        try (var copied = database.repository().pin(sink.target)) {
            PathSourceValidation.validate(copied, PAGE, cancellation::check);
        }
        return sink.target;
    }

    private void append(Value value) throws IOException {
        changes.add(new Put(value));
        if (changes.size() == PAGE.rows()) flush();
    }

    private void flush() throws IOException {
        if (changes.isEmpty()) return;
        UUID batchId = LegacySourceReader.identity("fork/" + operation + "/" + batch);
        var edit = new Edit(target, batchId, actor, changes);
        var attempt = database.repository().edit(edit, PAGE.rows());
        var outcome = attempt instanceof Confirmed confirmed ? confirmed.outcome()
            : database.repository().outcome(edit).orElseThrow(() -> new IOException("Fork batch commit is uncertain"));
        if (outcome.kind() != OutcomeKind.APPLIED) throw new IOException("Fork batch was rejected");
        target = outcome.committed().orElseThrow();
        changes.clear();
        batch++;
    }
}
