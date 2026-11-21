package net.methanium.veiled.client.network;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.hud.ClientUiState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestHeader;
import net.methanium.veiled.network.payload.gameplay.action.GameplayRequestProtocol;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class ClientGameplayOutbox {
    private static final int MAX_PENDING = 16;
    private static final long QUERY_INTERVAL = 20;

    private record Window(UUID matchId, int round, MatchPhase phase, boolean alive, boolean paused, String role, UUID token) {
        static Window capture(PlayerGameView view) {
            return view == null ? new Window(null, 0, null, false, false, null, null)
                : new Window(view.matchId(), view.round(), view.phase(), view.alive(), view.paused(),
                    view.ownRole() == null ? null : view.ownRole().id(), windowId(view));
        }
    }

    private record Command<P extends CustomPacketPayload>(Window window, Predicate<PlayerGameView> remainsLegal,
            StreamCodec<RegistryFriendlyByteBuf, P> codec, Function<GameplayRequestHeader, P> packet) {
        boolean current() {
            var view = ClientGameState.view();
            return window.equals(Window.capture(view)) && remainsLegal.test(view);
        }

        Sent prepare(Minecraft client, UUID nonce, long sequence) {
            var payload = packet.apply(new GameplayRequestHeader(nonce, sequence, window.matchId(), window.token(), window.round(), window.phase()));
            return new Sent(sequence, payload, GameplayRequestProtocol.fingerprint(client.level.registryAccess(), codec, payload), this);
        }
    }

    private static final class Sent {
        final long sequence;
        final CustomPacketPayload payload;
        final String fingerprint;
        final Command<?> command;
        long nextAt;
        boolean neverInvoked;
        boolean abandoning;

        Sent(long sequence, CustomPacketPayload payload, String fingerprint, Command<?> command) {
            this.sequence = sequence;
            this.payload = payload;
            this.fingerprint = fingerprint;
            this.command = command;
        }
    }

    private static final ArrayDeque<Command<?>> pending = new ArrayDeque<>();
    private static UUID nonce;
    private static GameplayRequestProtocol.Window serverWindow;
    private static ClientRoomSession.Token owner;
    private static long sequence = 1;
    private static long tick;
    private static Sent sent;

    private ClientGameplayOutbox() {}

    public static UUID nonce() {
        return Objects.equals(owner, ClientRoomSession.token()) ? nonce : null;
    }

    public static void register() {
        ClientPayloadDispatch.register(GameplayRequestProtocol.Scope.TYPE, (payload, context) -> {
            if (Objects.equals(nonce, payload.nonce()) && Objects.equals(owner, ClientRoomSession.token())) return;
            clear();
            nonce = payload.nonce();
            ClientItemRequestIds.bind(payload.itemRequestMillis());
            owner = ClientRoomSession.token();
        });
        ClientPayloadDispatch.register(GameplayRequestProtocol.Window.TYPE, (payload, context) -> {
            if (Objects.equals(nonce, payload.nonce())) serverWindow = payload;
        });
        ClientPayloadDispatch.register(GameplayRequestProtocol.Receipt.TYPE, (payload, context) -> receive(payload));
    }

    public static <P extends CustomPacketPayload> void submit(StreamCodec<RegistryFriendlyByteBuf, P> codec,
            Predicate<PlayerGameView> remainsLegal, Function<GameplayRequestHeader, P> packet) {
        if (nonce == null || pending.size() >= MAX_PENDING) {
            show("error.veiled.gameplay.busy");
            return;
        }
        var window = Window.capture(ClientGameState.view());
        if (window.matchId() != null && window.token() == null) {
            show("error.veiled.gameplay.stale");
            return;
        }
        var command = new Command<>(window, remainsLegal, codec, packet);
        pending.addLast(command);
        dispatch(Minecraft.getInstance());
    }

    public static void tick(Minecraft client) {
        tick++;
        dispatch(client);
    }

    private static void dispatch(Minecraft client) {
        if (nonce == null || !Objects.equals(owner, ClientRoomSession.token()) || client.level == null) return;
        if (sent == null) {
            while (!pending.isEmpty() && !pending.element().current()) {
                pending.removeFirst();
                show("error.veiled.gameplay.stale");
            }
            if (pending.isEmpty()) return;
            sent = pending.removeFirst().prepare(client, nonce, sequence);
            transmit();
            return;
        }
        if (!sent.command.current() && !sent.abandoning) {
            sent.abandoning = true;
            sent.nextAt = tick;
        }
        if (tick < sent.nextAt) return;
        if (!sent.abandoning && sent.neverInvoked) {
            transmit();
        } else {
            sent.nextAt = tick + QUERY_INTERVAL;
            ClientPlayNetworking.send(new GameplayRequestProtocol.Control(nonce, sent.sequence, sent.fingerprint, sent.abandoning));
        }
    }

    private static void transmit() {
        sent.neverInvoked = false;
        sent.nextAt = tick + QUERY_INTERVAL;
        ClientPlayNetworking.send(sent.payload);
    }

    private static void receive(GameplayRequestProtocol.Receipt receipt) {
        if (sent == null || !Objects.equals(nonce, receipt.nonce()) || sent.sequence != receipt.sequence()) return;
        switch (receipt.status()) {
            case BUSY -> {
                sent.neverInvoked = true;
                sent.nextAt = tick + Math.max(1, receipt.retryTicks());
            }
            case OUT_OF_ORDER -> {
                sent.abandoning = true;
                sent.nextAt = tick + QUERY_INTERVAL;
            }
            case STALE, ABANDONED, RETIRED -> {
                show("error.veiled.gameplay.stale");
                complete(receipt);
            }
            case ACCEPTED, REJECTED, FAULTED -> complete(receipt);
        }
    }

    private static void complete(GameplayRequestProtocol.Receipt receipt) {
        if (receipt.expectedSequence() <= sent.sequence) {
            sent.abandoning = true;
            sent.nextAt = tick + QUERY_INTERVAL;
            return;
        }
        sent = null;
        sequence = receipt.expectedSequence();
    }

    private static UUID windowId(PlayerGameView view) {
        var current = serverWindow;
        return current != null && current.matchId().equals(view.matchId()) && current.round() == view.round()
            && current.phase() == view.phase() ? current.token() : null;
    }

    private static void show(String message) {
        ClientUiState.showError("gameplay", Component.translatable("error.veiled.operation.action", "gameplay"),
            Component.translatable(message), java.util.List.of());
    }

    public static void clear() {
        pending.clear();
        ClientItemRequestIds.clear();
        sent = null;
        nonce = null;
        serverWindow = null;
        owner = null;
        sequence = 1;
        tick = 0;
    }
}
