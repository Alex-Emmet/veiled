package net.methanium.veiled.game.role;

import java.util.HashMap;
import java.util.Map;

public final class RosterRoleWeights {
    private final Map<String, Double> logWeights = new HashMap<>();

    public double weight(RoleDefinition role) {
        return Math.exp(logWeight(RoleSamplingIdentity.of(role.id())));
    }

    public double logWeight(String identity) { return logWeights.getOrDefault(identity, 0.0); }

    public void setLogWeight(String identity, double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid role sampling weight");
        logWeights.put(identity, value);
    }

    Map<String, Double> snapshot() { return Map.copyOf(logWeights); }
    void replaceWith(Map<String, Double> values) {
        logWeights.clear();
        logWeights.putAll(values);
    }
}
