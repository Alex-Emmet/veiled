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
    static final String SLOT_TABLE = slotTable("cartography_slot", "slot INTEGER NOT NULL,", "slot");
    static final String INDEXED_SLOT_TABLE = slotTable("cartography_slot_indexed", """
        kind INTEGER NOT NULL,
        row_index BIGINT NOT NULL,
        column_index BIGINT NOT NULL,
        """, "kind, row_index, column_index");

    private static String slotTable(String table, String coordinates, String key) {
        return """
            CREATE CACHED TABLE IF NOT EXISTS map_storage.%1$s (
                map_id UUID NOT NULL,
                page_id VARCHAR(80) NOT NULL,
                %2$s
                block_hash CHAR(64) NOT NULL,
                byte_count INTEGER NOT NULL,
                record_count INTEGER NOT NULL,
                tile_mask INTEGER NOT NULL,
                tile_bytes INTEGER NOT NULL,
                CONSTRAINT %1$s_key PRIMARY KEY (map_id, page_id, %3$s),
                CONSTRAINT %1$s_block FOREIGN KEY (map_id, block_hash)
                    REFERENCES map_storage.cartography_block(map_id, block_hash)
            )
            """.formatted(table, coordinates, key);
    }

    static final int STRIPE_TILES = 16;
    static final int HISTORICAL = 0;
    static final int SPARSE = 1;
    private static final int HISTORICAL_STRIPES_PER_ROW = 16;
    private static final int KIND_SHIFT = 16;
    private static final int ORDINAL_MASK = (1 << KIND_SHIFT) - 1;
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    record Slot(int kind, long row, long column) implements Comparable<Slot> {
        Slot {
            if (kind < 0 || kind > 4 || row < 0 || column < 0 || kind != 1 && column != 0
                    || kind == 0 && row != 0) throw new IllegalArgumentException("Invalid cartography index slot");
        }

        static Slot historical(int key) {
            int kind = key >> KIND_SHIFT, ordinal = key & ORDINAL_MASK;
            int maximum = switch (kind) {
                case 0 -> 1;
                case 1 -> 256 * HISTORICAL_STRIPES_PER_ROW;
                case 2 -> CartographyLimits.ELEMENTS;
                case 3 -> CartographyLimits.HOTSPOTS;
                case 4 -> CartographyLimits.WORLD_REGIONS;
                default -> 0;
            };
            if (ordinal >= maximum) throw new IllegalArgumentException("Invalid historical cartography slot");
            return kind == 1 ? new Slot(kind, ordinal / HISTORICAL_STRIPES_PER_ROW, ordinal % HISTORICAL_STRIPES_PER_ROW)
                : new Slot(kind, ordinal, 0);
        }

        int historical() {
            long ordinal = kind == 1 ? Math.addExact(Math.multiplyExact(row, HISTORICAL_STRIPES_PER_ROW), column) : row;
            int key = (kind << KIND_SHIFT) | Math.toIntExact(ordinal);
            if (!equals(historical(key))) throw new IllegalArgumentException("Cartography slot exceeds historical layout");
            return key;
        }

        @Override public int compareTo(Slot other) {
            int type = Integer.compare(kind, other.kind);
            if (type != 0) return type;
            int line = Long.compare(row, other.row);
            return line == 0 ? Long.compare(column, other.column) : line;
        }
    }

    record Block(Slot slot, String hash, int bytes, int count, int mask, int tileBytes) {
        Block {
            int kind = slot.kind();
            if (!validDigest(hash) || bytes < 2 || bytes > DraftCartographyCodec.MAX_BLOCK_BYTES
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

        int kind() { return slot.kind(); }

        Block at(Slot next) {
            return new Block(next, hash, bytes, count, mask, tileBytes);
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

    static Slot slot(int kind, long ordinal) {
        return new Slot(kind, ordinal, 0);
    }

    private static String table(int layout) {
        return layout == HISTORICAL ? "map_storage.cartography_slot" : "map_storage.cartography_slot_indexed";
    }

    private static String select(int layout, boolean content) {
        String keys = layout == HISTORICAL ? "s.slot, 0, 0" : "s.kind, s.row_index, s.column_index";
        String join = content ? " JOIN map_storage.cartography_block b ON s.map_id = b.map_id AND s.block_hash = b.block_hash" : "";
        return "SELECT " + keys + ", s.block_hash, s.byte_count, s.record_count, s.tile_mask, s.tile_bytes"
            + (content ? ", b.content" : "") + " FROM " + table(layout) + " s" + join
            + " WHERE s.map_id = ? AND s.page_id = ? ORDER BY " + (layout == HISTORICAL ? "s.slot" : keys);
    }

    static Map<Slot, Block> entries(Connection connection, UUID map, String page, int layout) throws SQLException {
        var entries = new TreeMap<Slot, Block>();
        for (var block : Jdbc.rows(connection, select(layout, false), result -> header(result, layout), map, page)) {
            entries.put(block.slot(), block);
        }
        return entries;
    }

    static <T> List<T> open(Connection connection, UUID map, String page, int layout, BlockLoader<T> loader)
            throws SQLException {
        return Jdbc.rows(connection, select(layout, true), row -> {
            var block = header(row, layout);
            try (var content = row.getBinaryStream(9)) {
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

    static Block store(Connection connection, UUID map, Slot slot, byte[] raw, int count, int mask, int tileBytes,
            boolean persist) throws SQLException {
        var block = new Block(slot, PackageHashes.sha256(raw), raw.length, count, mask, tileBytes);
        if (!persist) return block;
        Jdbc.update(connection, """
            INSERT INTO map_storage.cartography_block (map_id, block_hash, content)
            SELECT ?, ?, ? WHERE NOT EXISTS (
                SELECT 1 FROM map_storage.cartography_block WHERE map_id = ? AND block_hash = ?
            )
            """, map, block.hash(), raw, map, block.hash());
        return block;
    }

    static void replace(Connection connection, UUID map, String page, Map<Slot, Block> previous,
            Map<Slot, Block> next, int before, int layout) throws SQLException {
        if (before != layout) {
            clearPage(connection, map, page, before);
            previous = Map.of();
        }
        for (var block : next.values()) {
            var slot = block.slot();
            if (block.equals(previous.get(slot))) continue;
            if (layout == HISTORICAL) {
                Jdbc.update(connection, """
                    MERGE INTO map_storage.cartography_slot (map_id, page_id, slot, block_hash, byte_count, record_count, tile_mask, tile_bytes)
                    KEY (map_id, page_id, slot) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, map, page, slot.historical(), block.hash(), block.bytes(), block.count(), block.mask(), block.tileBytes());
            } else {
                Jdbc.update(connection, """
                    MERGE INTO map_storage.cartography_slot_indexed
                        (map_id, page_id, kind, row_index, column_index, block_hash, byte_count, record_count, tile_mask, tile_bytes)
                    KEY (map_id, page_id, kind, row_index, column_index) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, map, page, slot.kind(), slot.row(), slot.column(), block.hash(), block.bytes(), block.count(),
                    block.mask(), block.tileBytes());
            }
        }
        for (var slot : previous.keySet()) {
            if (next.containsKey(slot)) continue;
            if (layout == HISTORICAL) {
                Jdbc.update(connection, "DELETE FROM map_storage.cartography_slot WHERE map_id = ? AND page_id = ? AND slot = ?",
                    map, page, slot.historical());
            } else {
                Jdbc.update(connection, """
                    DELETE FROM map_storage.cartography_slot_indexed
                    WHERE map_id = ? AND page_id = ? AND kind = ? AND row_index = ? AND column_index = ?
                    """, map, page, slot.kind(), slot.row(), slot.column());
            }
        }
    }

    private static void clearPage(Connection connection, UUID map, String page, int layout) throws SQLException {
        Jdbc.update(connection, "DELETE FROM " + table(layout) + " WHERE map_id = ? AND page_id = ?", map, page);
    }

    static void prune(Connection connection, UUID map, Collection<String> retained, Collection<String> previous) throws SQLException {
        for (String page : previous) {
            if (!retained.contains(page)) {
                clearPage(connection, map, page, HISTORICAL);
                clearPage(connection, map, page, SPARSE);
            }
        }
        Jdbc.update(connection, """
            DELETE FROM map_storage.cartography_block b WHERE b.map_id = ? AND NOT EXISTS (
                SELECT 1 FROM map_storage.cartography_slot s WHERE s.map_id = b.map_id AND s.block_hash = b.block_hash
            ) AND NOT EXISTS (
                SELECT 1 FROM map_storage.cartography_slot_indexed s WHERE s.map_id = b.map_id AND s.block_hash = b.block_hash
            )
            """, map);
    }

    static String digest(Collection<Block> blocks, int layout) throws IOException {
        var digest = PackageHashes.sha256Digest();
        try (var out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), digest))) {
            for (var block : blocks) {
                var slot = block.slot();
                if (layout == HISTORICAL) out.writeInt(slot.historical());
                else {
                    out.writeInt(slot.kind());
                    out.writeLong(slot.row());
                    out.writeLong(slot.column());
                }
                out.writeUTF(block.hash());
                out.writeInt(block.bytes());
                out.writeInt(block.count());
                out.writeInt(block.mask());
                out.writeInt(block.tileBytes());
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static Block header(ResultSet row, int layout) throws SQLException {
        var slot = layout == HISTORICAL ? Slot.historical(row.getInt(1)) : new Slot(row.getInt(1), row.getLong(2), row.getLong(3));
        return new Block(slot, row.getString(4), row.getInt(5), row.getInt(6), row.getInt(7), row.getInt(8));
    }
}
