package net.methanium.veiled.server.diagnostic;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.runtime.*;

import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Set;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticCellType;
import net.methanium.veiled.infrastructure.voice.VeiledVoiceRouting;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticMapValidator;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticConstants;
import net.minecraft.server.level.ServerPlayer;

public final class AcousticDiagnostics {
    private AcousticDiagnostics() {}

    public static List<String> inspectEditor(net.methanium.veiled.map.model.MapDefinition map, AcousticTopology topology,
            net.minecraft.core.BlockPos pos) {
        var room = topology.nightRooms().roomAt(pos);
        var nearest = topology.portals().stream().min(Comparator.comparingDouble(portal -> portal.position().distSqr(pos)));
        List<String> lines = new ArrayList<>(List.of("Night room: " + (room == null ? "none" : room.value()),
            "Cell: " + topology.typeAt(pos), "Nearest portal: " + nearest.map(portal ->
                portal.kind() + " at " + portal.position().toShortString()).orElse("none")));
        nearest.ifPresent(portal -> {
            lines.add("Portal classification: " + portal.classification());
            lines.add("Published reference face: " + portal.referenceFace());
            if (portal.kind() == net.methanium.veiled.infrastructure.acoustic.geometry.PortalKind.TRAPDOOR)
                lines.add("Published blocked face: " + (portal.decorative() ? "none" : portal.referenceFace()));
            lines.add("Published medium: " + portal.medium());
            lines.add("Connected night rooms: " + new net.methanium.veiled.infrastructure.acoustic.access.PortalRoomIndex(topology).rooms(portal.position()));
        });
        new AcousticMapValidator().validate(map, topology).issues().forEach(issue -> lines.addAll(issue.arguments()));
        return List.copyOf(lines);
    }

    public static List<String> distance(net.methanium.veiled.server.lifecycle.ActiveMatch active,
            java.util.function.Function<java.util.UUID, String> playerName,
            java.util.function.BiPredicate<ServerPlayer, net.minecraft.core.BlockPos> mayUsePortal,
            ServerPlayer speaker, ServerPlayer listener) {
        if (active == null) throw VeiledOperationException.translated("error.veiled.map.no_active_acoustic_runtime");
        var runtime = active.runtime().acoustics();
        int cost = runtime.cost(speaker.getUUID(), listener.getUUID());
        var trace = runtime.trace(speaker.getUUID(), listener.getUUID());
        long borders = trace.path().stream().filter(pos -> runtime.topology().typeAt(pos) == AcousticCellType.ROOM_BORDER).count();
        long portals = trace.path().stream().filter(pos -> runtime.topology().typeAt(pos) == AcousticCellType.PORTAL).count();
        var speakerRoom = runtime.locateNightRoom(speaker);
        var listenerRoom = runtime.locateNightRoom(listener);
        var lines = new ArrayList<>(List.of(speaker.getName().getString() + " -> " + listener.getName().getString(),
            "Acoustic mode: " + runtime.mode(),
            "Speaker room: " + (speakerRoom == null ? "none" : speakerRoom.value()),
            "Listener room: " + (listenerRoom == null ? "none" : listenerRoom.value()),
            "cost: " + (cost == AcousticConstants.IMPASSABLE ? "blocked" : cost + " / " + AcousticConstants.MAX_HEARING_COST),
            "audible: " + (runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()) ? "yes" : "no"),
            "portal revision: " + runtime.portalRevision(),
            "path cells: " + trace.path().size(),
            "room borders on path: " + borders,
            "portals on path: " + portals));
        if (speaker.level() == active.runtimeMap().level()) {
            runtime.topology().portals().stream().min(Comparator.comparingDouble(portal -> portal.position().distSqr(speaker.blockPosition())))
                .ifPresent(portal -> {
                    lines.add("Nearest portal: " + portal.kind() + " at " + portal.position().toShortString());
                    lines.add("Portal classification: " + portal.classification());
                    lines.add("Published reference face: " + portal.referenceFace());
                    lines.add("Published medium: " + portal.medium());
                    var state = runtime.portalState(portal.position());
                    lines.add("Current blocked faces: " + java.util.Arrays.stream(net.minecraft.core.Direction.values())
                        .filter(state.blockedFaces()::blocks).toList() + ", valid=" + state.valid() + ", medium=" + state.medium());
                    var access = active.portalAccess();
                    if (access == null) return;
                    var rooms = access.rooms().rooms(portal.position());
                    lines.add("Connected night rooms: " + rooms);
                    lines.add("Owners: " + rooms.stream().filter(access.ownership().owners()::containsKey)
                        .map(room -> room + " -> " + playerName.apply(access.ownership().owners().get(room))).toList());
                    lines.add("Player current room: " + new net.methanium.veiled.infrastructure.acoustic.access.PlayerRoomResolver()
                        .occupiedRoom(speaker, runtime.topology()));
                    boolean allowed = !PlayerRestrictionHooks.requiresPortalAuthorization(speaker.level().getBlockState(portal.position()))
                        || mayUsePortal.test(speaker, portal.position());
                    lines.add("Manual interaction: " + (allowed ? "ALLOWED" : "DENIED"));
                });
        }
        return List.copyOf(lines);
    }

    public static List<String> voiceRouting() {
        var snapshot = net.methanium.veiled.infrastructure.voice.VoiceRoutingDiagnostics.capture(VeiledVoiceRouting.servers());
        var metrics = VeiledVoiceRouting.metrics();
        long audiblePairs = snapshot.pairs().size();
        return List.of(
            "voice plugin registered: " + metrics.pluginRegistered(),
            "participants: " + snapshot.endpoints().stream().filter(endpoint -> endpoint.member().role() == net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.Role.PARTICIPANT).count(),
            "audible directed pairs: " + audiblePairs,
            "entity proximity events: " + metrics.entityProximityEvents(),
            "locational proximity events: " + metrics.locationalProximityEvents(),
            "static proximity events: " + metrics.staticProximityEvents(),
            "proximity allowed: " + metrics.proximityAllowed(),
            "proximity cancelled: " + metrics.proximityCancelled(),
            "bypass cancelled: " + metrics.bypassCancelled(),
            "unknown match source cancelled: " + metrics.unknownMatchSourceCancelled(),
            "last unknown match source: " + metrics.lastUnknownMatchSource());
    }
}
