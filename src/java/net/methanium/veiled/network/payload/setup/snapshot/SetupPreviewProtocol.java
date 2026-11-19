package net.methanium.veiled.network.payload.setup.snapshot;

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


import java.util.*;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.*;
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

public final class SetupPreviewProtocol {
    private SetupPreviewProtocol() {}
    public record Request(ApplySetupPayload command, long editGeneration) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("preview_setup"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (b, p) -> { ApplySetupPayload.CODEC.encode(b, p.command()); b.writeVarLong(p.editGeneration()); },
            b -> new Request(ApplySetupPayload.CODEC.decode(b), b.readVarLong()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
    public record Result(UUID epoch, UUID requestId, long editGeneration, long rosterRevision, GameSettingsView settings, RosterSetupView roster,
            BookReferenceView book, PublicMatchSettingsView publicSettings, List<MatchPresetSettingDifferenceView> differences,
             String errorKey, List<String> errorArguments) implements CustomPacketPayload {
        public Result {
            differences = List.copyOf(differences); errorArguments=List.copyOf(errorArguments);
            if (errorArguments.size()>8 || errorArguments.stream().anyMatch(value -> value.length()>256))
                throw new IllegalArgumentException("Preview error argument limit");
        }
        public Result(UUID epoch,UUID requestId,long editGeneration,long rosterRevision,GameSettingsView settings,RosterSetupView roster,
                BookReferenceView book,PublicMatchSettingsView publicSettings,List<MatchPresetSettingDifferenceView> differences,String errorKey) {
            this(epoch,requestId,editGeneration,rosterRevision,settings,roster,book,publicSettings,differences,errorKey,List.of());
        }
        public static final Type<Result> TYPE = new Type<>(Veiled.id("setup_preview_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Result> CODEC = StreamCodec.of((b, p) -> {
            b.writeUUID(p.epoch()); b.writeUUID(p.requestId()); b.writeVarLong(p.editGeneration()); b.writeVarLong(p.rosterRevision()); b.writeUtf(p.errorKey(), 256);
            b.writeVarInt(p.errorArguments().size());
            for (var argument:p.errorArguments()) b.writeUtf(argument,256);
            b.writeBoolean(p.roster() != null); if (p.roster() != null) RosterSetupViewCodec.CODEC.encode(b, p.roster());
            b.writeBoolean(p.settings() != null); if (p.settings() != null) GameSettingsViewCodec.CODEC.encode(b, p.settings());
            b.writeBoolean(p.book() != null); if (p.book() != null) BookReferenceViewCodec.CODEC.encode(b, p.book());
            b.writeBoolean(p.publicSettings() != null); if (p.publicSettings() != null) PublicMatchSettingsViewCodec.CODEC.encode(b, p.publicSettings());
            b.writeVarInt(p.differences().size());
            for (var d : p.differences()) { b.writeUtf(d.settingId(), 128); b.writeUtf(d.currentValue(), 512); b.writeUtf(d.proposedValue(), 512); }
        }, b -> {
            UUID epoch = b.readUUID(), request = b.readUUID(); long generation = b.readVarLong(), rosterRevision = b.readVarLong(); String error = b.readUtf(256);
            int argumentCount=b.readVarInt();
            if (argumentCount<0 || argumentCount>8) throw new IllegalArgumentException("Preview error argument limit");
            var arguments=new ArrayList<String>(argumentCount);
            for (int i=0;i<argumentCount;i++) arguments.add(b.readUtf(256));
            var roster = b.readBoolean() ? RosterSetupViewCodec.CODEC.decode(b) : null;
            var settings = b.readBoolean() ? GameSettingsViewCodec.CODEC.decode(b) : null;
            var book = b.readBoolean() ? BookReferenceViewCodec.CODEC.decode(b) : null;
            var publicSettings = b.readBoolean() ? PublicMatchSettingsViewCodec.CODEC.decode(b) : null;
            int count = b.readVarInt();
            if (count < 0 || count > net.methanium.veiled.config.settings.GameSettingCatalog.all().size()) throw new IllegalArgumentException("Invalid preview difference count");
            var differences = new ArrayList<MatchPresetSettingDifferenceView>(count);
            for (int i = 0; i < count; i++) differences.add(new MatchPresetSettingDifferenceView(b.readUtf(128), b.readUtf(512), b.readUtf(512)));
            return new Result(epoch, request, generation, rosterRevision, settings, roster, book, publicSettings, differences, error,arguments);
        });
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }
}
