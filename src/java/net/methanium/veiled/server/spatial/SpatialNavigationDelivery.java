package net.methanium.veiled.server.spatial;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Tells players which direction table applies and sends them the pieces they lack. */
public final class SpatialNavigationDelivery {
    private static final int MAX_READS = 8;

    private final class Delivery extends SpatialTransfers.Recipient {
        final NavigationPieceDelivery pieces;

        Delivery(ServerPlayer player, long sequence) {
            super(player, sequence);
            pieces = new NavigationPieceDelivery(ServerRuntime.get(server).assetSendScheduler(), data, tableBytes, this, reads::decrementAndGet);
        }

        @Override void retired() { pieces.clear(); }
    }

    private final MinecraftServer server;
    private final SpatialContextView context;
    private final NavigationTransferData data;
    private final byte[] tableBytes;
    private final SpatialTransfers<Delivery> deliveries;
    private final AtomicInteger reads = new AtomicInteger();
    private int turn;

    public SpatialNavigationDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context, NavigationTransferData data) {
        this.server = server;
        this.context = context;
        this.data = data;
        tableBytes = data == null ? null : data.tableBytes();
        deliveries = new SpatialTransfers<>(server, contexts, context, Delivery::new);
    }

    /** @param preloads the direction maps a player will need, most urgent first */
    public void tick(Collection<ServerPlayer> recipients, Function<ServerPlayer, List<Integer>> preloads) {
        deliveries.update(recipients, data != null, delivery -> {
            if (delivery.manifestSent || !deliveries.canPublish(delivery)) return;
            try {
                ServerPlayNetworking.send(delivery.player, new NavigationManifestPayload(context.id().value(), delivery.sequence,
                    context.dimension(), data.metadata().artifactRevision(), data.hash(), data.length(), preloads.apply(delivery.player)));
                delivery.manifestSent = true;
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Navigation manifest delivery failed", failure);
            }
        });
        var active = List.copyOf(deliveries.active());
        for (var delivery : active) {
            if (deliveries.canPublish(delivery)) delivery.pieces.tick(() -> deliveries.canPublish(delivery)
                && delivery.player.level().dimension().identifier().toString().equals(context.dimension()));
            else delivery.retired();
        }
        admitReads(active);
    }

    private void admitReads(List<Delivery> active) {
        int idle = 0;
        while (idle < active.size() && reads.get() < MAX_READS) {
            turn = (turn + 1) % active.size();
            // The read may finish at once, so it counts before it starts.
            reads.incrementAndGet();
            var outcome = active.get(turn).pieces.admit();
            if (outcome != NavigationPieceDelivery.Admission.ADMITTED) reads.decrementAndGet();
            if (outcome == NavigationPieceDelivery.Admission.BUSY) break;
            idle = outcome == NavigationPieceDelivery.Admission.EMPTY ? idle + 1 : 0;
        }
    }

    public void request(ServerPlayer player, NavigationPieceAddress address) {
        if (data == null || !player.level().dimension().identifier().toString().equals(context.dimension())
                || !data.hash().equals(address.hash()) || address.piece() >= data.table().pieces().size()) return;
        var recipient = deliveries.requestRecipient(player, address.context(), address.sequence());
        if (recipient == null) return;
        recipient.pieces.request(address);
        if (deliveries.active().size() == 1) admitReads(List.of(recipient));
    }

    public void forget(UUID player) { deliveries.forget(player); }
    public void forget(ServerPlayer player) { deliveries.forget(player); }
}
