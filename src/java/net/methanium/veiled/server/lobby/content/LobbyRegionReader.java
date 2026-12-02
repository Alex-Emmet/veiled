package net.methanium.veiled.server.lobby.content;

import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.BitSet;
import java.util.Set;
import java.util.regex.Pattern;

final class LobbyRegionReader {
    static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    static final Pattern EXTERNAL = Pattern.compile("c\\.(-?\\d+)\\.(-?\\d+)\\.mcc");
    private static final int SECTOR = 4096;
    private static final int CHUNKS_PER_AXIS = 32;
    private static final int MAX_CHUNK_BYTES = 16 * 1024 * 1024;

    @FunctionalInterface
    interface ChunkReader {
        void scan(CompoundTag chunk, long decodedBytes) throws IOException;
    }

    private LobbyRegionReader() {}

    static void scan(Path region, Set<Path> external, IoCancellation cancellation, ChunkReader reader) throws IOException {
        var name = REGION.matcher(region.getFileName().toString());
        if (!name.matches()) throw new IOException("Invalid region name " + region);
        int regionX;
        int regionZ;
        try {
            regionX = Math.multiplyExact(Integer.parseInt(name.group(1)), CHUNKS_PER_AXIS);
            regionZ = Math.multiplyExact(Integer.parseInt(name.group(2)), CHUNKS_PER_AXIS);
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IOException("Invalid region coordinates " + region, invalid);
        }
        try (var file = FileChannel.open(region, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = file.size();
            if (size == 0) return;
            if (size < SECTOR * 2 || size > 1L << 36) throw new IOException("Invalid region size " + region);
            var offsets = read(file, 0, SECTOR).asIntBuffer();
            var reserved = new BitSet();
            reserved.set(0, 2);
            for (int index = 0; offsets.hasRemaining(); index++) {
                cancellation.check();
                int offset = offsets.get();
                if (offset == 0) continue;

                int start = offset >>> 8;
                int sectors = offset & 255;
                if (start < 2 || sectors == 0 || (long) start * SECTOR + 5 > size) {
                    throw new IOException("Invalid chunk sector in " + region);
                }
                int used = reserved.nextSetBit(start);
                if (used >= 0 && used < start + sectors) throw new IOException("Overlapping region chunks in " + region);
                reserved.set(start, start + sectors);
                long position = (long) start * SECTOR;
                var header = read(file, position, 5);
                int length = header.getInt();
                int flags = Byte.toUnsignedInt(header.get());
                boolean storedExternally = (flags & 128) != 0;
                var compression = RegionFileVersion.fromId(flags & 127);
                if (compression == null || compression == RegionFileVersion.VERSION_CUSTOM || length < 1
                        || length > sectors * SECTOR - 4 || position + 4 + length > size) {
                    throw new IOException("Invalid region chunk header in " + region);
                }
                if (storedExternally) {
                    var filename = "c." + (regionX + index % CHUNKS_PER_AXIS)
                        + "." + (regionZ + index / CHUNKS_PER_AXIS) + ".mcc";
                    var chunk = region.resolveSibling(filename);
                    if (length != 1 || !external.remove(chunk) || Files.size(chunk) > MAX_CHUNK_BYTES) {
                        throw new IOException("Unproven external region chunk " + chunk);
                    }
                    try (var stream = Files.newInputStream(chunk, LinkOption.NOFOLLOW_LINKS)) {
                        scanChunk(stream, compression, cancellation, reader);
                    }
                } else {
                    var raw = read(file, position + 5, length - 1);
                    scanChunk(new ByteArrayInputStream(raw.array()), compression, cancellation, reader);
                }
            }
        }
    }

    private static ByteBuffer read(FileChannel channel, long position, int length) throws IOException {
        var bytes = ByteBuffer.allocate(length);
        while (bytes.hasRemaining()) {
            if (channel.read(bytes, position + bytes.position()) < 0) throw new IOException("Truncated region file");
        }
        return bytes.flip();
    }

    private static void scanChunk(InputStream input, RegionFileVersion compression, IoCancellation cancellation,
            ChunkReader reader) throws IOException {
        try (var data = new DataInputStream(new CancellationInputStream(compression.wrap(input), cancellation::check))) {
            var account = new NbtAccounter(MAX_CHUNK_BYTES, 64);
            var chunk = NbtIo.read(data, account);
            if (data.read() != -1) throw new IOException("Trailing data in region chunk");
            reader.scan(chunk, account.getUsage());
        } catch (net.minecraft.nbt.NbtAccounterException | net.minecraft.nbt.ReportedNbtException invalid) {
            throw new IOException("Invalid or oversized region chunk NBT", invalid);
        }
    }
}
