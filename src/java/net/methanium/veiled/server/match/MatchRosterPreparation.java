package net.methanium.veiled.server.match;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.abilities.policy.HitmanEligibleRoles;
import net.methanium.veiled.game.content.core.roles.setup.HitmanRoleSetup;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules;
import net.methanium.veiled.game.content.role.roster.search.PreparedPublicRoster;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.RosterPreflight;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyQueries;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.game.content.setup.MatchSetupPlan;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.server.runtime.VeiledOperationException;

import static net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_PUBLIC_TARGET_LIST;
import static net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH;

public record MatchRosterPreparation(ContentCatalog content, RosterConfiguration configuration, MatchParameters parameters,
        List<UUID> players, Map<UUID, String> pins, long seed) {
    private static final WorldIoExecutor WORKERS = new WorldIoExecutor("Veiled-Roster-Preparation", 4);

    public MatchRosterPreparation {
        players = List.copyOf(players);
        pins = Map.copyOf(pins);
    }

    public record Prepared(RoleRoster roster, MatchSetupPlan setup, PreparedPublicRoster publicRoster,
            List<RoleSynergyIssue> selectedWarnings) {}

    public WorldIoExecutor.CancellableSubmission<Prepared> submit() {
        var cancelled = new AtomicBoolean();
        return WORKERS.submitCancellable(() -> prepare(() -> {
            if (cancelled.get()) throw new CancellationException("Match roster preparation cancelled");
        }), () -> cancelled.set(true));
    }

    private Prepared prepare(Runnable checkCancellation) {
        var planner = new RosterPlanner(content, checkCancellation);
        var analysis = new RosterAnalysisService(planner);
        var validator = new RosterConfigurationValidator(content, analysis);
        var issues = validator.validate(configuration, players.size()).issues().stream()
            .map(issue -> new ValidationIssue(IssueSeverity.ERROR, issue.code(), "roster", issue.arguments())).toList();
        if (!issues.isEmpty()) throw VeiledOperationException.validation("error.veiled.match.start_blocked", issues);

        if (!players.containsAll(pins.keySet()) || !configuration.possibleRoleIds().containsAll(pins.values())
                || !pins.isEmpty() && planner.findWithForcedRoles(configuration, players.size(),
                    pins.values().stream().sorted().map(content::role).toList()).isEmpty()) {
            throw VeiledOperationException.validation("error.veiled.match.start_blocked", List.of(
                new ValidationIssue(IssueSeverity.ERROR, "game.admin_role_assignments.invalid", "adminRoleAssignments")));
        }

        boolean hitmanPossible = configuration.possibleRoleIds().contains("hitman");
        boolean publicHitmanContract = parameters.roleRules().get(HITMAN_PUBLIC_TARGET_LIST);
        int hitmanTargetCount = parameters.roleRules().get(HITMAN_TARGET_LIST_LENGTH);
        if (hitmanPossible && hitmanTargetCount > validator.minimumVillagerBurdenerSlots(configuration, players.size())) {
            throw VeiledOperationException.validation("error.veiled.match.start_blocked", List.of(new ValidationIssue(
                IssueSeverity.ERROR, "game.hitman.contract_too_large", "hitmanTargetListLength", List.of(
                    Integer.toString(hitmanTargetCount),
                    Integer.toString(validator.minimumVillagerBurdenerSlots(configuration, players.size()))))));
        }

        checkCancellation.run();
        var sampling = new RosterSamplingRules(roster -> !hitmanPossible
            || !publicHitmanContract && !roster.containsRole("hitman")
            || HitmanEligibleRoles.hitmanEligibleRoles(roster).size() >= hitmanTargetCount,
            "hitman:" + hitmanPossible + ":" + publicHitmanContract + ":" + hitmanTargetCount);
        try (var allocator = new RosterAllocator(content, planner, checkCancellation)) {
            var roster = allocator.allocate(players, configuration, pins, sampling, new Random(RandomDomain.ROSTER.seed(seed)));
            checkCancellation.run();
            var setup = HitmanRoleSetup.planForRoster(configuration, parameters, content, roster, seed);
            var errors = RosterPreflight.validateAssignments(configuration, roster, content, players, pins);
            if (!errors.isEmpty()) throw new IllegalStateException("RosterPlanner produced an invalid roster: " + errors);
            var synergy = new RoleSynergyValidator(planner, new RoleSynergyQueries(content, planner));
            var publicRoster = PreparedPublicRoster.capture(content, configuration, players.size(), analysis);
            return new Prepared(roster, setup, publicRoster, synergy.analyzeSelected(roster, configuration, parameters.roleRules()));
        }
    }
}
