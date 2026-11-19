package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;

import java.util.Objects;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.definitions.ItemUsageScope;
import net.methanium.veiled.game.items.item.model.MatchItem;
import net.methanium.veiled.network.payload.observer.ObserverReferencePayload;
import net.methanium.veiled.server.item.ItemStackAdapter;
import net.minecraft.server.level.ServerPlayer;

public final class ObserverReferenceAccess {
    private ObserverReferenceAccess() {}

    public static MatchItem requireTool(ObserverAccessSource access, ServerPlayer player,
            ObserverReferencePayload request, ObserverToolkitService.Binding binding) {
        var frame = access.capture(player);
        var session = frame.session();
        var entry = frame.entry();
        if (session == null || session.finished() || frame.matchTerminating() || !frame.currentConnection()
                || entry == null || binding == null || !entry.playerId().equals(player.getUUID())
                || !Objects.equals(frame.roomEpoch(), request.roomEpoch())
                || !session.matchId().value().equals(request.matchId()) || !entry.matchId().equals(session.matchId())
                || !entry.observerSessionId().equals(request.observerSessionId())
                || !binding.observerSessionId().equals(entry.observerSessionId())
                || !binding.matchId().equals(session.matchId().value())
                || frame.evacuationPending() || !frame.currentMatchLevel()
                || entry.administrative() && !frame.administrativePermission())
            throw new IllegalArgumentException("Observer reference access expired");
        var item = new ItemStackAdapter().validate(player.getInventory().getItem(binding.slot()),
            session.matchId().value(), session.items());
        if (item == null || !item.id().equals(binding.itemId()) || !item.id().equals(request.itemId())
                || item.revision() != request.itemRevision()
                || !item.location().equals(new ItemLocation.Held(player.getUUID(), binding.slot()))
                || !session.items().controls(player.getUUID(), item.id())
                || session.itemSystems().definitions().require(item.definitionId()).scope() != ItemUsageScope.OBSERVER_REFERENCE)
            throw new IllegalArgumentException("Observer reference item is unavailable");
        return item;
    }
}
