package net.methanium.veiled.position;

import java.util.HashMap;
import net.methanium.veiled.acoustic.AcousticMapValidator;
import net.methanium.veiled.acoustic.AcousticTopology;
import net.methanium.veiled.acoustic.AcousticRoomId;
import net.methanium.veiled.map.MapDefinition;

public final class RuntimePositionPlanBuilder {
    public RuntimePositionPlan build(MapDefinition map, AcousticTopology topology) {
        var report = new AcousticMapValidator().validate(map, topology);
        if (!report.valid()) throw new IllegalStateException(String.join("\n",
            report.issues().stream().map(issue -> String.join(" ", issue.arguments())).toList()));
        var rooms = new HashMap<Integer, AcousticRoomId>();
        for (int i = 0; i < map.playerSlots().size(); i++) rooms.put(i, topology.locateRoom(map.playerSlots().get(i).house()));
        return new RuntimePositionPlan(rooms);
    }
}
