package net.methanium.veiled.position;

import java.util.HashMap;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticMapValidator;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.map.model.MapDefinition;

public final class RuntimePositionPlanBuilder {
    public RuntimePositionPlan build(MapDefinition map, AcousticTopology topology) {
        var report = new AcousticMapValidator().validate(map, topology);
        if (!report.valid()) throw new net.methanium.veiled.map.validation.MapCompilationException(report.issues());
        var rooms = new HashMap<Integer, AcousticRoomId>();
        for (int i = 0; i < map.playerSlots().size(); i++) rooms.put(i, topology.locateRoom(map.playerSlots().get(i).house()));
        return new RuntimePositionPlan(rooms);
    }
}
