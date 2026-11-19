package net.methanium.veiled.client;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.network.payload.gameplay.meeting.ToggleHandPayload;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;

public final class VeiledKeyMappings {
    private VeiledKeyMappings() {}

    private static final KeyMapping.Category
    CATEGORY =
        KeyMapping.Category.register(
            Veiled.id("gameplay")
        );

    public static final KeyMapping
    TOGGLE_HAND =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.toggle_hand",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_H,
                CATEGORY
            )
        );

    private static final KeyMapping NOMINATE =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.nominate",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_N,
                CATEGORY
            )
        );

    public static final KeyMapping OPEN_BOOK_AND_LETTER =
        KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.veiled.open_book_and_letter",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_R,
                CATEGORY
            )
        );

    public static boolean matchesBookAndLetter(KeyEvent event) {
        return OPEN_BOOK_AND_LETTER.matches(event);
    }

    public static net.minecraft.network.chat.Component pointingKeyLabel() {
        return NOMINATE.getTranslatedKeyMessage();
    }

    public static final KeyMapping OPEN_MAP_EDITOR = KeyMappingHelper.registerKeyMapping(
        new KeyMapping("key.veiled.open_map_editor", InputConstants.Type.KEYBOARD,
            InputConstants.UNKNOWN.getValue(), CATEGORY));

    public static final KeyMapping OPEN_MAP = KeyMappingHelper.registerKeyMapping(
        new KeyMapping("key.veiled.open_map", InputConstants.Type.KEYBOARD, InputConstants.KEY_G, CATEGORY));

    public static final KeyMapping OPEN_ERRORS = KeyMappingHelper.registerKeyMapping(
        new KeyMapping("key.veiled.open_errors", InputConstants.Type.KEYBOARD, InputConstants.KEY_J, CATEGORY));

    public static final KeyMapping OPEN_OBSERVER_OVERVIEW = KeyMappingHelper.registerKeyMapping(
        new KeyMapping("key.veiled.open_observer_overview", InputConstants.Type.KEYBOARD, InputConstants.KEY_O, CATEGORY));

    public static final KeyMapping OPEN_SHOP = KeyMappingHelper.registerKeyMapping(
        new KeyMapping("key.veiled.open_shop", InputConstants.Type.KEYBOARD, InputConstants.KEY_B, CATEGORY));

    public static void onScreenKeyPressed(Minecraft client, KeyEvent event) {
        onScreenAction(client, mapping -> mapping.matches(event));
    }

    public static boolean onScreenMousePressed(Minecraft client, net.minecraft.client.input.MouseButtonEvent event) {
        return onScreenAction(client, mapping -> mapping.matchesMouse(event));
    }

    public static boolean isGameplayShortcut(net.minecraft.client.input.MouseButtonEvent event) {
        return TOGGLE_HAND.matchesMouse(event) || NOMINATE.matchesMouse(event) || OPEN_BOOK_AND_LETTER.matchesMouse(event);
    }

    public static boolean isHandGestureShortcut(net.minecraft.client.input.MouseButtonEvent event) {
        return TOGGLE_HAND.matchesMouse(event) || NOMINATE.matchesMouse(event);
    }

    public static boolean isGameplayShortcut(KeyEvent event) {
        return TOGGLE_HAND.matches(event) || NOMINATE.matches(event);
    }

    private static boolean onScreenAction(Minecraft client, java.util.function.Predicate<KeyMapping> matches) {
        if (net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()) return false;
        boolean handled = false;
        if (matches.test(TOGGLE_HAND)) {
            toggleHand(client);
            handled = true;
        }
        if (matches.test(NOMINATE)) {
            nominate(client);
            handled = true;
        }
        return handled;
    }

    private static void toggleHand(Minecraft client) {
        if (ClientAudienceState.observing()) return;
        if (client.player != null) {
            ClientPlayNetworking.send(new ToggleHandPayload());
        }
    }

    private static void nominate(Minecraft client) {
        if (ClientAudienceState.observing()) return;
        if (client.player == null) return;
        if (ClientMapEditorState.view() != null) {
            ClientMapEditorState.togglePointing();
            return;
        }
        ClientPlayNetworking.send(new ToggleHandPayload(HandState.POINTING));
    }

    public static void register() {
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            if (MapEditorTools.resolveMapConflict()) { KeyMapping.resetMapping(); client.options.save(); }
            if (!FabricLoader.getInstance().isModLoaded("voicechat")) return;
            boolean changed = false;
            // Wait until all mods and saved keybindings have loaded before resolving conflicts.
            for (KeyMapping mapping : client.options.keyMappings) {
                if (!mapping.getName().equals("key.disable_voice_chat")
                        && !mapping.getName().equals("key.hide_icons")) continue;
                if (!mapping.isUnbound() && (mapping.same(TOGGLE_HAND) || mapping.same(NOMINATE))) {
                    mapping.setKey(InputConstants.UNKNOWN);
                    changed = true;
                }
            }
            if (changed) {
                KeyMapping.resetMapping();
                client.options.save();
            }
        });
        ClientTickEvents
            .END_CLIENT_TICK
            .register(client -> {
                net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer.trimTextures();
                while (OPEN_OBSERVER_OVERVIEW.consumeClick()) {
                    if (client.player != null && client.gui.screen() == null && ClientAudienceState.inObservedMatch())
                        client.gui.setScreen(new net.methanium.veiled.client.screen.ObserverScreen());
                }
                while (OPEN_ERRORS.consumeClick()) {
                    if (client.player != null && client.gui.screen() == null
                            && net.methanium.veiled.client.hud.ClientUiState.errorCount() > 0)
                        client.gui.setScreen(new net.methanium.veiled.client.screen.VeiledErrorScreen(null));
                }
                while (OPEN_SHOP.consumeClick()) {
                    if (client.player == null || !ClientGameState.inGame() || client.gui.screen() != null) continue;
                    net.methanium.veiled.client.diagnostics.ClientUiOpening.begin("shop", ClientShopState.view() != null);
                    client.gui.setScreen(new net.methanium.veiled.client.screen.ShopScreen());
                }
                while (TOGGLE_HAND
                        .consumeClick()) {

                    if (client.gui.screen() == null) toggleHand(client);
                }
                while (OPEN_BOOK_AND_LETTER.consumeClick()) {
                    if (net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()) continue;
                    if (client.player == null || client.gui.screen() != null) continue;
                    if (ClientAudienceState.observing()) {
                        if (ClientAudienceState.inObservedMatch())
                            client.gui.setScreen(new net.methanium.veiled.client.observer.ObserverBookScreen(null,
                                ClientAudienceState.matchId()));
                    } else if (!ClientGameState.inGame()) {
                        net.methanium.veiled.client.diagnostics.ClientUiOpening.begin("book", ClientBookReferenceState.view() != null);
                        client.gui.setScreen(new net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen<>(client.player.containerMenu, client.player));
                    } else {
                        net.methanium.veiled.client.diagnostics.ClientUiOpening.begin("book", ClientBookReferenceState.viewForMatch(ClientGameState.view().matchId()) != null);
                        client.gui.setScreen(new net.methanium.veiled.client.screen.book.workspace.BookAndLetterScreen<>(client.player.containerMenu, client.player));
                    }
                }
                while (NOMINATE.consumeClick()) {
                    if (client.gui.screen() == null) nominate(client);
                }
                while (OPEN_MAP_EDITOR.consumeClick()) {
                    if (client.player != null && ClientMapEditorState.view() != null && client.gui.screen() == null) {
                        client.gui.setScreen(ClientMapEditorState.capturedRegionId() == null ? ClientMapEditorState.panel()
                            : ClientMapEditorState.cartographyPanel(null));
                    }
                }
                while (OPEN_MAP.consumeClick()) {
                    if (net.methanium.veiled.client.screen.setup.room.RoomNavigation.required()) continue;
                    if (client.player == null || client.gui.screen() != null) continue;
                    if (ClientMapEditorState.view() != null) {
                        client.gui.setScreen(ClientMapEditorState.cartographyPanel(null));
                    } else if (!ClientGameState.inGame()) {
                        client.gui.setScreen(new net.methanium.veiled.client.screen.cartography.viewer.PublishedCartographyScreen(null));
                    } else if (client.level != null && ClientCartographyState.viewable(client.level.dimension().identifier().toString())) {
                        client.gui.setScreen(new net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen());
                    } else {
                        client.gui.setScreen(new net.methanium.veiled.client.screen.cartography.viewer.MapLoadingScreen());
                    }
                }
            });
    }
}
