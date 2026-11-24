package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.*;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class PublishedCartographyProtocol {
    public static final int PAGE_SIZE = 16;
    private PublishedCartographyProtocol() {}
    public record Catalogue(UUID epoch, long revision, int page, boolean last, List<CartographyCatalogueEntry> entries) implements CustomPacketPayload {
        public Catalogue {
            entries = List.copyOf(entries);
            if (revision < 0 || page < 0 || entries.size() > PAGE_SIZE || !last && entries.isEmpty())
                throw new IllegalArgumentException("Invalid catalogue page");
        }
        public static final Type<Catalogue> TYPE = new Type<>(Veiled.id("published_cartography_catalogue_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Catalogue> CODEC = StreamCodec.of((b, p) -> {
            b.writeUUID(p.epoch()); b.writeVarLong(p.revision()); b.writeVarInt(p.page()); b.writeBoolean(p.last()); b.writeVarInt(p.entries().size());
            for (var e : p.entries()) {
                b.writeUtf(e.id(), 256); b.writeUtf(e.mapId(), 256); b.writeUtf(e.displayName(), 128);
                b.writeBoolean(e.document() != null); if (e.document() != null) writeKey(b, e.document());
                b.writeBoolean(e.packageAvailable()); b.writeBoolean(e.compatible()); b.writeBoolean(e.selected()); b.writeBoolean(e.maySelect());
                b.writeBoolean(e.family()!=null);
                if(e.family()!=null){b.writeUUID(e.family().catalogueId());b.writeUtf(e.family().publisherId(),128);b.writeUtf(e.family().mapId(),128);}
                b.writeUtf(e.versionLabel(),128);b.writeVarLong(e.publicationSequence());b.writeBoolean(e.preferred());
            }
        }, b -> {
            UUID epoch = b.readUUID(); long revision = b.readVarLong(); int page = b.readVarInt();
            boolean last = b.readBoolean(); int count = b.readVarInt();
            if (count < 0 || count > PAGE_SIZE) throw new IllegalArgumentException("Invalid catalogue row count");
            var entries = new ArrayList<CartographyCatalogueEntry>(count);
            for (int i = 0; i < count; i++) entries.add(new CartographyCatalogueEntry(b.readUtf(256), b.readUtf(256), b.readUtf(128),
                b.readBoolean() ? readKey(b) : null, b.readBoolean(), b.readBoolean(), b.readBoolean(), b.readBoolean(),
                b.readBoolean()?new net.methanium.veiled.hosting.catalogue.release.MapFamilyKey(b.readUUID(),b.readUtf(128),b.readUtf(128)):null,
                b.readUtf(128),b.readVarLong(),b.readBoolean()));
            return new Catalogue(epoch, revision, page, last, entries);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record CatalogueAck(UUID epoch, long revision, int page) implements CustomPacketPayload {
        public CatalogueAck {
            if (revision < 0 || page < 0) throw new IllegalArgumentException("Invalid catalogue acknowledgement");
        }
        public static final Type<CatalogueAck> TYPE = new Type<>(Veiled.id("published_cartography_catalogue_ack_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CatalogueAck> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.epoch()); b.writeVarLong(p.revision()); b.writeVarInt(p.page()); },
            b -> new CatalogueAck(b.readUUID(), b.readVarLong(), b.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Request(UUID epoch, UUID requestId, CartographyDocumentKey key) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("request_published_cartography"));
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
    private static void writeKey(RegistryFriendlyByteBuf b, CartographyDocumentKey key) {
        b.writeUtf(key.sourceId(), 256); b.writeUtf(key.mapId(), 256); b.writeUtf(key.releaseIdentity(), 256); b.writeUtf(key.sha256(), 64);
    }
    private static CartographyDocumentKey readKey(RegistryFriendlyByteBuf b) {
        return new CartographyDocumentKey(b.readUtf(256), b.readUtf(256), b.readUtf(256), b.readUtf(64));
    }
}
