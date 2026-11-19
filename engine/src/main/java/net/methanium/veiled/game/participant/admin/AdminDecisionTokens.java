package net.methanium.veiled.game.participant.admin;


import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.session.error.GameRuleException;

public final class AdminDecisionTokens {
    private final Map<AdminDecisionRef, UUID> tokens = new HashMap<>();
    private final Map<UUID, AdminDecisionRef> references = new HashMap<>();

    public UUID issue(AdminDecisionRef reference) {
        return tokens.computeIfAbsent(reference, value -> {
            UUID token = UUID.randomUUID();
            references.put(token, value);
            return token;
        });
    }
    public AdminDecisionRef require(UUID token, UUID owner) {
        var reference = references.get(token);
        if (reference == null || !reference.owner().equals(owner)) throw new GameRuleException("STALE_ADMIN_DECISION");
        return reference;
    }
}
