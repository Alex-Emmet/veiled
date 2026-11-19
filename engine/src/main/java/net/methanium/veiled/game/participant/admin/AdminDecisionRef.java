package net.methanium.veiled.game.participant.admin;

import java.util.UUID;

public sealed interface AdminDecisionRef {
    UUID matchId();
    UUID owner();
    enum NightKind { ABILITY, COLLECTIVE }
    record Night(UUID matchId, UUID owner, NightKind kind, UUID instanceId, UUID windowId,
        int round, int roleGeneration, long lifeRevision) implements AdminDecisionRef {}
    record Prompt(UUID matchId, UUID owner, UUID promptId, int acquiredRoleGeneration) implements AdminDecisionRef {}
    record Deferred(UUID matchId, UUID owner, UUID choiceId, int acquiredRoleGeneration) implements AdminDecisionRef {}
}
