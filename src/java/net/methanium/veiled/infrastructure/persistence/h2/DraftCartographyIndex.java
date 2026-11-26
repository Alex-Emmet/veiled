package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class DraftCartographyIndex {
    static final String BLOCK_TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.cartography_block (
            map_id UUID NOT NULL,
            block_hash CHAR(64) NOT NULL,
            content BLOB NOT NULL,
            CONSTRAINT cartography_block_key PRIMARY KEY (map_id, block_hash),
            CONSTRAINT cartography_block_map FOREIGN KEY (map_id) REFERENCES public.map_catalog(map_id)
        )
        """;
    static final String SLOT_TABLE = """
        CREATE CACHED TABLE IF NOT EXISTS map_storage.cartography_slot (
            map_id UUID NOT NULL,
            page_id VARCHAR(80) NOT NULL,
            slot INTEGER NOT NULL,
            block_hash CHAR(64) NOT NULL,
            byte_count INTEGER NOT NULL,
            record_count INTEGER NOT NULL,
            tile_mask INTEGER NOT NULL,
            tile_bytes INTEGER NOT NULL,
            CONSTRAINT cartography_slot_key PRIMARY KEY (map_id, page_id, slot),
            CONSTRAINT cartography_slot_block FOREIGN KEY (map_id, block_hash)
                REFERENCES map_storage.cartography_block(map_id, block_hash)
        )
        """;

    static final int TILE_SIDE = CartographyLimits.PAGE_DIMENSION / PixelTile.SIZE;
    static final int STRIPE_TILES = 16;
    static final int STRIPES_PER_ROW = TILE_SIDE / STRIPE_TILES;
    private static final int KIND_SHIFT = 16;
    private static final int ORDINAL_MASK = (1 << KIND_SHIFT) - 1;
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final String DESCRIPTORS = """
        SELECT s.slot, s.block_hash, s.byte_count, s.record_count, s.tile_mask, s.tile_bytes
        FROM map_storage.cartography_slot s WHERE s.map_id = ? AND s.page_id = ? ORDER BY s.slot
        """;

    record Block(int slot, String hash, int bytes, int count, int mask, int tileBytes) {
        Block {
            int kind = slot >> KIND_SHIFT;
            int ordinal = slot & ORDINAL_MASK;
            int maximum = switch (kind) {
                case 0 -> 1;
                case 1 -> TILE_SIDE * STRIPES_PER_ROW;
                case 2 -> CartographyLimits.ELEMENTS;
                case 3 -> CartographyLimits.HOTSPOTS;
                case 4 -> CartographyLimits.WORLD_REGIONS;
                default -> 0;
            };
            if (ordinal >= maximum || !validDigest(hash) || bytes < 2 || bytes > DraftCartographyCodec.MAX_BLOCK_BYTES
                    || count < 1 || count > CartographyRows.ROWS_PER_BLOCK) {
                throw new IllegalArgumentException("Invalid cartography block index");
            }
            if (kind == 1) {
                if (mask < 1 || mask >= 1 << STRIPE_TILES || count != Integer.bitCount(mask)
                        || tileBytes < count * 6 || tileBytes > count * PixelTile.CELLS * 6) {
                    throw new IllegalArgumentException("Invalid cartography raster block index");
                }
            } else if (mask != 0 || tileBytes != 0 || kind == 0 && count != 1) {
                throw new IllegalArgumentException("Invalid cartography record block index");
            }
        }

        int kind() {
            return slot >> KIND_SHIFT;
        }

        int ordinal() {
            return slot & ORDINAL_MASK;
        }

        Block at(int slot) {
            return new Block(slot, hash, bytes, count, mask, tileBytes);
        }
    }

    record Loaded(Block block, byte[] payload) {}

    @FunctionalInterface
    interface BlockLoader<T> {
        T load(Loaded block) throws IOException;
    }

    private DraftCartographyIndex() {}

    static boolean validDigest(String hash) {
        return hash != null && HASH.matcher(hash).matches();
    }

    static int slot(int kind, int ordinal) {
        return (kind << KIND_SHIFT) | ordinal;
    }

    static Map<Integer, Block> entries(Connection connection, UUID map, String page) throws SQLException {
        var entries = new TreeMap<Integer, Block>();
        for (var block : Jdbc.rows(connection, DESCRIPTORS, DraftCartographyIndex::header, map, page)) {
            entries.put(block.slot(), block);
        }
        return entries;
    }

    static <T> List<T> open(Connection connection, UUID map, String page, BlockLoader<T> loader) throws SQLException {
        return Jdbc.rows(connection, """
            SELECT s.slot, s.block_hash, s.byte_count, s.record_count, s.tile_mask, s.tile_bytes, b.content
            FROM map_storage.cartography_slot s JOIN map_storage.cartography_block b
                ON s.map_id = b.map_id AND s.block_hash = b.block_hash
            WHERE s.map_id = ? AND s.page_id = ? ORDER BY s.slot
            """, row -> {
                var block = header(row);
                try (var content = row.getBinaryStream(7)) {
                    byte[] raw = content.readNBytes(block.bytes() + 1);
                    if (raw.length != block.bytes() || !PackageHashes.sha256(raw).equals(block.hash())) {
                        throw new IOException("Corrupt cartography block " + block.hash());
                    }
                    return loader.load(new Loaded(block, raw));
                } catch (IOException invalid) {
                    throw new SQLException("Could not read cartography block", invalid);
                }
            }, map, page);
    }

    static Block store(Connection connection, UUID map, int slot, byte[] raw, int count, int mask, int tileBytes) throws SQLException {
        var block = new Block(slot, PackageHashes.sha256(raw), raw.length, count, mask, tileBytes);
        Jdbc.update(connection, """
            INSERT INTO map_storage.cartography_block (map_id, block_hash, content)
            SELECT ?, ?, ? WHERE NOT EXISTS (
                SELECT 1 FROM map_storage.cartography_block WHERE map_id = ? AND block_hash = ?
            )
            """, map, block.hash(), raw, map, block.hash());
        return block;
    }

    static void replace(Connection connection, UUID map, String page, Map<Integer, Block> previous,
            Map<Integer, Block> next) throws SQLException {
        for (var block : next.values()) {
            if (block.equals(previous.get(block.slot()))) continue;
            Jdbc.update(connection, """
                MERGE INTO map_storage.cartography_slot (map_id, page_id, slot, block_hash, byte_count, record_count, tile_mask, tile_bytes)
                KEY (map_id, page_id, slot) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, map, page, block.slot(), block.hash(), block.bytes(), block.count(), block.mask(), block.tileBytes());
        }
        for (int slot : previous.keySet()) {
            if (next.containsKey(slot)) continue;
            Jdbc.update(connection, "DELETE FROM map_storage.cartography_slot WHERE map_id = ? AND page_id = ? AND slot = ?", map, page, slot);
        }
    }

    static void prune(Connection connection, UUID map, Collection<String> retained, Collection<String> previous) throws SQLException {
        for (String page : previous) {
            if (!retained.contains(page)) {
                Jdbc.update(connection, "DELETE FROM map_storage.cartography_slot WHERE map_id = ? AND page_id = ?", map, page);
            }
        }
        Jdbc.update(connection, """
            DELETE FROM map_storage.cartography_block b WHERE b.map_id = ? AND NOT EXISTS (
                SELECT 1 FROM map_storage.cartography_slot s WHERE s.map_id = b.map_id AND s.block_hash = b.block_hash
            )
            """, map);
    }

    static String digest(Collection<Block> blocks) throws IOException {
        var digest = PackageHashes.sha256Digest();
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            for (var block : blocks) {
                out.writeInt(block.slot());
                out.writeUTF(block.hash());
                out.writeInt(block.bytes());
                out.writeInt(block.count());
                out.writeInt(block.mask());
                out.writeInt(block.tileBytes());
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static Block header(ResultSet row) throws SQLException {
        return new Block(row.getInt(1), row.getString(2), row.getInt(3), row.getInt(4), row.getInt(5), row.getInt(6));
    }
}
