package net.methanium.veiled.spatial.portal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.spatial.portal.PortalProjectionHeader.Address;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public record PortalProjectionPage(PortalProjectionKey key, Address address, Kind kind, byte[] bytes, List<String> proof) {
    public static final int MAX_ROWS = 512;
    public static final int MAX_BYTES = 4 + MAX_ROWS * 10;
    public enum Kind { GEOMETRY, POLICY, OVERLAY }
    public record Row(BlockPos lower, Direction exterior, Direction closedPanelFace, int flags) {
        public Row {
            lower = lower.immutable();
            if (flags < 0 || flags > 15) throw new IllegalArgumentException("Invalid portal page flags");
        }
        public static Row geometry(BlockPos lower, Direction exterior, Direction closedPanelFace) {
            if (exterior == null || closedPanelFace == null || !exterior.getAxis().isHorizontal()
                    || exterior.getAxis() != closedPanelFace.getAxis()) throw new IllegalArgumentException("Invalid portal geometry");
            return new Row(lower, exterior, closedPanelFace, 0);
        }
    }

    public PortalProjectionPage {
        Objects.requireNonNull(key);
        Objects.requireNonNull(address);
        Objects.requireNonNull(kind);
        if (bytes.length > MAX_BYTES || proof.size() > 63) throw new IllegalArgumentException("Portal page exceeds its allowance");
        bytes = bytes.clone();
        proof = List.copyOf(proof);
        proof.forEach(PackagePaths::requireHash);
    }

    @Override public byte[] bytes() { return bytes.clone(); }

    public boolean authenticated(PortalProjectionHeader header) {
        if (!key.equals(header.key()) || !header.coverage().contains(address)) return false;
        long count = header.coverage().pages();
        int height = count == 1 ? 0 : Long.SIZE - Long.numberOfLeadingZeros(count - 1);
        if (proof.size() != height) return false;
        long index = header.coverage().index(address);
        byte[] current = leaf(kind, address, index, bytes);
        for (var sibling : proof) {
            byte[] next = HexFormat.of().parseHex(sibling);
            current = (index & 1) == 0 ? PackageHashes.merkleBranch(current, next) : PackageHashes.merkleBranch(next, current);
            index >>>= 1;
        }
        var expected = switch (kind) {
            case GEOMETRY -> header.geometryRoot();
            case POLICY -> header.policyRoot();
            case OVERLAY -> header.overlayRoot();
        };
        return HexFormat.of().formatHex(current).equals(expected);
    }

    public static byte[] leaf(Kind kind, Address address, long index, byte[] bytes) {
        // Canonical empty leaves let sparse publishers share default subtrees.
        if (bytes.length == Integer.BYTES && ByteBuffer.wrap(bytes).getInt() == 0)
            return PackageHashes.merkleLeaf(new byte[]{(byte) kind.ordinal()});
        var input = ByteBuffer.allocate(1 + Long.BYTES + 3 * Integer.BYTES + bytes.length);
        input.put((byte) kind.ordinal()).putLong(index).putInt(address.x()).putInt(address.y()).putInt(address.z()).put(bytes);
        return PackageHashes.merkleLeaf(input.array());
    }

    public Map<BlockPos, Row> decode() throws IOException {
        var rows = new HashMap<BlockPos, Row>();
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int size = input.readInt();
            int width = kind == Kind.GEOMETRY ? 10 : 9;
            if (size < 0 || size > MAX_ROWS || bytes.length != Integer.BYTES + size * width)
                throw new IOException("Invalid portal page row allowance");
            for (int index = 0; index < size; index++) {
                var position = BlockPos.of(input.readLong());
                Row row;
                if (kind == Kind.GEOMETRY) {
                    int exterior = input.readUnsignedByte(), panel = input.readUnsignedByte();
                    if (exterior >= Direction.values().length || panel >= Direction.values().length) throw new IOException("Invalid portal page direction");
                    row = Row.geometry(position, Direction.values()[exterior], Direction.values()[panel]);
                } else {
                    int flags = input.readUnsignedByte();
                    if (flags > (kind == Kind.POLICY ? 15 : 1)) throw new IOException("Invalid portal page flags");
                    row = new Row(position, null, null, flags);
                }
                if (!Address.containing(position).equals(address) || rows.put(position, row) != null)
                    throw new IOException("Duplicate or misplaced portal page key");
            }
        } catch (IllegalArgumentException invalid) { throw new IOException("Invalid portal page row", invalid); }
        return Map.copyOf(rows);
    }

    public static byte[] encode(Kind kind, List<Row> rows) throws IOException {
        if (rows.size() > MAX_ROWS) throw new IOException("Portal page exceeds its row allowance");
        var encoded = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(encoded)) {
            output.writeInt(rows.size());
            for (var row : rows) {
                output.writeLong(row.lower().asLong());
                if (kind == Kind.GEOMETRY) {
                    Row.geometry(row.lower(), row.exterior(), row.closedPanelFace());
                    output.writeByte(row.exterior().ordinal());
                    output.writeByte(row.closedPanelFace().ordinal());
                } else {
                    if (row.flags() > (kind == Kind.POLICY ? 15 : 1)) throw new IOException("Invalid portal page flags");
                    output.writeByte(row.flags());
                }
            }
        }
        return encoded.toByteArray();
    }
}
