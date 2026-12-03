package net.methanium.veiled.infrastructure.navigation.page;

import static net.methanium.veiled.infrastructure.navigation.page.PathAssetCodec.readId;
import static net.methanium.veiled.infrastructure.navigation.page.PathAssetCodec.readTarget;
import static net.methanium.veiled.infrastructure.navigation.page.PathAssetCodec.writeId;
import static net.methanium.veiled.infrastructure.navigation.page.PathAssetCodec.writeTarget;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Connection;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Point;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathNetwork.Terminal;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex.CorridorTransition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.validation.ValidationIssue;

public final class RoadWitnessSpool implements AutoCloseable {
    private static final int END = 0, POINT = 1, CONNECTION = 2, TERMINAL = 3, PROVEN_CONNECTION = 4, PROVEN_TERMINAL = 5;

    private final Path path;
    private final boolean stableDestinations;
    private final List<ValidationIssue> issues;

    private RoadWitnessSpool(Path path, boolean stableDestinations, List<ValidationIssue> issues) {
        this.path = path;
        this.stableDestinations = stableDestinations;
        this.issues = issues;
    }

    public static RoadWitnessSpool write(Path directory, boolean stableDestinations, PagedNavigationFile.PathProducer producer,
            Runnable checkpoint) throws IOException {
        var writer = open(directory, stableDestinations, checkpoint);
        try {
            return writer.finish(producer.compile(writer));
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(writer, failure);
            throw failure;
        }
    }

    public static Writer open(Path directory, boolean stableDestinations, Runnable checkpoint) throws IOException {
        var path = Files.createTempFile(directory, "road-witnesses-", ".tmp");
        try {
            return new Writer(path, new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path))),
                stableDestinations, checkpoint);
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(path), failure);
            throw failure;
        }
    }

    public List<ValidationIssue> replay(ShardedNavigationFile physical, PathNetworkCompiler.Output output, Runnable checkpoint)
            throws IOException {
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            while (true) {
                checkpoint.run();
                int kind = input.readUnsignedByte();
                if (kind == END) {
                    if (input.read() != -1) throw new IOException("Trailing staged road witness data");
                    return issues;
                }

                switch (kind) {
                    case POINT -> output.points(List.of(RoadPageCodec.readPoint(input)));
                    case CONNECTION, PROVEN_CONNECTION -> output.routedConnection(readId(input), RoadPageCodec.readPoint(input),
                        RoadPageCodec.readPoint(input), replaySteps(kind == PROVEN_CONNECTION, input, physical, checkpoint));
                    case TERMINAL, PROVEN_TERMINAL -> {
                        var point = RoadPageCodec.readPoint(input);
                        var target = readTarget(input);
                        if (stableDestinations) target = new PositionRegion(target.target(), readId(input));
                        var key = stableDestinations ? DestinationKey.authored(target) : DestinationKey.of(target);
                        output.routedTerminal(point, key, target, replaySteps(kind == PROVEN_TERMINAL, input, physical, checkpoint));
                    }
                    default -> throw new IOException("Unknown staged road witness record");
                }
            }
        }
    }

    private static PathNetworkCompiler.RouteSteps replaySteps(boolean proven, DataInputStream input,
            ShardedNavigationFile physical, Runnable checkpoint) {
        if (proven) return (PathNetworkCompiler.ProvenRouteSteps) sink -> replayRoute(true, input, physical, sink, checkpoint);
        return sink -> replayRoute(false, input, physical, (witness, piece, proof) -> sink.accept(witness, piece), checkpoint);
    }

    private static void replayRoute(boolean proven, DataInputStream input, ShardedNavigationFile physical,
            PathNetworkCompiler.ProvenRouteSink sink, Runnable checkpoint) throws IOException {
        while (input.readBoolean()) {
            checkpoint.run();
            var witness = readWitness(input);
            var proof = proven ? RoadCorridorProofCodec.readWitnessProof(input) : null;
            sink.accept(witness, physical.arc(witness, checkpoint).piece(), proof);
        }
    }

    private static PhysicalArcRef readWitness(DataInputStream input) throws IOException {
        return new PhysicalArcRef(ShardedNavigationPageCodec.readRef(input), input.readLong());
    }

    @Override public void close() throws IOException { Files.deleteIfExists(path); }

    public static final class Writer implements PathNetworkCompiler.ProvenWitnessOutput, AutoCloseable {
        private final Path path;
        private final DataOutputStream output;
        private final boolean stableDestinations;
        private final Runnable checkpoint;

        private Writer(Path path, DataOutputStream output, boolean stableDestinations, Runnable checkpoint) {
            this.path = path;
            this.output = output;
            this.stableDestinations = stableDestinations;
            this.checkpoint = checkpoint;
        }

        public RoadWitnessSpool finish(List<ValidationIssue> issues) throws IOException {
            output.writeByte(END);
            output.close();
            return new RoadWitnessSpool(path, stableDestinations, issues);
        }

        @Override public void close() throws IOException {
            ResourceCleanup.closeAndDelete(output, path);
        }

        @Override public void points(List<Point> points) throws IOException {
            for (var point : points) {
                checkpoint.run();
                output.writeByte(POINT);
                RoadPageCodec.writePoint(output, point);
            }
        }

        @Override public void routedConnection(UUID link, Point from, Point to, PathNetworkCompiler.RouteSteps steps)
                throws IOException {
            beginConnection(link, from, to);
            writeRoute(steps);
        }

        @Override public void beginConnection(UUID link, Point from, Point to) throws IOException {
            beginConnection(CONNECTION, link, from, to);
        }

        @Override public void beginProvenConnection(UUID link, Point from, Point to) throws IOException {
            beginConnection(PROVEN_CONNECTION, link, from, to);
        }

        private void beginConnection(int kind, UUID link, Point from, Point to) throws IOException {
            output.writeByte(kind);
            writeId(output, link);
            RoadPageCodec.writePoint(output, from);
            RoadPageCodec.writePoint(output, to);
        }

        @Override public void routedTerminal(Point point, DestinationKey destination, PositionRegion target,
                PathNetworkCompiler.RouteSteps steps) throws IOException {
            beginTerminal(point, destination, target);
            writeRoute(steps);
        }

        @Override public void beginTerminal(Point point, DestinationKey destination, PositionRegion target) throws IOException {
            beginTerminal(TERMINAL, point, destination, target);
        }

        @Override public void beginProvenTerminal(Point point, DestinationKey destination, PositionRegion target) throws IOException {
            beginTerminal(PROVEN_TERMINAL, point, destination, target);
        }

        private void beginTerminal(int kind, Point point, DestinationKey destination, PositionRegion target) throws IOException {
            var key = stableDestinations ? DestinationKey.authored(target) : DestinationKey.of(target);
            if (!key.equals(destination)) throw new IOException("Staged road witness destination differs from its target");

            output.writeByte(kind);
            RoadPageCodec.writePoint(output, point);
            writeTarget(output, target);
            if (stableDestinations) writeId(output, target.objectId());
        }

        private void writeRoute(PathNetworkCompiler.RouteSteps steps) throws IOException {
            steps.writeWitnesses(this);
            endRoute();
        }

        @Override public void accept(PhysicalArcRef witness) throws IOException {
            checkpoint.run();
            output.writeBoolean(true);
            ShardedNavigationPageCodec.writeRef(output, witness.from());
            output.writeLong(witness.outgoingOrdinal());
        }

        @Override public void accept(PhysicalArcRef witness, CorridorTransition proof) throws IOException {
            accept(witness);
            RoadCorridorProofCodec.writeWitnessProof(output, proof);
        }

        @Override public void endRoute() throws IOException {
            output.writeBoolean(false);
        }

        @Override public void connection(Connection route) throws IOException {
            throw new IOException("Staged road connection requires physical witnesses");
        }

        @Override public void terminal(Terminal route) throws IOException {
            throw new IOException("Staged road approach requires physical witnesses");
        }
    }
}
