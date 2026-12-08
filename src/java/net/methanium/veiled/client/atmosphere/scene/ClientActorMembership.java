package net.methanium.veiled.client.atmosphere.scene;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

public final class ClientActorMembership {
    private static final RoundRobinMembers<Entity> members = new RoundRobinMembers<>();
    private static ClientLevel owner;

    private ClientActorMembership() {}

    public static void register() {
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            members.clear();
            owner = level;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            members.clear();
            owner = null;
        });
        ClientEntityEvents.ENTITY_LOAD.register((entity, level) -> update(entity, level, true));
        ClientEntityEvents.ENTITY_UNLOAD.register((entity, level) -> update(entity, level, false));
    }

    private static void update(Entity entity, ClientLevel level, boolean loaded) {
        var client = Minecraft.getInstance();
        client.execute(() -> {
            if (owner != level || client.level != level) return;

            if (loaded && !entity.isRemoved()) members.add(entity);
            else members.remove(entity);
        });
    }

    static RoundRobinMembers<Entity> forLevel(ClientLevel level) {
        return owner == level ? members : null;
    }
}
