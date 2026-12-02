package net.methanium.veiled.network.payload.setup.room;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Row;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyReleaseBrowserResult(UUID roomEpoch, UUID requestId, Status status, Optional<LobbyReleasePage> page,
        Optional<UUID> incident, Optional<CheckedHost> checkedHost) implements CustomPacketPayload {
    public static final Type<LobbyReleaseBrowserResult> TYPE = new Type<>(Veiled.id("lobby_release_browser_result_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyReleaseBrowserResult> CODEC =
        StreamCodec.of(LobbyReleaseBrowserResult::write, LobbyReleaseBrowserResult::read);

    public LobbyReleaseBrowserResult {
        boolean inspected = status == Status.VERIFIED_COMPATIBLE || status == Status.VERIFIED_INCOMPATIBLE;
        if (inspected != checkedHost.isPresent()) throw new IllegalArgumentException("Invalid release inspection result");
    }

    public record CheckedHost(String minecraftVersion, String adapter, String primaryStem, int minY, int height) {
        public CheckedHost {
            if (minecraftVersion.isBlank() || minecraftVersion.length() > 256 || adapter.isBlank() || adapter.length() > 128
                    || primaryStem.isBlank() || primaryStem.length() > 256 || height <= 0) {
                throw new IllegalArgumentException("Invalid inspected primary host contract");
            }
        }
    }

    public enum Status {
        PAGE(0), VERIFIED_COMPATIBLE(1), VERIFIED_INCOMPATIBLE(2), COMMITTED(3), UNRESOLVED(4), FAILED(5),
        BUSY(6), STALE(7), FORBIDDEN(8), OFFLINE_DECOMMISSION_REQUIRED(9);

        final int tag;

        Status(int tag) { this.tag = tag; }
    }

    private static void write(RegistryFriendlyByteBuf buf, LobbyReleaseBrowserResult result) {
        buf.writeUUID(result.roomEpoch());
        buf.writeUUID(result.requestId());
        buf.writeByte(result.status().tag);
        buf.writeNullable(result.incident().orElse(null), (buffer, id) -> buffer.writeUUID(id));
        buf.writeNullable(result.page().orElse(null), LobbyReleaseBrowserResult::writePage);
        buf.writeNullable(result.checkedHost().orElse(null), (buffer, host) -> {
            buffer.writeUtf(host.minecraftVersion(), 256);
            buffer.writeUtf(host.adapter(), 128);
            buffer.writeUtf(host.primaryStem(), 256);
            buffer.writeVarInt(host.minY());
            buffer.writeVarInt(host.height());
        });
    }

    private static LobbyReleaseBrowserResult read(RegistryFriendlyByteBuf buf) {
        var header = LobbyReleaseBrowserRequest.Header.read(buf);
        var incident = Optional.ofNullable(buf.readNullable(buffer -> buffer.readUUID()));
        var page = Optional.ofNullable(buf.readNullable(LobbyReleaseBrowserResult::readPage));
        var host = Optional.ofNullable(buf.readNullable(buffer -> new CheckedHost(buffer.readUtf(256), buffer.readUtf(128),
            buffer.readUtf(256), buffer.readVarInt(), buffer.readVarInt())));
        for (var status : Status.values()) {
            if (status.tag == header.tag()) return new LobbyReleaseBrowserResult(header.roomEpoch(), header.requestId(), status, page, incident, host);
        }

        throw new DecoderException("Unknown lobby release browser status");
    }

    private static void writePage(FriendlyByteBuf buf, LobbyReleasePage page) {
        buf.writeVarLong(page.generation());
        buf.writeVarInt(page.page());
        buf.writeVarInt(page.pageCount());
        buf.writeBoolean(page.complete());
        buf.writeNullable(page.unresolvedRetirement().orElse(null), (buffer, operation) -> buffer.writeUUID(operation));
        buf.writeVarInt(page.rows().size());
        for (var row : page.rows()) {
            buf.writeNullable(row.identity().orElse(null), LobbyReleaseBrowserRequest::writeIdentity);
            buf.writeUtf(row.templateId(), 255);
            buf.writeVarLong(row.metadataRevision());
            buf.writeVarLong(row.artifactRevision());
            buf.writeBoolean(row.selected());
            buf.writeBoolean(row.installed());
            buf.writeBoolean(row.ready());
            buf.writeBoolean(row.stable());
            buf.writeBoolean(row.canSelect());
            buf.writeBoolean(row.canRetire());
            buf.writeNullable(row.incident().orElse(null), (buffer, incident) -> buffer.writeUUID(incident));
        }
    }

    private static LobbyReleasePage readPage(FriendlyByteBuf buf) {
        long generation = buf.readVarLong();
        int page = buf.readVarInt();
        int pages = buf.readVarInt();
        boolean complete = buf.readBoolean();
        var operation = Optional.ofNullable(buf.readNullable(buffer -> buffer.readUUID()));
        int count = buf.readVarInt();
        if (count < 0 || count > LobbyReleasePage.PAGE_SIZE) throw new DecoderException("Invalid lobby release row count");

        var rows = new ArrayList<Row>(count);
        for (int i = 0; i < count; i++) {
            rows.add(new Row(Optional.ofNullable(buf.readNullable(LobbyReleaseBrowserRequest::readIdentity)),
                buf.readUtf(255), buf.readVarLong(), buf.readVarLong(), buf.readBoolean(), buf.readBoolean(),
                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean(),
                Optional.ofNullable(buf.readNullable(buffer -> buffer.readUUID()))));
        }

        return new LobbyReleasePage(generation, page, pages, complete, rows, operation);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
