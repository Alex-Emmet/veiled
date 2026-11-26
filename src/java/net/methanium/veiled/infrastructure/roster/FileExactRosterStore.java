package net.methanium.veiled.infrastructure.roster;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.methanium.veiled.game.content.role.roster.calibration.ExactRosterStore;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;

public final class FileExactRosterStore implements ExactRosterStore {
    private static final int BUCKETS = 1 << 16;
    private static final long HEADER_BYTES = (long) BUCKETS * Long.BYTES;
    private static final long NEXT_GROUP = 2L * Long.BYTES;
    private static final long FIRST_VARIANT = NEXT_GROUP + Long.BYTES;
    private static final long LAST_VARIANT = FIRST_VARIANT + Long.BYTES;
    private static final long VARIANT_COUNT = LAST_VARIANT + Long.BYTES;
    private static final long GROUP_KEY = VARIANT_COUNT + Integer.BYTES + Double.BYTES;
    private static final long VARIANT_NEXT = 2L * Long.BYTES;
    private static final long VARIANT_KEY = VARIANT_NEXT + Long.BYTES;

    private final RosterSpillBuffer file;
    private final Path path;
    private final Runnable checkCancellation;
    private long firstGroup;
    private long lastGroup;

    public FileExactRosterStore(Runnable checkCancellation) {
        this.checkCancellation = checkCancellation;
        checkCancellation.run();
        try {
            path = Files.createTempFile("veiled-roster-", ".bin");
            try {
                file = new RosterSpillBuffer(path);
            } catch (IOException failure) {
                Files.delete(path);
                throw failure;
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot open exact roster store", failure);
        }
    }

    @Override
    public void append(String canonicalKey, String realizationKey, double weight, Realization realization) {
        try {
            long group = find(canonicalKey, 0);
            if (group == 0) group = addGroup(canonicalKey, weight);
            if (find(realizationKey, group) == 0) addVariant(group, realizationKey, realization);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot write exact roster store", failure);
        }
    }

    private long find(String key, long group) throws IOException {
        for (long offset = readLink(bucket(key, group)); offset != 0; ) {
            checkCancellation.run();
            file.seek(offset);
            long next = file.input.readLong();
            long parent = file.input.readLong();
            if (parent == group) {
                file.seek(offset + (group == 0 ? GROUP_KEY : VARIANT_KEY));
                if (key.equals(file.input.readUTF())) return offset;
            }
            offset = next;
        }
        return 0;
    }

    private long addGroup(String key, double weight) throws IOException {
        long bucket = bucket(key, 0);
        long previous = readLink(bucket);
        long offset = Math.max(HEADER_BYTES, file.length());
        file.seek(offset);
        file.output.writeLong(previous);
        file.output.write(new byte[4 * Long.BYTES + Integer.BYTES]);
        file.output.writeDouble(weight);
        file.output.writeUTF(key);
        writeLink(bucket, offset);

        if (lastGroup == 0) firstGroup = offset;
        else writeLink(lastGroup + NEXT_GROUP, offset);
        lastGroup = offset;
        return offset;
    }

    private void addVariant(long group, String key, Realization realization) throws IOException {
        long bucket = bucket(key, group);
        long previous = readLink(bucket);
        long tail = readLink(group + LAST_VARIANT);
        file.seek(group + VARIANT_COUNT);
        int count = Math.incrementExact(file.input.readInt());

        long offset = file.length();
        file.seek(offset);
        file.output.writeLong(previous);
        file.output.writeLong(group);
        file.output.writeLong(0);
        file.output.writeUTF(key);
        var counts = realization.counts();
        file.output.writeInt(counts.villagers());
        file.output.writeInt(counts.burdeners());
        file.output.writeInt(counts.accomplices());
        file.output.writeInt(counts.instigators());
        file.output.writeInt(counts.neutrals());
        file.output.writeInt(realization.roles().size());
        for (String role : realization.roles()) file.output.writeUTF(role);

        writeLink(bucket, offset);
        if (tail == 0) writeLink(group + FIRST_VARIANT, offset);
        else writeLink(tail + VARIANT_NEXT, offset);
        writeLink(group + LAST_VARIANT, offset);
        file.seek(group + VARIANT_COUNT);
        file.output.writeInt(count);
    }

    private static long bucket(String key, long group) {
        int hash = key.hashCode() ^ Long.hashCode(group);
        return (long) ((hash ^ (hash >>> 16)) & (BUCKETS - 1)) * Long.BYTES;
    }

    private long readLink(long offset) throws IOException {
        if (offset >= file.length()) return 0;
        file.seek(offset);
        return file.input.readLong();
    }

    private void writeLink(long position, long target) throws IOException {
        file.seek(position);
        file.output.writeLong(target);
    }

    @Override
    public Stream<? extends Group> groups() {
        return Stream.iterate(firstGroup, offset -> offset != 0, offset -> {
            try {
                return readLink(offset + NEXT_GROUP);
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot read exact roster index", failure);
            }
        }).map(this::readGroup);
    }

    private Group readGroup(long offset) {
        checkCancellation.run();
        try {
            file.seek(offset + FIRST_VARIANT);
            long first = file.input.readLong();
            file.input.readLong();
            int count = file.input.readInt();
            double weight = file.input.readDouble();
            return new Group() {
                @Override public double weight() { return weight; }
                @Override public int realizationCount() { return count; }

                @Override
                public Realization realization(int ordinal) {
                    if (ordinal < 0 || ordinal >= count) throw new IndexOutOfBoundsException(ordinal);
                    return readVariant(first, ordinal);
                }
            };
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read exact roster group", failure);
        }
    }

    private Realization readVariant(long offset, int ordinal) {
        try {
            for (int index = 0; ; index++) {
                checkCancellation.run();
                file.seek(offset + VARIANT_NEXT);
                offset = file.input.readLong();
                if (index == ordinal) break;
            }
            file.input.readUTF();
            var counts = new RosterCounts(file.input.readInt(), file.input.readInt(), file.input.readInt(), file.input.readInt(), file.input.readInt());
            int size = file.input.readInt();
            var roles = new ArrayList<String>(size);
            for (int index = 0; index < size; index++) roles.add(file.input.readUTF());
            return new Realization(List.copyOf(roles), counts);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read exact roster realization", failure);
        }
    }

    @Override
    public void close() {
        try {
            try {
                file.close();
            } finally {
                Files.deleteIfExists(path);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot remove exact roster store", failure);
        }
    }
}
