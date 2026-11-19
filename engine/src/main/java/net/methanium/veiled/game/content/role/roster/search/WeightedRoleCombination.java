package net.methanium.veiled.game.content.role.roster.search;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.ToDoubleFunction;

public final class WeightedRoleCombination {
    private WeightedRoleCombination() {}

    public static double[][] suffixWeights(List<RoleDefinition> roles, int slots,
            ToDoubleFunction<RoleDefinition> weight) {
        if (slots < 0 || slots > roles.size()) throw new IllegalArgumentException("Invalid slot count");
        double[][] suffix = new double[roles.size() + 1][slots + 1];
        suffix[roles.size()][0] = 1.0;
        for (int i = roles.size() - 1; i >= 0; i--) {
            suffix[i][0] = 1.0;
            double w = weight.applyAsDouble(roles.get(i));
            if (!(w > 0.0) || !Double.isFinite(w)) throw new IllegalArgumentException("Invalid role weight");
            for (int k = 1; k <= slots; k++) suffix[i][k] = suffix[i + 1][k] + w * suffix[i + 1][k - 1];
        }
        return suffix;
    }

    public static List<RoleDefinition> sample(List<RoleDefinition> roles, int slots,
            ToDoubleFunction<RoleDefinition> weight, Random random) {
        double[][] suffix = suffixWeights(roles, slots, weight);
        if (!(suffix[0][slots] > 0.0) || !Double.isFinite(suffix[0][slots]))
            throw new IllegalArgumentException("Invalid combination weight");
        List<RoleDefinition> result = new ArrayList<>();
        int remaining = slots;
        for (int i = 0; i < roles.size() && remaining > 0; i++) {
            double take = weight.applyAsDouble(roles.get(i)) * suffix[i + 1][remaining - 1];
            if (random.nextDouble() * suffix[i][remaining] < take) {
                result.add(roles.get(i));
                remaining--;
            }
        }
        if (remaining != 0) throw new IllegalStateException("Incomplete selection");
        return List.copyOf(result);
    }
}
