package net.methanium.veiled.server;

import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Set;
import net.methanium.veiled.acoustic.AcousticCellType;
import net.methanium.veiled.voice.VeiledVoiceRouting;
import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.acoustic.AcousticMapValidator;
import net.methanium.veiled.acoustic.AcousticConstants;
import net.minecraft.server.level.ServerPlayer;

final class AcousticDiagnostics {
    private AcousticDiagnostics() {}

    static List<String> inspectEditor(net.methanium.veiled.map.MapDefinition map, AcousticTopology topology,
            net.minecraft.core.BlockPos pos) {
        var room = topology.nightRooms().roomAt(pos);
        var nearest = topology.portals().stream().min(Comparator.comparingDouble(portal -> portal.position().distSqr(pos)));
        List<String> lines = new ArrayList<>(List.of("Night room: " + (room == null ? "none" : room.value()),
            "Cell: " + topology.typeAt(pos), "Nearest portal: " + nearest.map(portal ->
                portal.kind() + " at " + portal.position().toShortString()).orElse("none")));
        new AcousticMapValidator().validate(map, topology).issues().forEach(issue -> lines.addAll(issue.arguments()));
        return List.copyOf(lines);
    }

    static List<String> distance(GameManager manager, ServerPlayer speaker, ServerPlayer listener) {
        var active = manager.startup.activeMatch;
        if (active == null) throw VeiledOperationException.translated("error.veiled.map.no_active_acoustic_runtime");
        var runtime = active.runtime().acoustics();
        int cost = runtime.cost(speaker.getUUID(), listener.getUUID());
        var trace = runtime.trace(speaker.getUUID(), listener.getUUID());
        long borders = trace.path().stream().filter(pos -> runtime.topology().typeAt(pos) == AcousticCellType.ROOM_BORDER).count();
        long portals = trace.path().stream().filter(pos -> runtime.topology().typeAt(pos) == AcousticCellType.PORTAL).count();
        var speakerRoom = runtime.locateNightRoom(speaker);
        var listenerRoom = runtime.locateNightRoom(listener);
        return List.of(speaker.getName().getString() + " -> " + listener.getName().getString(),
            "Acoustic mode: " + runtime.mode(),
            "Speaker room: " + (speakerRoom == null ? "none" : speakerRoom.value()),
            "Listener room: " + (listenerRoom == null ? "none" : listenerRoom.value()),
            "cost: " + (cost == AcousticConstants.IMPASSABLE ? "blocked" : cost + " / " + AcousticConstants.MAX_HEARING_COST),
            "audible: " + (runtime.voiceSnapshot().canHear(speaker.getUUID(), listener.getUUID()) ? "yes" : "no"),
            "portal revision: " + runtime.portalRevision(),
            "path cells: " + trace.path().size(),
            "room borders on path: " + borders,
            "portals on path: " + portals);
    }

    static List<String> voiceRouting() {
        var snapshot = VeiledVoiceRouting.snapshot();
        var metrics = VeiledVoiceRouting.metrics();
        long audiblePairs = snapshot.audible().values().stream().mapToLong(Set::size).sum();
        return List.of(
            "voice plugin registered: " + metrics.pluginRegistered(),
            "participants: " + snapshot.participants().size(),
            "audible directed pairs: " + audiblePairs,
            "entity proximity events: " + metrics.entityProximityEvents(),
            "locational proximity events: " + metrics.locationalProximityEvents(),
            "static proximity events: " + metrics.staticProximityEvents(),
            "proximity allowed: " + metrics.proximityAllowed(),
            "proximity cancelled: " + metrics.proximityCancelled(),
            "bypass cancelled: " + metrics.bypassCancelled(),
            "unhandled match events: " + metrics.unhandledMatchEvents(),
            "last unhandled source: " + metrics.lastUnhandledSource());
    }
}
