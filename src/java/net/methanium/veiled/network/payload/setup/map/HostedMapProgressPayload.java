package net.methanium.veiled.network.payload.setup.map;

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
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record HostedMapProgressPayload(UUID epoch,long revision,UUID operation,String releaseId,String displayName,
        PackageWorkPhase phase,long received,long expected,boolean cancellable,String error) implements CustomPacketPayload {
    public HostedMapProgressPayload {
        if(revision<0 || received<0 || expected< -1 || expected>=0 && received>expected)throw new IllegalArgumentException("Invalid map progress");
    }
    public static final Type<HostedMapProgressPayload> TYPE=new Type<>(Veiled.id("hosted_map_progress"));
    public static final StreamCodec<RegistryFriendlyByteBuf,HostedMapProgressPayload> CODEC=StreamCodec.of((b,p) -> {
        b.writeUUID(p.epoch());b.writeVarLong(p.revision());b.writeBoolean(p.operation()!=null);if(p.operation()!=null)b.writeUUID(p.operation());
        b.writeUtf(p.releaseId(),128);b.writeUtf(p.displayName(),128);b.writeEnum(p.phase());b.writeLong(p.received());b.writeLong(p.expected());b.writeBoolean(p.cancellable());b.writeUtf(p.error(),256);
    },b -> new HostedMapProgressPayload(b.readUUID(),b.readVarLong(),b.readBoolean()?b.readUUID():null,b.readUtf(128),b.readUtf(128),b.readEnum(PackageWorkPhase.class),b.readLong(),b.readLong(),b.readBoolean(),b.readUtf(256)));
    @Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
    public record Cancel(UUID epoch,UUID operation) implements CustomPacketPayload {
        public static final Type<Cancel> TYPE=new Type<>(Veiled.id("cancel_hosted_map"));
        public static final StreamCodec<RegistryFriendlyByteBuf,Cancel> CODEC=StreamCodec.of((b,p) -> {b.writeUUID(p.epoch());b.writeUUID(p.operation());},b -> new Cancel(b.readUUID(),b.readUUID()));
        @Override public Type<? extends CustomPacketPayload> type(){return TYPE;}
    }
}
