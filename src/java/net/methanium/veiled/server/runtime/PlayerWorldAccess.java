package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import java.util.function.Predicate;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.map.runtime.EditorRuntimeRegistry;
import net.methanium.veiled.map.authoring.MapAdministrationService;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

public final class PlayerWorldAccess {
    private final EditorRuntimeRegistry editorRuntimes;
    private final MapAdministrationService mapAdmin;
    private final LobbyRuntimeAccess lobbyAccess;
    private final MatchAudienceService observers;
    private final PlayerConnectionCoordinator connections;
    private final Predicate<ServerPlayer> privateWaitingRestricted, administrator;
    private final Predicate<Level> activeLevel;

    public PlayerWorldAccess(EditorRuntimeRegistry editorRuntimes, MapAdministrationService mapAdmin, LobbyRuntimeAccess lobbyAccess,
            MatchAudienceService observers, PlayerConnectionCoordinator connections, Predicate<ServerPlayer> privateWaitingRestricted,
            Predicate<Level> activeLevel, Predicate<ServerPlayer> administrator) {
        this.editorRuntimes = editorRuntimes; this.mapAdmin = mapAdmin; this.lobbyAccess = lobbyAccess;
        this.observers = observers; this.connections = connections; this.privateWaitingRestricted = privateWaitingRestricted;
        this.activeLevel = activeLevel; this.administrator = administrator;
    }

    public boolean canModifyEditorWorld(ServerPlayer player) {
        var runtime = editorRuntimes.get(player.getUUID());
        return runtime != null && runtime.purpose() == WorldPurpose.EDIT
            && player.level() == runtime.level() && mapAdmin.hasActiveSession(player.getUUID());
    }

    public boolean inventoryRestricted(ServerPlayer player) {
        if (privateWaitingRestricted.test(player)) return true;
        if (observers.ordinaryObserver(player.getUUID())) return true;
        if (administrator.test(player)) return false;
        return !canModifyEditorWorld(player) && connections.inventoryRestricted(player);
    }

    public boolean canModifyWorld(ServerPlayer player) {
        if (lobbyAccess.isLobbyLevel(player.level())) return false;
        if (privateWaitingRestricted.test(player)) return false;
        if (net.methanium.veiled.map.runtime.EditorWorldMutationTracker.protectedForSave(player.level())) return false;
        if (activeLevel.test(player.level())) return administrator.test(player);
        return canModifyEditorWorld(player) || !connections.veiledParticipant(player);
    }

    public void markEditorWorldChanged(ServerPlayer player) { editorRuntimes.markWorldChanged(player.getUUID()); }

}
