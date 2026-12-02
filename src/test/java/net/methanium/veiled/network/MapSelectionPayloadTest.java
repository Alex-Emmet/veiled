package net.methanium.veiled.network;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.network.payload.setup.map.HostedMapProgressPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload.Result;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload.RefreshResult.Status;
import net.methanium.veiled.network.payload.setup.map.SelectionStamp;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MapSelectionPayloadTest {
    private final UUID room = UUID.randomUUID();
    private final SelectionStamp stamp = new SelectionStamp(UUID.randomUUID(), 11, UUID.randomUUID());

    @Test void selectionAndEveryResultRoundTrip() {
        var selection = new InstalledMapSelection("0".repeat(64), "map", 9, "world", 5);
        roundTrip(SelectHostedMapPayload.CODEC, new SelectHostedMapPayload(room, stamp, 4, 6, "release", selection, true));
        for (var kind : Result.Kind.values()) {
            if (kind == Result.Kind.TERMINAL) {
                for (var status : new SetupApplyResultPayload.Status[] {
                        SetupApplyResultPayload.Status.APPLIED, SetupApplyResultPayload.Status.CONFLICT, SetupApplyResultPayload.Status.INVALID }) {
                    var receipt = new SetupApplyResultPayload(room, stamp.operation(), status, 7, "");
                    roundTrip(Result.CODEC, new Result(room, stamp, kind, receipt, ""));
                }
            } else {
                roundTrip(Result.CODEC, new Result(room, stamp, kind, null, "error.veiled.setup.saving"));
            }
        }
    }

    @Test void discoveryRefreshProgressAndCancelRoundTrip() {
        var discover = new SelectionLedgerPayload.Discover(room, UUID.randomUUID());
        roundTrip(SelectionLedgerPayload.Discover.CODEC, discover);
        roundTrip(SelectionLedgerPayload.Discovered.CODEC, new SelectionLedgerPayload.Discovered(discover, stamp.scope(), stamp.epoch()));
        var refresh = new SelectionLedgerPayload.Refresh(room, stamp.scope(), stamp.epoch(), UUID.randomUUID());
        roundTrip(SelectionLedgerPayload.Refresh.CODEC, refresh);
        for (var status : Status.values()) {
            long current = switch (status) {
                case REFRESHED -> stamp.epoch() + 1;
                case STALE_EPOCH -> stamp.epoch() - 1;
                default -> stamp.epoch();
            };
            roundTrip(SelectionLedgerPayload.RefreshResult.CODEC, new SelectionLedgerPayload.RefreshResult(refresh, status, current));
        }

        var job = UUID.randomUUID();
        roundTrip(HostedMapProgressPayload.CODEC,
            new HostedMapProgressPayload(room, 10, job, "release", "Map", PackageWorkPhase.QUEUED, 0, -1, true, ""));
        roundTrip(HostedMapProgressPayload.Cancel.CODEC, new HostedMapProgressPayload.Cancel(room, job));
    }

    @Test void decodersRejectNegativeEpochs() {
        var buffer = buffer();
        try {
            writeEnvelope(buffer, -1);
            assertThrows(IllegalArgumentException.class, () -> SelectHostedMapPayload.CODEC.decode(buffer));

            buffer.readerIndex(0);
            assertThrows(IllegalArgumentException.class, () -> SelectionLedgerPayload.Refresh.CODEC.decode(buffer));

            buffer.clear();
            SelectionLedgerPayload.Discover.CODEC.encode(buffer, new SelectionLedgerPayload.Discover(room, UUID.randomUUID()));
            buffer.writeUUID(stamp.scope());
            buffer.writeVarLong(-1);
            assertThrows(IllegalArgumentException.class, () -> SelectionLedgerPayload.Discovered.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test void mismatchedTerminalAndRefreshEnvelopesAreRejected() {
        var otherOperation = new SetupApplyResultPayload(room, UUID.randomUUID(), SetupApplyResultPayload.Status.APPLIED, 7, "");
        var otherRoom = new SetupApplyResultPayload(UUID.randomUUID(), stamp.operation(), SetupApplyResultPayload.Status.APPLIED, 7, "");
        assertThrows(IllegalArgumentException.class, () -> new Result(room, stamp, Result.Kind.TERMINAL, null, ""));
        assertThrows(IllegalArgumentException.class, () -> new Result(room, stamp, Result.Kind.IN_PROGRESS, otherRoom, ""));
        assertThrows(IllegalArgumentException.class, () -> new Result(room, stamp, Result.Kind.TERMINAL, otherRoom, ""));

        var buffer = buffer();
        try {
            writeEnvelope(buffer, stamp.epoch());
            buffer.writeEnum(Result.Kind.TERMINAL);
            SetupApplyResultPayload.CODEC.encode(buffer, otherOperation);
            assertThrows(IllegalArgumentException.class, () -> Result.CODEC.decode(buffer));

            buffer.clear();
            var refresh = new SelectionLedgerPayload.Refresh(room, stamp.scope(), stamp.epoch(), UUID.randomUUID());
            SelectionLedgerPayload.Refresh.CODEC.encode(buffer, refresh);
            buffer.writeEnum(Status.REFRESHED);
            buffer.writeVarLong(stamp.epoch());
            assertThrows(IllegalArgumentException.class, () -> SelectionLedgerPayload.RefreshResult.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    private void writeEnvelope(RegistryFriendlyByteBuf buffer, long epoch) {
        buffer.writeUUID(room);
        buffer.writeUUID(stamp.scope());
        buffer.writeVarLong(epoch);
        buffer.writeUUID(stamp.operation());
    }

    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    private static <T> void roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T packet) {
        var buffer = buffer();
        try {
            codec.encode(buffer, packet);
            assertEquals(packet, codec.decode(buffer));
            assertFalse(buffer.isReadable(), "Packet decoder left unread bytes");
        } finally {
            buffer.release();
        }
    }
}
