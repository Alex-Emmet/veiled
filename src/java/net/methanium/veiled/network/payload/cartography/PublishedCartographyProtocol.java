package net.methanium.veiled.network.payload.cartography;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry;
import net.methanium.veiled.network.view.cartography.CartographyDocumentKey;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class PublishedCartographyProtocol {
    public static final int PAGE_SIZE = 16;
    private static final int MAX_PAGE_ROW_BYTES = PAGE_SIZE * 6144;
    private PublishedCartographyProtocol() {}
    public enum PageStatus { AVAILABLE, STALE, UNAVAILABLE }

    public record CatalogueRequest(UUID epoch, UUID requestId, long revision, String cursor, String search, MapFamilyKey family)
            implements CustomPacketPayload {
        public CatalogueRequest {
            if (revision < -1 || search.length() > 128 || search.codePoints().anyMatch(Character::isISOControl)
                    || cursor != null && (revision < 0 || !validCursor(cursor))) {
                throw new IllegalArgumentException("Invalid catalogue request");
            }
        }

        public static final Type<CatalogueRequest> TYPE = new Type<>(Veiled.id("published_cartography_catalogue_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CatalogueRequest> CODEC = StreamCodec.of((b, p) -> {
            b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); b.writeVarLong(p.revision()); writeCursor(b, p.cursor());
            b.writeUtf(p.search(), 128);
            b.writeBoolean(p.family() != null);
            if (p.family() != null) writeFamily(b, p.family());
        }, b -> new CatalogueRequest(b.readUUID(), b.readUUID(), b.readVarLong(), readCursor(b), b.readUtf(128),
            b.readBoolean() ? readFamily(b) : null));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Catalogue(UUID epoch, UUID requestId, long revision, PageStatus status, String nextCursor,
            List<CartographyCatalogueEntry> entries, EncodedRows encodedRows) implements CustomPacketPayload {
        public Catalogue(UUID epoch, UUID requestId, long revision, PageStatus status, String nextCursor,
                List<CartographyCatalogueEntry> entries) {
            this(epoch, requestId, revision, status, nextCursor, entries, null);
        }

        public Catalogue {
            entries = List.copyOf(entries);
            if (revision < 0 || entries.size() > PAGE_SIZE || nextCursor != null && !validCursor(nextCursor)
                    || status != PageStatus.AVAILABLE && (!entries.isEmpty() || nextCursor != null)
                    || encodedRows != null && encodedRows.count != entries.size())
                throw new IllegalArgumentException("Invalid catalogue page");
        }

        public static final Type<Catalogue> TYPE = new Type<>(Veiled.id("published_cartography_catalogue_v4"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Catalogue> CODEC = StreamCodec.of((b, p) -> {
            b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); b.writeVarLong(p.revision()); b.writeEnum(p.status());
            writeCursor(b, p.nextCursor()); b.writeVarInt(p.entries().size());
            if (p.encodedRows() == null) writeRows(b, p.entries());
            else b.writeBytes(p.encodedRows().bytes);
            for (var entry : p.entries()) {
                b.writeBoolean(entry.selected());
                b.writeBoolean(entry.maySelect());
            }
        }, b -> {
            UUID epoch = b.readUUID(); UUID requestId = b.readUUID(); long revision = b.readVarLong();
            var status = b.readEnum(PageStatus.class); String next = readCursor(b); int count = b.readVarInt();
            if (count < 0 || count > PAGE_SIZE) throw new IllegalArgumentException("Invalid catalogue row count");
            var entries = new ArrayList<CartographyCatalogueEntry>(count);
            for (int i = 0; i < count; i++) entries.add(new CartographyCatalogueEntry(b.readUtf(256), b.readUtf(256), b.readUtf(128),
                b.readBoolean() ? readKey(b) : null, b.readBoolean(), b.readBoolean(), false, false,
                b.readBoolean() ? readFamily(b) : null,
                b.readUtf(128),b.readVarLong(),b.readBoolean()));
            entries.replaceAll(entry -> entry.capabilities(b.readBoolean(), b.readBoolean()));
            return new Catalogue(epoch, requestId, revision, status, next, entries);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static final class EncodedRows {
        private final byte[] bytes;
        private final int count;

        private EncodedRows(byte[] bytes, int count) {
            this.bytes = bytes;
            this.count = count;
        }

        public int byteLength() { return bytes.length; }

        public static EncodedRows prepare(List<CartographyCatalogueEntry> entries) {
            if (entries.size() > PAGE_SIZE) throw new IllegalArgumentException("Invalid catalogue row count");
            var buffer = new FriendlyByteBuf(Unpooled.buffer(256, MAX_PAGE_ROW_BYTES));
            try {
                writeRows(buffer, entries);
                byte[] bytes = new byte[buffer.readableBytes()];
                buffer.readBytes(bytes);
                return new EncodedRows(bytes, entries.size());
            } finally {
                buffer.release();
            }
        }
    }

    private static void writeRows(FriendlyByteBuf b, List<CartographyCatalogueEntry> entries) {
        for (var entry : entries) {
            b.writeUtf(entry.id(), 256); b.writeUtf(entry.mapId(), 256); b.writeUtf(entry.displayName(), 128);
            b.writeBoolean(entry.document() != null);
            if (entry.document() != null) writeKey(b, entry.document());
            b.writeBoolean(entry.packageAvailable()); b.writeBoolean(entry.compatible());
            b.writeBoolean(entry.family() != null);
            if (entry.family() != null) writeFamily(b, entry.family());
            b.writeUtf(entry.versionLabel(), 128); b.writeVarLong(entry.publicationSequence()); b.writeBoolean(entry.preferred());
        }
    }

    public record CatalogueAck(UUID epoch, UUID requestId, long revision) implements CustomPacketPayload {
        public CatalogueAck {
            if (revision < 0) throw new IllegalArgumentException("Invalid catalogue acknowledgement");
        }
        public static final Type<CatalogueAck> TYPE = new Type<>(Veiled.id("published_cartography_catalogue_ack_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CatalogueAck> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); b.writeVarLong(p.revision()); },
            b -> new CatalogueAck(b.readUUID(), b.readUUID(), b.readVarLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record CatalogueCancel(UUID epoch, UUID requestId) implements CustomPacketPayload {
        public static final Type<CatalogueCancel> TYPE = new Type<>(Veiled.id("published_cartography_catalogue_cancel"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CatalogueCancel> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); },
            b -> new CatalogueCancel(b.readUUID(), b.readUUID()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private static boolean validCursor(String cursor) {
        return cursor.matches("l[a-f0-9]{64}\\.[1-9][0-9]{0,9}|r(?:[a-f0-9]{64}\\.[a-z0-9_-]{1,128})?");
    }

    private static void writeCursor(RegistryFriendlyByteBuf b, String cursor) {
        b.writeBoolean(cursor != null);
        if (cursor != null) b.writeUtf(cursor, 194);
    }

    private static String readCursor(RegistryFriendlyByteBuf b) { return b.readBoolean() ? b.readUtf(194) : null; }

    private static void writeFamily(FriendlyByteBuf b, MapFamilyKey family) {
        b.writeUUID(family.catalogueId()); b.writeUtf(family.publisherId(), 128); b.writeUtf(family.mapId(), 128);
    }

    private static MapFamilyKey readFamily(RegistryFriendlyByteBuf b) {
        return new MapFamilyKey(b.readUUID(), b.readUtf(128), b.readUtf(128));
    }

    public record Request(UUID epoch, UUID requestId, CartographyDocumentKey key) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("request_published_cartography_pages_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); writeKey(b, p.key()); },
            b -> new Request(b.readUUID(), b.readUUID(), readKey(b)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Manifest(UUID epoch, UUID requestId, CartographyDocumentKey key, int length, int fragments) implements CustomPacketPayload {
        public Manifest { CartographyManifestPayload.validate(key.sha256(), length, fragments, 0); }
        public static final Type<Manifest> TYPE = new Type<>(Veiled.id("published_cartography_manifest"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Manifest> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); writeKey(b, p.key()); b.writeVarInt(p.length()); b.writeVarInt(p.fragments()); },
            b -> new Manifest(b.readUUID(), b.readUUID(), readKey(b), b.readVarInt(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Fragment(UUID epoch, UUID requestId, CartographyDocumentKey key, int index, byte[] bytes) implements CustomPacketPayload {
        public Fragment {
            if (index < 0 || index >= CartographyLimits.FRAGMENTS || bytes.length < 1 || bytes.length > CartographyLimits.FRAGMENT_BYTES)
                throw new IllegalArgumentException("Invalid published fragment");
            bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        public static final Type<Fragment> TYPE = new Type<>(Veiled.id("published_cartography_fragment"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Fragment> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); writeKey(b, p.key()); b.writeVarInt(p.index()); b.writeByteArray(p.bytes()); },
            b -> new Fragment(b.readUUID(), b.readUUID(), readKey(b), b.readVarInt(), b.readByteArray(CartographyLimits.FRAGMENT_BYTES)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Failure(UUID epoch, UUID requestId, String errorKey) implements CustomPacketPayload {
        public static final Type<Failure> TYPE = new Type<>(Veiled.id("published_cartography_failure"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Failure> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); b.writeUtf(p.errorKey(), 256); },
            b -> new Failure(b.readUUID(), b.readUUID(), b.readUtf(256)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Cancel(UUID epoch, UUID requestId) implements CustomPacketPayload {
        public static final Type<Cancel> TYPE = new Type<>(Veiled.id("cancel_published_cartography"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Cancel> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); }, b -> new Cancel(b.readUUID(), b.readUUID()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    private static void writeKey(FriendlyByteBuf b, CartographyDocumentKey key) {
        b.writeUtf(key.sourceId(), 256); b.writeUtf(key.mapId(), 256); b.writeUtf(key.releaseIdentity(), 256); b.writeUtf(key.sha256(), 64);
    }
    private static CartographyDocumentKey readKey(RegistryFriendlyByteBuf b) {
        return new CartographyDocumentKey(b.readUtf(256), b.readUtf(256), b.readUtf(256), b.readUtf(64));
    }
}
