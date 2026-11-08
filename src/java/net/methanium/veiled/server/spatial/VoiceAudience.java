package net.methanium.veiled.server.spatial;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

public record VoiceAudience(List<ServerPlayer> participants, List<ServerPlayer> observers,
        List<ServerPlayer> administrators, Map<UUID, Long> membershipEpochs) {
    public VoiceAudience {
        participants = List.copyOf(participants);
        observers = List.copyOf(observers);
        administrators = List.copyOf(administrators);
        membershipEpochs = Map.copyOf(membershipEpochs);
        var ids = new java.util.HashSet<UUID>();
        for (var group : List.of(participants, observers, administrators)) for (var player : group) {
            if (!ids.add(player.getUUID()) || !membershipEpochs.containsKey(player.getUUID()))
                throw new IllegalArgumentException("Invalid voice audience");
        }
    }
}
