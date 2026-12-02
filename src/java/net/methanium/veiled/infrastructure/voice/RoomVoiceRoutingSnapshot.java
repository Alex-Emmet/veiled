package net.methanium.veiled.infrastructure.voice;

import java.util.*;

public record RoomVoiceRoutingSnapshot(UUID epoch, UUID groupId, Set<UUID> waiting, Set<UUID> matchAssociated,
        boolean closing, Object apiIdentity) {
    public RoomVoiceRoutingSnapshot { waiting = Set.copyOf(waiting); matchAssociated = Set.copyOf(matchAssociated); }
    public static RoomVoiceRoutingSnapshot publicLobby() { return new RoomVoiceRoutingSnapshot(null, null, Set.of(), Set.of(), false, null); }
    public enum Decision { ALLOW, DENY, DELEGATE }
    public Decision route(UUID sender, UUID receiver, String source, UUID senderGroup, UUID receiverGroup) {
        if (epoch == null) return Decision.DELEGATE;
        if (closing || sender == null || receiver == null) return Decision.DENY;
        if (waiting.contains(sender) && waiting.contains(receiver))
            return "group".equals(source) && groupId != null && groupId.equals(senderGroup) && groupId.equals(receiverGroup)
                ? Decision.ALLOW : Decision.DENY;
        return matchAssociated.contains(sender) && matchAssociated.contains(receiver) ? Decision.DELEGATE : Decision.DENY;
    }
}
