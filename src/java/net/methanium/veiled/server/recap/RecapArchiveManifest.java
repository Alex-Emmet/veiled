package net.methanium.veiled.server.recap;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.presentation.recap.model.RecapKey;

record RecapArchiveManifest(RecapKey key, long revision, long sequence, long generation,
        long terminalFact, long outcomeFact, long evaluatedAfterFact, long committedMillis, Team winner, boolean aborted,
        FileReceipt audience, FileReceipt legacy, FileReceipt projection, FileReceipt facts, FileReceipt observer, Map<String, RecapArchiveSectionFile.Descriptor> sections) {
    private static final int MAGIC = 0x56524341;
    private static final int FORMAT = 3;
    static final String FILE = "manifest.bin";

    static final class LegacyFormatException extends IOException {
        LegacyFormatException() {
            super("Recap archive manifest format 1 is no longer supported");
        }
    }

    record FileReceipt(long bytes, String hash) {
        FileReceipt {
            if (bytes < 0 || hash == null || !hash.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid recap file receipt");
            }
        }

        static FileReceipt create(Path path) throws IOException {
            return new FileReceipt(Files.size(path), RecapArchiveSectionFile.hash(path));
        }

        void verify(Path path) throws IOException {
            if (Files.size(path) != bytes || !RecapArchiveSectionFile.hash(path).equals(hash)) {
                throw new IOException("Recap file receipt mismatch: " + path.getFileName());
            }
        }
    }

    RecapArchiveManifest {
        if (key == null || revision < 0 || sequence < 1 || generation < 0 || terminalFact < 0
                || outcomeFact < 0 || outcomeFact > terminalFact || evaluatedAfterFact < 0 || evaluatedAfterFact > terminalFact
                || committedMillis < 0 || winner == null || audience == null || projection == null
                || legacy != null && (legacy.bytes() == 0 || legacy.bytes() > RecapProtocol.LIMITS.maxTotalBytes())) {
            throw new IllegalArgumentException("Invalid recap manifest");
        }
        sections = Map.copyOf(sections);
    }

    void write(Path directory) throws IOException {
        Path file = directory.resolve(FILE);
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
            out.writeInt(MAGIC);
            out.writeInt(FORMAT);
            uuid(out, key.roomEpoch());
            uuid(out, key.matchId());
            out.writeLong(revision);
            out.writeLong(sequence);
            out.writeLong(generation);
            out.writeLong(terminalFact);
            out.writeLong(outcomeFact);
            out.writeLong(evaluatedAfterFact);
            out.writeLong(committedMillis);
            out.writeByte(winner.ordinal());
            out.writeBoolean(aborted);
            receipt(out, audience);
            out.writeBoolean(legacy != null);
            if (legacy != null) receipt(out, legacy);
            receipt(out, projection);
            out.writeBoolean(facts != null);
            if (facts != null) receipt(out, facts);
            out.writeBoolean(observer != null);
            if (observer != null) receipt(out, observer);
            out.writeInt(sections.size());
            for (var entry : new TreeMap<>(sections).entrySet()) {
                out.writeUTF(entry.getKey());
                var section = entry.getValue();
                out.writeLong(section.rows());
                out.writeLong(section.pages());
                out.writeLong(section.bytes());
                hash(out, section.indexHash());
            }
        }
        DurableFiles.forceFile(file);
    }

    static RecapArchiveManifest read(Path directory, Set<String> supportedSections) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(directory.resolve(FILE))))) {
            if (in.readInt() != MAGIC) throw new IOException("Unsupported recap archive manifest");
            int format = in.readInt();
            if (format == 1) throw new LegacyFormatException();
            if (format != 2 && format != FORMAT) throw new IOException("Unsupported recap archive manifest");
            var key = new RecapKey(uuid(in), uuid(in));
            long revision = in.readLong(), sequence = in.readLong(), generation = in.readLong();
            long terminalFact = in.readLong(), outcomeFact = in.readLong(), evaluatedAfterFact = in.readLong();
            long committedMillis = in.readLong();
            int team = in.readUnsignedByte();
            if (team >= Team.values().length) throw new IOException("Invalid recap winning team");
            boolean aborted = in.readBoolean();
            var audience = receipt(in);
            var legacy = in.readBoolean() ? receipt(in) : null;
            var projection = receipt(in);
            var facts = format >= 3 && in.readBoolean() ? receipt(in) : null;
            var observer = format >= 3 && in.readBoolean() ? receipt(in) : null;
            int sectionCount = in.readInt();
            if (sectionCount != supportedSections.size()) throw new IOException("Invalid recap section directory");
            var sections = new TreeMap<String, RecapArchiveSectionFile.Descriptor>();
            for (int i = 0; i < sectionCount; i++) {
                String id = in.readUTF();
                if (!supportedSections.contains(id)) throw new IOException("Unknown recap archive section");
                var section = new RecapArchiveSectionFile.Descriptor(in.readLong(), in.readLong(), in.readLong(), hash(in));
                if (sections.put(id, section) != null) throw new IOException("Duplicate recap archive section");
            }
            if (in.read() != -1) throw new IOException("Trailing recap manifest bytes");
            return new RecapArchiveManifest(key, revision, sequence, generation, terminalFact, outcomeFact,
                evaluatedAfterFact, committedMillis, Team.values()[team], aborted, audience, legacy, projection, facts, observer, sections);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IOException("Invalid recap archive manifest", invalid);
        }
    }

    long totalBytes(Path directory) throws IOException {
        long bytes = Math.addExact(Files.size(directory.resolve(FILE)), Math.addExact(audience.bytes(), projection.bytes()));
        if (legacy != null) bytes = Math.addExact(bytes, legacy.bytes());
        if (facts != null) bytes = Math.addExact(bytes, facts.bytes());
        for (var section : sections.values()) {
            bytes = Math.addExact(bytes, section.bytes());
            bytes = Math.addExact(bytes, section.indexBytes());
        }
        return bytes;
    }

    private static void receipt(DataOutputStream out, FileReceipt receipt) throws IOException {
        out.writeLong(receipt.bytes());
        hash(out, receipt.hash());
    }

    private static FileReceipt receipt(DataInputStream in) throws IOException {
        return new FileReceipt(in.readLong(), hash(in));
    }

    static void uuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    static UUID uuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void hash(DataOutputStream out, String hex) throws IOException {
        out.write(HexFormat.of().parseHex(hex));
    }

    private static String hash(DataInputStream in) throws IOException {
        byte[] hash = in.readNBytes(32);
        if (hash.length != 32) throw new EOFException("Truncated recap hash");
        return HexFormat.of().formatHex(hash);
    }
}
