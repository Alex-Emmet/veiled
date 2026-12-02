package net.methanium.veiled.network.payload.setup.map;

import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaLimits;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.hosting.catalogue.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class PanoramaProtocol {
    private PanoramaProtocol() {}
    public enum Action { BEGIN, REMOVE, SET_YAW }
    public enum Phase { GRANTED, CREDIT, VALIDATING, ATTACHED, FAILED, CANCELLED }
    public record Command(UUID operation, UUID session, long revision, Action action, float yaw) implements CustomPacketPayload {
        public Command { if (revision < 0 || !Float.isFinite(yaw)) throw new IllegalArgumentException("Invalid capture context"); }
        public static final Type<Command> TYPE = new Type<>(Veiled.id("panorama_command"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Command> CODEC = StreamCodec.of((b,p) -> {
            b.writeUUID(p.operation()); b.writeUUID(p.session()); b.writeVarLong(p.revision()); b.writeEnum(p.action()); b.writeFloat(p.yaw());
        }, b -> new Command(b.readUUID(), b.readUUID(), b.readVarLong(), b.readEnum(Action.class), b.readFloat()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Upload(UUID upload, int file, int offset, byte[] bytes) implements CustomPacketPayload {
        public Upload {
            validate(file, offset, bytes.length); bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        public static final Type<Upload> TYPE = new Type<>(Veiled.id("panorama_upload"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Upload> CODEC = StreamCodec.of((b,p) -> {
            b.writeUUID(p.upload()); b.writeVarInt(p.file()); b.writeVarInt(p.offset()); b.writeByteArray(p.bytes());
        }, b -> {
            var id = b.readUUID(); int file = b.readVarInt(), offset = b.readVarInt();
            return new Upload(id, file, offset, b.readByteArray(file == -1 ? PanoramaLimits.MAX_MANIFEST_BYTES : PanoramaLimits.MAX_FRAGMENT_BYTES));
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Finish(UUID upload, boolean cancel) implements CustomPacketPayload {
        public static final Type<Finish> TYPE = new Type<>(Veiled.id("panorama_finish"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Finish> CODEC = StreamCodec.of(
            (b,p) -> { b.writeUUID(p.upload()); b.writeBoolean(p.cancel()); }, b -> new Finish(b.readUUID(), b.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Status(UUID operation, UUID upload, Phase phase, int file, int offset, MapPanoramaRef reference, String error) implements CustomPacketPayload {
        public static final Type<Status> TYPE = new Type<>(Veiled.id("panorama_status"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Status> CODEC = StreamCodec.of((b,p) -> {
            b.writeUUID(p.operation()); b.writeUUID(p.upload()); b.writeEnum(p.phase()); b.writeVarInt(p.file()); b.writeVarInt(p.offset()); writeRef(b,p.reference()); b.writeUtf(p.error(),256);
        }, b -> new Status(b.readUUID(),b.readUUID(),b.readEnum(Phase.class),b.readVarInt(),b.readVarInt(),readRef(b),b.readUtf(256)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Info(UUID epoch, long revision, MapPanoramaRef reference) implements CustomPacketPayload {
        public Info { if (revision < 0) throw new IllegalArgumentException("Negative media revision"); }
        public static final Type<Info> TYPE = new Type<>(Veiled.id("room_panorama"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Info> CODEC = StreamCodec.of(
            (b,p) -> { b.writeUUID(p.epoch()); b.writeVarLong(p.revision()); writeRef(b,p.reference()); }, b -> new Info(b.readUUID(),b.readVarLong(),readRef(b)));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Request(UUID epoch, UUID request, String digest, int file, int offset, boolean cancel) implements CustomPacketPayload {
        public Request { PackagePaths.requireHash(digest); if (file < -1 || file > 5 || offset < 0 || offset > PanoramaLimits.MAX_FACE_BYTES) throw new IllegalArgumentException("Invalid media request"); }
        public static final Type<Request> TYPE = new Type<>(Veiled.id("panorama_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((b,p) -> {
            b.writeUUID(p.epoch()); b.writeUUID(p.request()); b.writeUtf(p.digest(),64); b.writeVarInt(p.file()); b.writeVarInt(p.offset()); b.writeBoolean(p.cancel());
        }, b -> new Request(b.readUUID(),b.readUUID(),b.readUtf(64),b.readVarInt(),b.readVarInt(),b.readBoolean()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Chunk(UUID request, String digest, int file, int offset, int total, byte[] bytes, String error) implements CustomPacketPayload {
        public Chunk {
            PackagePaths.requireHash(digest);
            if (error.isEmpty()) { validate(file,offset,bytes.length); if (total < offset + bytes.length || total > (file == -1 ? PanoramaLimits.MAX_MANIFEST_BYTES : PanoramaLimits.MAX_FACE_BYTES)) throw new IllegalArgumentException("Invalid media size"); }
            bytes = bytes.clone();
        }
        @Override public byte[] bytes() { return bytes.clone(); }
        public int byteCount() { return bytes.length; }

        public static final Type<Chunk> TYPE = new Type<>(Veiled.id("panorama_chunk"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Chunk> CODEC = StreamCodec.of((b,p) -> {
            b.writeUUID(p.request()); b.writeUtf(p.digest(),64); b.writeVarInt(p.file()); b.writeVarInt(p.offset()); b.writeVarInt(p.total()); b.writeByteArray(p.bytes); b.writeUtf(p.error(),256);
        }, b -> {
            var id=b.readUUID(); String digest=b.readUtf(64); int file=b.readVarInt(),offset=b.readVarInt(),total=b.readVarInt();
            return new Chunk(id,digest,file,offset,total,b.readByteArray(file == -1 ? PanoramaLimits.MAX_MANIFEST_BYTES : PanoramaLimits.MAX_FRAGMENT_BYTES),b.readUtf(256));
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    private static void validate(int file, int offset, int length) {
        if (file < -1 || file > 5 || offset < 0 || offset > PanoramaLimits.MAX_FACE_BYTES || length < 1
                || length > (file == -1 ? PanoramaLimits.MAX_MANIFEST_BYTES : PanoramaLimits.MAX_FRAGMENT_BYTES)
                || file == -1 && offset != 0) throw new IllegalArgumentException("Invalid panorama fragment");
    }
    public static void writeRef(RegistryFriendlyByteBuf b, MapPanoramaRef ref) { b.writeBoolean(ref != null); if (ref != null) { b.writeUtf(ref.contentDigest(),64); b.writeFloat(ref.initialYaw()); } }
    public static MapPanoramaRef readRef(RegistryFriendlyByteBuf b) { return b.readBoolean() ? new MapPanoramaRef(b.readUtf(64),b.readFloat()) : null; }
}
