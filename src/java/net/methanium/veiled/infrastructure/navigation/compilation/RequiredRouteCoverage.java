package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex.key;
import static net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex.number;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompileSteps.Step;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationScratchIndex;
import net.methanium.veiled.map.persistence.AuthoredNavigation.BaselineAccess;
import net.methanium.veiled.map.persistence.AuthoredNavigation.OriginKind;
import net.methanium.veiled.map.persistence.AuthoredNavigation.OriginMember;
import net.methanium.veiled.map.persistence.AuthoredNavigation.RequiredRoute;
import net.methanium.veiled.map.persistence.AuthoredNavigation.Row;
import net.methanium.veiled.map.persistence.PathSourceRepository.Allowance;
import net.methanium.veiled.map.persistence.PathSourceRepository.Kind;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.persistence.PathSourceScan;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.validation.ValidationIssue;
import org.h2.mvstore.MVMap;

final class RequiredRouteCoverage {
    private static final Allowance PAGE = new Allowance(64, 64 * 1024, 128);
    private static final byte[] PRESENT = new byte[0];

    private final View source;
    private final NavigationCompileSteps<?> work;
    private final NavigationScratchIndex index;
    private final Consumer<ValidationIssue> issueSink;
    private final MVMap<String, byte[]> requirements, incoming, terminalStarts, reached, frontier;
    private long next, pending;

    RequiredRouteCoverage(View source, NavigationCompileSteps<?> work, NavigationScratchIndex index,
            Consumer<ValidationIssue> issueSink) {
        this.source = source;
        this.work = work;
        this.index = index;
        this.issueSink = issueSink;
        requirements = index.map("required-routes");
        incoming = index.map("permitted-predecessors");
        terminalStarts = index.map("permitted-terminal-starts");
        reached = index.map("required-coverage-visited");
        frontier = index.map("required-coverage-frontier");
    }

    void register(RequiredRoute route) throws IOException {
        if (!BaselineAccess.PORTAL_FREE_V1.digest().equals(route.baselineAccessDigest())) {
            error(route, "required_route_unsupported_baseline", route.baselineAccessDigest());
        } else if (source.authored(Kind.ORIGIN_DOMAIN, route.domainId()).isEmpty() || source.destination(route.destinationId()).isEmpty()) {
            error(route, "required_route_missing_definition", route.domainId().toString());
        } else {
            var bytes = ByteBuffer.allocate(48);
            putId(bytes, route.id());
            putId(bytes, route.domainId());
            putId(bytes, route.destinationId());
            if (requirements.putIfAbsent(key(route.destinationId()) + key(route.id()), bytes.array()) != null)
                throw new IOException("Repeated required navigation route " + route.id());
            index.changed();
        }
    }

    boolean active() { return !requirements.isEmpty(); }

    void connection(UUID from, UUID to) {
        incoming.put(key(to) + key(from), idBytes(from));
        index.changed();
    }

    void terminal(UUID destination, UUID from) {
        terminalStarts.put(key(destination) + key(from), idBytes(from));
        index.changed();
    }

    void verify(Step done) throws IOException {
        verifyNext(requirements.keyIterator(null), null, done);
    }

    private void verifyNext(Iterator<String> records, UUID closedDestination, Step done) throws IOException {
        if (!records.hasNext()) {
            done.run();
            return;
        }

        var bytes = ByteBuffer.wrap(requirements.get(records.next()));
        var route = new RequiredRoute(readId(bytes), readId(bytes), readId(bytes), BaselineAccess.PORTAL_FREE_V1.digest());
        var destination = route.destinationId();
        Step following = () -> work.io(() -> verifyNext(records, destination, done));
        Step origins = () -> new OriginCheck(route, following).read();
        if (destination.equals(closedDestination)) {
            origins.run();
        } else {
            index.clear(reached);
            index.clear(frontier);
            next = pending = 0;
            enqueuePage(terminalStarts, key(destination), terminalStarts.keyIterator(key(destination)), () -> traverse(origins));
        }
    }

    private void traverse(Step done) throws IOException {
        if (next == pending) {
            done.run();
            return;
        }

        var successor = key(readId(ByteBuffer.wrap(frontier.remove(number(next++)))));
        index.changed();
        enqueuePage(incoming, successor, incoming.keyIterator(successor), () -> work.io(() -> traverse(done)));
    }

    private void enqueuePage(MVMap<String, byte[]> graph, String prefix, Iterator<String> cursor, Step done)
            throws IOException {
        for (int count = 0; count < PAGE.rows() && cursor.hasNext(); count++) {
            var entry = cursor.next();
            if (!entry.startsWith(prefix)) {
                done.run();
                return;
            }

            var value = graph.get(entry);
            var point = key(readId(ByteBuffer.wrap(value)));
            if (reached.putIfAbsent(point, PRESENT) == null) {
                frontier.put(number(pending), value);
                pending = Math.incrementExact(pending);
                index.changed();
            }
        }
        if (cursor.hasNext()) work.io(() -> enqueuePage(graph, prefix, cursor, done));
        else done.run();
    }

    private final class OriginCheck {
        private final RequiredRoute route;
        private final Step done;
        private final PathSourceScan<Row> scan;
        private UUID firstEntry, firstUnreachable;
        private long unreachable;
        private boolean found;

        OriginCheck(RequiredRoute route, Step done) {
            this.route = route;
            this.done = done;
            scan = new PathSourceScan<>(source.revision(),
                (after, allowance) -> source.authored(Kind.ORIGIN_MEMBER, route.domainId(), after, allowance), PAGE);
        }

        void read() throws IOException {
            for (var row : scan.nextPage()) {
                if (!(row instanceof OriginMember member) || !member.domainId().equals(route.domainId()))
                    throw new IOException("Invalid required navigation origin membership");
                found = true;
                var origin = member.originId();
                if (member.originKind() == OriginKind.ENTRY_REGION) {
                    if (firstEntry == null) firstEntry = origin;
                } else if (!reached.containsKey(key(origin))) {
                    if (firstUnreachable == null) firstUnreachable = origin;
                    unreachable = Math.incrementExact(unreachable);
                }
            }
            if (!scan.exhausted()) {
                work.io(this::read);
                return;
            }

            if (!found) error(route, "required_route_empty_origin_domain", route.domainId().toString());
            if (firstEntry != null) error(route, "required_route_entry_region_unsupported", firstEntry.toString());
            if (firstUnreachable != null)
                error(route, "required_route_unreachable", Long.toString(unreachable), firstUnreachable.toString());
            done.run();
        }
    }

    private void error(RequiredRoute route, String code, String... details) {
        var arguments = new ArrayList<>(List.of(route.id().toString(), route.destinationId().toString()));
        arguments.addAll(List.of(details));
        issueSink.accept(new ValidationIssue(IssueSeverity.ERROR, "map.paths." + code, "paths.requirement." + route.id(),
            arguments, null, new PathIssueSubject.Requirement(route.id(), route.destinationId())));
    }

    private static byte[] idBytes(UUID id) {
        return putId(ByteBuffer.allocate(16), id).array();
    }

    private static ByteBuffer putId(ByteBuffer buffer, UUID id) {
        return buffer.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
    }

    private static UUID readId(ByteBuffer buffer) {
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
