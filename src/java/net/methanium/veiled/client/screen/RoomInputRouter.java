package net.methanium.veiled.client.screen;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.HashSet;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.*;
import net.methanium.veiled.client.ClientRoomSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;

public final class RoomInputRouter {
    private static final Set<InputConstants.Key> held = new HashSet<>();
    private static final Set<Integer> heldMouse=new HashSet<>();
    private RoomInputRouter() {}
    public static void register() {
        ScreenEvents.BEFORE_INIT.register((client, screen, width, height) -> {
            ScreenKeyboardEvents.allowKeyPress(screen).register((current, event) -> !consume(current, event));
            ScreenKeyboardEvents.beforeKeyRelease(screen).register((current, event) -> held.remove(InputConstants.getKey(event)));
            ScreenMouseEvents.allowMouseClick(screen).register((current,event) -> !consume(current,event));
            ScreenMouseEvents.beforeMouseRelease(screen).register((current,event) -> heldMouse.remove(event.button()));
        });
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (!client.getWindow().isFocused() || !RoomNavigation.required()) reset();
            else held.removeIf(key -> !InputConstants.isKeyDown(key.getValue()));
        });
    }
    public static boolean consume(Screen screen, KeyEvent event) {
        var client = Minecraft.getInstance();
        if (!allowed(screen)) return false;
        var key = InputConstants.getKey(event);
        if (!held.add(key)) return net.methanium.veiled.client.VeiledKeyMappings.OPEN_MAP.matches(event)
            || net.methanium.veiled.client.VeiledKeyMappings.matchesBookAndLetter(event)
            || client.options.keyInventory.matches(event) || net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event,screen);
        return net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event,screen) || RoomNavigation.shortcut(event);
    }
    public static boolean consume(Screen screen,net.minecraft.client.input.MouseButtonEvent event){
        if(!allowed(screen) || !net.methanium.veiled.client.voice.SvcClientUiAdapter.matches(event,screen))return false;
        if(heldMouse.add(event.button()))net.methanium.veiled.client.voice.SvcClientUiAdapter.shortcut(event,screen);
        return true;
    }
    private static boolean allowed(Screen screen){
        var client=Minecraft.getInstance();
        return RoomNavigation.required() && client.getConnection()!=null
            && ClientRoomSession.currentConnection(client.getConnection().getConnection())
            && !screen.isInputCaptured() && !RoomNavigation.editingText(screen);
    }
    public static void reset() { held.clear();heldMouse.clear(); }
}
