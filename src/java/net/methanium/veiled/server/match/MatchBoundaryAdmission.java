package net.methanium.veiled.server.match;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.server.spatial.SpatialBoundaryService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class MatchBoundaryAdmission {
    private MatchBoundaryAdmission() {}

    public static List<ValidationIssue> issues(MinecraftServer server, MapDefinition map, List<UUID> participants) {
        if (!BoundaryGeometryContract.V2.equals(map.boundaryContract())) return List.of();

        return participants.stream().map(server.getPlayerList()::getPlayer).filter(Objects::nonNull)
            .filter(player -> !SpatialBoundaryService.supportsV2(player)).map(MatchBoundaryAdmission::incompatible).toList();
    }

    private static ValidationIssue incompatible(ServerPlayer player) {
        return new ValidationIssue(IssueSeverity.ERROR, "player.roster.boundary_protocol", "players",
            List.of(player.getGameProfile().name()));
    }
}
