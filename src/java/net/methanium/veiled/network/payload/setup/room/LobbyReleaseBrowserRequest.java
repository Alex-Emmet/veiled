package net.methanium.veiled.network.payload.setup.room;

import net.methanium.veiled.config.model.LobbyStability;

import io.netty.handler.codec.DecoderException;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Identity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyReleaseBrowserRequest(UUID roomEpoch, UUID requestId, Action action, int page, long inventoryGeneration,
        long selectionRevision, Optional<Identity> identity, long stabilityMillis, Optional<UUID> operationId)
        implements CustomPacketPayload {
    public static final Type<LobbyReleaseBrowserRequest> TYPE = new Type<>(Veiled.id("lobby_release_browser_request_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyReleaseBrowserRequest> CODEC =
        StreamCodec.of(LobbyReleaseBrowserRequest::write, LobbyReleaseBrowserRequest::read);

    public enum Action {
        PAGE(0), INSPECT(1), SELECT(2), RETIRE(3), REBUILD(4), DISABLE(5), CLEAR(6), STABILITY(7),
        RECONCILE_SELECTION(8), RECONCILE_RETIREMENT(9);

        final int tag;

        Action(int tag) { this.tag = tag; }

        public boolean requiresRelease() { return this == INSPECT || this == SELECT || this == RETIRE; }

        public boolean requiresOperation() { return this == RECONCILE_SELECTION || this == RECONCILE_RETIREMENT; }
    }

    public LobbyReleaseBrowserRequest {
        if (page < 1 || inventoryGeneration < 0 || selectionRevision < 0
                || action.requiresRelease() != identity.isPresent() || action.requiresOperation() != operationId.isPresent()
                || (action == Action.STABILITY ? !LobbyStability.valid(stabilityMillis) : stabilityMillis != 0)) {
            throw new IllegalArgumentException("Invalid lobby release browser request");
        }
    }

    private static void write(RegistryFriendlyByteBuf buf, LobbyReleaseBrowserRequest value) {
        buf.writeUUID(value.roomEpoch());
        buf.writeUUID(value.requestId());
        buf.writeByte(value.action().tag);
        buf.writeVarInt(value.page());
        buf.writeVarLong(value.inventoryGeneration());
        buf.writeVarLong(value.selectionRevision());
        buf.writeNullable(value.identity().orElse(null), LobbyReleaseBrowserRequest::writeIdentity);
        buf.writeVarLong(value.stabilityMillis());
        buf.writeNullable(value.operationId().orElse(null), (buffer, operation) -> buffer.writeUUID(operation));
    }

    private static LobbyReleaseBrowserRequest read(RegistryFriendlyByteBuf buf) {
        var header = Header.read(buf);
        for (var action : Action.values()) {
            if (action.tag == header.tag()) {
                return new LobbyReleaseBrowserRequest(header.roomEpoch(), header.requestId(), action, buf.readVarInt(), buf.readVarLong(), buf.readVarLong(),
                    Optional.ofNullable(buf.readNullable(LobbyReleaseBrowserRequest::readIdentity)), buf.readVarLong(),
                    Optional.ofNullable(buf.readNullable(buffer -> buffer.readUUID())));
            }
        }

        throw new DecoderException("Unknown lobby release browser action");
    }

    record Header(UUID roomEpoch, UUID requestId, int tag) {
        static Header read(FriendlyByteBuf buf) {
            return new Header(buf.readUUID(), buf.readUUID(), buf.readUnsignedByte());
        }
    }

    static void writeIdentity(FriendlyByteBuf buf, Identity identity) {
        buf.writeUtf(identity.releaseId(), 255);
        buf.writeUtf(identity.digest(), 64);
    }

    static Identity readIdentity(FriendlyByteBuf buf) {
        return new Identity(buf.readUtf(255), buf.readUtf(64));
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
