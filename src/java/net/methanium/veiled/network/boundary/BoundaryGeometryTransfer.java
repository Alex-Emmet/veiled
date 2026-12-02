package net.methanium.veiled.network.boundary;

import io.netty.buffer.Unpooled;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import net.methanium.veiled.network.payload.spatial.BoundaryManifestPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPagePayload;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.spatial.BoundaryUpdate;
import net.minecraft.network.FriendlyByteBuf;

public record BoundaryGeometryTransfer(BoundaryManifestPayload manifest, List<BoundaryPagePayload> pages) {
    public static final int PAGE_BYTES = 12 * 1024;
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    public static final int MAX_AUTHORED_POLYGON_VERTICES = (MAX_BYTES - 1024) / (2 * Double.BYTES);

    public static BoundaryGeometryTransfer encode(BoundaryUpdate update) {
        if (!BoundaryGeometryContract.V2.equals(update.snapshot().contract()))
            throw new IllegalArgumentException("Unsupported paged boundary contract");
        var buffer = new FriendlyByteBuf(Unpooled.buffer(PAGE_BYTES, MAX_BYTES));
        try {
            BoundaryCodecs.writeSnapshot(buffer, update.snapshot(), false);
            var digest = sha256();
            var chunks = new ArrayList<byte[]>();
            int length = buffer.readableBytes();
            while (buffer.isReadable()) {
                byte[] bytes = new byte[Math.min(PAGE_BYTES, buffer.readableBytes())];
                buffer.readBytes(bytes);
                digest.update(bytes);
                chunks.add(bytes);
            }
            var manifest = new BoundaryManifestPayload(update.contextId(), update.contextSequence(), update.boundaryRevision(),
                update.snapshot().contract().compilerVersion(), HexFormat.of().formatHex(digest.digest()), length);
            var pages = new ArrayList<BoundaryPagePayload>(chunks.size());
            for (int index = 0; index < chunks.size(); index++)
                pages.add(new BoundaryPagePayload(manifest, index, chunks.get(index)));
            return new BoundaryGeometryTransfer(manifest, List.copyOf(pages));
        } finally {
            buffer.release();
        }
    }

    public static BoundaryUpdate decode(BoundaryManifestPayload manifest, byte[][] pages) {
        if (pages.length != manifest.pageCount()) throw new IllegalArgumentException("Incomplete boundary geometry");
        var digest = sha256();
        var buffer = Unpooled.compositeBuffer(pages.length);
        try {
            for (int index = 0; index < pages.length; index++) {
                byte[] page = pages[index];
                if (page == null || page.length != manifest.pageLength(index))
                    throw new IllegalArgumentException("Invalid boundary geometry page length");
                digest.update(page);
                buffer.addComponent(true, Unpooled.wrappedBuffer(page));
            }
            if (!manifest.digest().equals(HexFormat.of().formatHex(digest.digest())))
                throw new IllegalArgumentException("Boundary geometry digest mismatch");
            var snapshot = BoundaryCodecs.readSnapshot(new FriendlyByteBuf(buffer), false);
            if (buffer.isReadable()) throw new IllegalArgumentException("Trailing boundary geometry bytes");
            return new BoundaryUpdate(manifest.contextId(), manifest.contextSequence(), manifest.boundaryRevision(), snapshot);
        } finally {
            buffer.release();
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
