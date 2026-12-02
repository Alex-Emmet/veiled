package net.methanium.veiled.server.match;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.abilities.policy.HitmanEligibleRoles;
import net.methanium.veiled.game.content.core.roles.setup.HitmanRoleSetup;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterSamplingRules;
import net.methanium.veiled.game.content.role.roster.search.PreparedPublicRoster;
import net.methanium.veiled.game.content.role.roster.search.RosterAllocator;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.roster.search.RosterPreflight;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyQueries;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.game.content.setup.MatchSetupPlan;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.session.state.MatchParameters;
import net.methanium.veiled.infrastructure.roster.FileExactRosterStore;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.methanium.veiled.server.setup.PublicRosterPreparation;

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
            List<RoleSynergyIssue> publicSynergy, List<RoleSynergyIssue> selectedWarnings) {}

    public WorldIoExecutor.CancellableSubmission<Prepared> submit() {
        return submit(null);
    }

    public WorldIoExecutor.CancellableSubmission<Prepared> submit(PublicRosterPreparation.Ready preparedPublic) {
        var cancelled = new AtomicBoolean();
        long submitted = System.nanoTime();
        return WORKERS.submitCancellable(() -> {
            PerformanceRegistry.shared.recordQueueWait(PerformanceStage.ROSTER_PREPARE, System.nanoTime() - submitted);
            return PerformanceTimer.measure(PerformanceStage.ROSTER_PREPARE, () -> prepare(preparedPublic, () -> {
                if (cancelled.get()) throw new CancellationException("Match roster preparation cancelled");
            }));
        }, () -> cancelled.set(true));
    }

    private Prepared prepare(PublicRosterPreparation.Ready preparedPublic, Runnable checkCancellation) {
        if (preparedPublic == null) {
            preparedPublic = PublicRosterPreparation.prepare(new PublicRosterPreparation.Key(content, configuration,
                parameters.roleRules(), players, 0, pins), checkCancellation);
        }
        var key = preparedPublic.key();
        if (key.content() != content || !key.configuration().equals(configuration) || !key.participants().equals(players)
                || !parameters.roleRules().equals(key.rules()) || !key.pins().equals(pins)) {
            throw new IllegalArgumentException("Prepared public roster does not match the start inputs");
        }
        var issues = preparedPublic.validation().issues().stream()
            .map(issue -> new ValidationIssue(IssueSeverity.ERROR, issue.code(), "roster", issue.arguments())).toList();
        if (!issues.isEmpty()) throw VeiledOperationException.validation("error.veiled.match.start_blocked", issues);

        if (!preparedPublic.pinsFeasible()) {
            throw VeiledOperationException.validation("error.veiled.match.start_blocked", List.of(
                new ValidationIssue(IssueSeverity.ERROR, "game.admin_role_assignments.invalid", "adminRoleAssignments")));
        }

        boolean hitmanPossible = configuration.possibleRoleIds().contains("hitman");
        boolean publicHitmanContract = parameters.roleRules().get(HITMAN_PUBLIC_TARGET_LIST);
        int hitmanTargetCount = parameters.roleRules().get(HITMAN_TARGET_LIST_LENGTH);
        if (hitmanPossible && hitmanTargetCount > preparedPublic.minimumHitmanSlots()) {
            throw VeiledOperationException.validation("error.veiled.match.start_blocked", List.of(new ValidationIssue(
                IssueSeverity.ERROR, "game.hitman.contract_too_large", "hitmanTargetListLength", List.of(
                    Integer.toString(hitmanTargetCount),
                    Integer.toString(preparedPublic.minimumHitmanSlots())))));
        }

        checkCancellation.run();
        var sampling = new RosterSamplingRules(roster -> !hitmanPossible
            || !publicHitmanContract && !roster.containsRole("hitman")
            || HitmanEligibleRoles.hitmanEligibleRoles(roster).size() >= hitmanTargetCount,
            "hitman:" + hitmanPossible + ":" + publicHitmanContract + ":" + hitmanTargetCount);
        var planner = new RosterPlanner(content, checkCancellation);
        try (var allocator = new RosterAllocator(content, planner, checkCancellation,
                () -> new FileExactRosterStore(checkCancellation))) {
            var roster = allocator.allocate(players, configuration, pins, sampling, new Random(RandomDomain.ROSTER.seed(seed)));
            checkCancellation.run();
            var setup = HitmanRoleSetup.planForRoster(configuration, parameters, content, roster, seed);
            var errors = RosterPreflight.validateAssignments(configuration, roster, content, players, pins);
            if (!errors.isEmpty()) throw new IllegalStateException("RosterPlanner produced an invalid roster: " + errors);
            var synergy = new RoleSynergyValidator(planner, new RoleSynergyQueries(content, planner));
            preparedPublic.roster().requireInputs(content, configuration, players.size());
            return new Prepared(roster, setup, preparedPublic.roster(), preparedPublic.synergy(),
                synergy.analyzeSelected(roster, configuration, parameters.roleRules()));
        }
    }
}
