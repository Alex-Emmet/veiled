package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.game.ContentCatalog;
import net.methanium.veiled.game.information.PublicRosterModel;
import net.methanium.veiled.game.information.PublicRosterPossibilities;

public final class RosterInformationSafetyValidator {
    public record Issue(String code) {}

    private final RosterPlanner planner;

    public RosterInformationSafetyValidator(ContentCatalog content, RosterPlanner planner) {
        this.planner = planner;
    }

    public List<Issue> validate(RosterConfiguration configuration, int playerCount) {
        PublicRosterModel model = PublicRosterPossibilities.model(configuration, playerCount, planner);
        if (model.scenarios().isEmpty()) return List.of();
        List<Issue> issues = new ArrayList<>();
        if (model.roleCanAppear("chef") && PublicRosterPossibilities.possibleChefCounts(model).size() < 2) {
            issues.add(new Issue("roster.information.chef_singleton"));
        }
        if (model.roleCanAppear("clockmaker") && PublicRosterPossibilities.possibleClockmakerDistances(model).size() < 2) {
            issues.add(new Issue("roster.information.clockmaker_singleton"));
        }
        if (model.roleCanAppear("sage") && playerCount < 4) {
            issues.add(new Issue("roster.information.sage_singleton"));
        }
        if (model.roleCanAppear("spy") && !spyHasAlternative(configuration, playerCount)) {
            issues.add(new Issue("roster.information.spy_fixed"));
        }
        return List.copyOf(issues);
    }

    private boolean spyHasAlternative(RosterConfiguration configuration, int playerCount) {
        var witness = planner.findIncluding(configuration, playerCount, "spy");
        if (witness.isEmpty()) return true;
        return witness.get().selectedRoles().stream().filter(role -> !role.id().equals("spy"))
            .anyMatch(role -> planner.findIncludingExcluding(configuration, playerCount, "spy", role.id()).isPresent());
    }
}
