package net.methanium.veiled.game.content.core;

import static net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration.Production.*;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.core.abilities.policy.PlagueSchedule;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.synergy.RoleCapabilities;
import net.methanium.veiled.game.content.role.synergy.RoleCapability;
import net.methanium.veiled.game.knowledge.information.publicmodel.LethalDeclaration;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicLethalPolicy;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicLethalPolicy.Contribution;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicLethalPolicy.GrantedAttack;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicLethalPolicy.Requirement;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicNightInputs;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;

public final class CorePublicLethalPolicies {
    private static final Map<String, LethalDeclaration> DECLARATIONS = buildDeclarations();

    private CorePublicLethalPolicies() {}

    public static Map<String, LethalDeclaration> declarations() {
        return DECLARATIONS;
    }

    private static final Set<String> MUTABLE_ATTACKS = Set.of(
        "imp_kill", "fang_gu_kill", "headsman_kill", "mimic_kill", "marionettist_kill", "shabaloth_kill",
        "greater_imp_kill", "po_kill", "tyrant_kill", "hitman_kill", "hunter_guess", "tribunal_kill", "godfather_kill",
        "assassin_kill", "scythe_anchor", "potential_man_attempt", "reaper_kill", "reaper_execution_attack",
        "gambler_guess", "floh_check", "plaguebearer_infect", "slayer_shot", "suicide_bomber_detonate");
    private static final Set<String> ACQUIRED_ATTACKS = Set.of(
        "imp_kill", "fang_gu_kill", "headsman_kill", "mimic_kill", "marionettist_kill", "shabaloth_kill",
        "greater_imp_kill", "po_kill", "tyrant_kill", "hitman_kill", "hunter_guess", "tribunal_kill", "scythe_anchor",
        "potential_man_attempt", "reaper_kill", "reaper_execution_attack", "hydra_resolve");

    public static PublicLethalPolicy.Grants grants(ContentCatalog content, Set<String> possibleRoles) {
        var pool = possibleRoles.stream().sorted().map(content::role).toList();
        var attacks = pool.stream().flatMap(role -> role.abilityIds().stream()).filter(MUTABLE_ATTACKS::contains)
            .distinct().sorted().map(content::ability).toList();
        var instigators = pool.stream().filter(role -> role.archetype() == RoleArchetype.INSTIGATOR).toList();
        boolean mutationPossible = possibleRoles.contains("potential_man_burdener");
        return (inputs, source, role) -> Stream.concat(
            mutationPossible ? mutations(content, pool, attacks, inputs, source, role) : Stream.empty(),
            role.abilityIds().contains("snake_charmer_choose") ? acquisitions(content, instigators, inputs, source) : Stream.empty());
    }

    private static Stream<GrantedAttack> mutations(ContentCatalog content, List<RoleDefinition> pool,
            List<AbilityDefinition> attacks, PublicNightInputs inputs, UUID source, RoleDefinition role) {
        if (!inputs.aliveBeforeNight().contains(source)) return Stream.empty();
        var origins = role.abilityIds().stream().map(content::ability).filter(ability ->
            ability.trigger() == AbilityTrigger.ACTIVE_NIGHT
                && (ability.targetRule() == TargetRules.LIVING_PLAYER || ability.targetRule() == TargetRules.OTHER_LIVING_PLAYER)
                && (ability.availabilityRule() == AbilityAvailability.ALWAYS
                    || inputs.round() > 0 && ability.availabilityRule() == AbilityAvailability.NOT_FIRST_NIGHT)).toList();
        if (origins.isEmpty()) return Stream.empty();

        var witnesses = inputs.seats().stream().filter(inputs.aliveBeforeNight()::contains).filter(player -> !player.equals(source)).toList();
        if (witnesses.isEmpty()) return Stream.empty();
        var potentialMan = new Requirement(witnesses, candidate -> candidate.id().equals("potential_man_burdener"));
        return attacks.stream().filter(attack -> !RoleCapabilities.abilityHas(attack.id(), RoleCapability.INSTIGATOR_NIGHT_KILL)
                || role.team() == Team.BAD)
            .filter(attack -> origins.stream().anyMatch(origin -> !origin.id().equals(attack.id())
                && (attack.resolutionTiming() != ResolutionTiming.NIGHT_LOCK || origin.resolutionTiming() == ResolutionTiming.NIGHT_LOCK)))
            .map(attack -> mutationPolicy(content, pool, attack.id()))
            .filter(java.util.Objects::nonNull)
            .map(policy -> new GrantedAttack(role, policy, List.of(potentialMan), null));
    }

    private static PublicLethalPolicy mutationPolicy(ContentCatalog content, List<RoleDefinition> pool, String abilityId) {
        return switch (abilityId) {
            case "slayer_shot" -> (in, source) -> living(0, ignored -> 1, false).contributions(in, source)
                .map(group -> requiring(group, group.victims().stream().toList(), role -> canRegisterAsInstigator(role, pool)));
            case "suicide_bomber_detonate" -> (in, source) -> in.aliveBeforeNight().size() < 6 ? Stream.empty()
                : living(0, ignored -> 2, true).contributions(in, source)
                    .filter(group -> group.victims().size() == 1 || group.victims().contains(source));
            case "po_kill" -> laterNight(1, true);
            case "plaguebearer_infect" -> CorePublicLethalPolicies::plagueAttack;
            default -> {
                var declaration = content.publicLethalDeclarations().get(abilityId);
                yield declaration == null ? null : declaration.policy();
            }
        };
    }

    private static boolean canRegisterAsInstigator(RoleDefinition role, List<RoleDefinition> pool) {
        var identities = Stream.of(new RegistrationIdentity(role.id(), role.team(), role.archetype()));
        for (var binding : role.registrationModifiers()) {
            identities = identities.flatMap(identity -> binding.modifier().publicPossibilities(pool, identity).stream());
        }
        return identities.anyMatch(identity -> identity.archetype() == RoleArchetype.INSTIGATOR);
    }

    private static Stream<GrantedAttack> acquisitions(ContentCatalog content, List<RoleDefinition> instigators,
            PublicNightInputs in, UUID source) {
        if (!in.aliveBeforeNight().contains(source)) return Stream.empty();
        return instigators.stream().flatMap(role -> role.abilityIds().stream().filter(ACQUIRED_ATTACKS::contains)
            .flatMap(ability -> in.seats().stream().filter(in.aliveBeforeNight()::contains).filter(old -> !old.equals(source))
                .map(old -> {
                    var witness = new Requirement(List.of(old), candidate -> candidate.id().equals(role.id()));
                    var policy = ability.equals("po_kill") ? laterNight(1, true)
                        : ability.equals("reaper_execution_attack") ? (PublicLethalPolicy) (inputs, actor) -> reaperExecution(inputs, actor, old)
                        : content.publicLethalDeclarations().get(ability).policy();
                    return new GrantedAttack(role, policy, List.of(witness), old);
                })));
    }

    private static Map<String, LethalDeclaration> buildDeclarations() {
        var declarations = new LinkedHashMap<String, LethalDeclaration>();
        add(declarations, laterNight(1, true), "imp_kill", "fang_gu_kill", "headsman_kill", "mimic_kill", "marionettist_kill");
        add(declarations, laterNight(2, true), "shabaloth_kill", "hydra_resolve");
        add(declarations, (in, source) -> laterNight(2, true).contributions(in, source)
            .filter(group -> group.victims().size() == 1 || !group.victims().contains(source)), "greater_imp_kill");
        add(declarations, (in, source) -> laterNight(in.round() > 1 ? 3 : 1, true).contributions(in, source), "po_kill");
        add(declarations, (in, source) -> laterNight(in.executions().isEmpty() ? 2 : 1, false).contributions(in, source), "tyrant_kill");
        add(declarations, laterNight(1, false), "hitman_kill");
        add(declarations, (in, source) -> laterNight(1, false).contributions(in, source)
            .map(group -> requiring(group, group.victims().stream().toList(), role -> role.team() != Team.BAD)), "hunter_guess");
        add(declarations, (in, source) -> laterNight(1, false).contributions(in, source)
            .filter(group -> tribunalTargets(in, source).containsAll(group.victims())), "tribunal_kill");
        add(declarations, (in, source) -> in.daytimeVictims().isEmpty() ? Stream.empty()
            : laterNight(1, false).contributions(in, source)
                .map(group -> requiring(group, in.daytimeVictims(), role -> role.archetype() == RoleArchetype.BURDENER)), "godfather_kill");
        add(declarations, living(0, in -> 1, false), "assassin_kill", "scythe_anchor");
        add(declarations, laterNight(1, false), "scythe_step");
        add(declarations, laterNight(1, true), "harbinger_kill");
        add(declarations, living(0, in -> 1, true), "potential_man_attempt");
        add(declarations, (in, source) -> in.executions().isEmpty()
            ? laterNight(1, true).contributions(in, source) : Stream.empty(), "reaper_kill");
        add(declarations, CorePublicLethalPolicies::reaperExecution, "reaper_execution_attack");
        add(declarations, (in, source) -> laterNight(1, true).contributions(in, source)
            .filter(group -> group.victims().contains(source)), "gambler_guess");
        add(declarations, (in, source) -> in.flohCompliant().contains(source) ? Stream.empty()
            : laterNight(1, true).contributions(in, source).filter(group -> group.victims().contains(source)), "floh_check");
        add(declarations, CorePublicLethalPolicies::grandmother, "grandmother_death");
        add(declarations, (in, source) -> {
            var choice = in.moonchildChoices().get(source);
            if (choice == null || !in.victims().contains(choice)) return Stream.empty();
            return Stream.of(new Contribution(Set.of(choice), in.round(),
                List.of(new Requirement(List.of(choice), role -> role.team() == Team.GOOD)), null));
        }, "moonchild_choice");
        add(declarations, CorePublicLethalPolicies::scheduledPlagueAttack, "plaguebearer_infect");
        add(declarations, (in, source) -> self(in, source).filter(group -> in.victims().size() > 1), "tinkerer_death_check");
        add(declarations, CorePublicLethalPolicies::tinkererTargeted, "tinkerer_targeted_check");

        declarations.put("hostage_kill", new LethalDeclaration(Set.of(DIRECT, SCHEDULED), null,
            "Daytime or after the Coroner reading"));
        declarations.put("adder_poison", new LethalDeclaration(SCHEDULED, (in, source) ->
            in.previousResolvedRound() >= 0 && in.aliveBeforePreviousNight().contains(source)
                ? groups(in, source, 1, false, in.previousResolvedRound()) : Stream.empty(), null));
        declarations.put("vendetta_retaliation", new LethalDeclaration(SCHEDULED, CorePublicLethalPolicies::vendetta, null));

        for (var id : List.of("slayer_shot", "suicide_bomber_detonate", "witch_trigger", "vote_curse_trigger",
                "tinkerer_morning_check", "tinkerer_meeting_check", "tinkerer_evening_check", "tinkerer_nominate_check",
                "tinkerer_nominated_check", "tinkerer_yes_vote_check", "tinkerer_board_check", "tinkerer_early_end_check",
                "plaguebearer_spread")) {
            declarations.put(id, new LethalDeclaration(DIRECT, null, "Outside night resolution"));
        }
        declarations.put("virgin_trigger", new LethalDeclaration(EXECUTION, null, "Meeting execution"));
        declarations.put("devourer_devour", new LethalDeclaration(NONE, null, "Applies Devoured without a death"));
        return Map.copyOf(declarations);
    }

    private static void add(Map<String, LethalDeclaration> declarations, PublicLethalPolicy policy, String... ids) {
        for (String id : ids) {
            if (declarations.putIfAbsent(id, new LethalDeclaration(DIRECT, policy, null)) != null)
                throw new IllegalArgumentException("Duplicate lethal declaration for " + id);
        }
    }

    private static PublicLethalPolicy laterNight(int maximum, boolean allowSelf) {
        return living(1, in -> maximum, allowSelf);
    }

    private static PublicLethalPolicy living(int firstRound, ToIntFunction<PublicNightInputs> capacity, boolean allowSelf) {
        return (in, source) -> in.round() >= firstRound && in.aliveBeforeNight().contains(source)
            ? groups(in, source, capacity.applyAsInt(in), allowSelf, in.round()) : Stream.empty();
    }

    private static Stream<Contribution> groups(PublicNightInputs in, UUID source, int maximum, boolean allowSelf, int roleRound) {
        var candidates = in.seats().stream().filter(in.victims()::contains)
            .filter(victim -> allowSelf || !victim.equals(source)).toList();
        return IntStream.rangeClosed(1, Math.min(maximum, candidates.size())).boxed()
            .flatMap(size -> groups(candidates, size, 0, Set.of()))
            .map(group -> new Contribution(group, roleRound, List.of(), null));
    }

    private static Stream<Set<UUID>> groups(List<UUID> victims, int left, int next, Set<UUID> chosen) {
        if (left == 0) return Stream.of(chosen);
        return IntStream.rangeClosed(next, victims.size() - left).boxed().flatMap(index -> {
            var group = new LinkedHashSet<>(chosen);
            group.add(victims.get(index));
            return groups(victims, left - 1, index + 1, group);
        });
    }

    private static Stream<Contribution> self(PublicNightInputs in, UUID source) {
        return in.aliveBeforeNight().contains(source) && in.victims().contains(source)
            ? Stream.of(new Contribution(Set.of(source), in.round(), List.of(), null)) : Stream.empty();
    }

    private static Stream<Contribution> plagueAttack(PublicNightInputs in, UUID source) {
        return living(0, ignored -> 1, false).contributions(in, source)
            .map(group -> requiring(group, group.victims().stream().toList(), role ->
                role.archetype() == RoleArchetype.BURDENER || role.archetype() == RoleArchetype.ACCOMPLICE));
    }

    private static Stream<Contribution> scheduledPlagueAttack(PublicNightInputs in, UUID source) {
        int round = in.round();
        int interval = in.plagueInterval();
        var scheduled = new Requirement(List.of(source), (role, start) -> PlagueSchedule.infectionNight(round, start, interval)
            || in.previousResolvedRound() < round - 1 && PlagueSchedule.infectionNight(round - 1, start, interval));
        return plagueAttack(in, source).map(group -> group.requiring(List.of(scheduled)));
    }

    private static Stream<Contribution> tinkererTargeted(PublicNightInputs in, UUID source) {
        if (in.victims().size() > 1) return self(in, source);
        var otherLiving = in.seats().stream().filter(in.aliveBeforeNight()::contains)
            .filter(player -> !player.equals(source)).toList();
        return self(in, source).map(group -> requiring(group, otherLiving, role -> in.targetingRoles().contains(role.id())));
    }

    private static Stream<Contribution> grandmother(PublicNightInputs in, UUID source) {
        return self(in, source).flatMap(ownDeath -> in.seats().stream().filter(in.victims()::contains)
            .filter(linked -> !linked.equals(source)).map(linked -> new Contribution(ownDeath.victims(), in.round(),
                List.of(new Requirement(List.of(linked), role -> role.team() == Team.GOOD)), linked)));
    }

    private static Set<UUID> tribunalTargets(PublicNightInputs in, UUID source) {
        if (in.executions().isEmpty()) return in.aliveBeforeNight();
        var voters = in.executions().getLast().countedVoters().stream()
            .filter(in.aliveBeforeNight()::contains).filter(voter -> !voter.equals(source)).toList();
        return voters.isEmpty() ? in.aliveBeforeNight() : Set.copyOf(voters);
    }

    private static Stream<Contribution> reaperExecution(PublicNightInputs in, UUID source) {
        return reaperExecution(in, source, null);
    }

    private static Stream<Contribution> reaperExecution(PublicNightInputs in, UUID source, UUID formerHolder) {
        if (in.executions().isEmpty()) return Stream.empty();
        var executed = in.executions().getLast().victim();
        var candidates = new java.util.ArrayList<UUID>();
        int start = in.seats().indexOf(executed);
        for (int offset = 1; offset < in.seats().size(); offset++) {
            var candidate = in.seats().get((start + offset) % in.seats().size());
            if (!candidate.equals(source) && in.aliveBeforeNight().contains(candidate)) candidates.add(candidate);
        }
        return laterNight(1, false).contributions(in, source).flatMap(group -> {
            var target = group.victims().iterator().next();
            int index = candidates.indexOf(target);
            if (index < 0) return Stream.empty();
            var requirements = new java.util.ArrayList<Requirement>();
            if (candidates.subList(0, index).contains(formerHolder)) return Stream.empty();
            if (!target.equals(formerHolder)) requirements.add(new Requirement(List.of(target), role -> role.team() == Team.GOOD));
            candidates.subList(0, index).forEach(earlier -> requirements.add(new Requirement(List.of(earlier), role -> role.team() != Team.GOOD)));
            return Stream.of(new Contribution(group.victims(), group.roleRound(), requirements, null));
        });
    }

    private static Stream<Contribution> vendetta(PublicNightInputs in, UUID source) {
        return retaliations(in, 0, Set.of(), List.of()).filter(result -> !result.victims().isEmpty());
    }

    private static Stream<Contribution> retaliations(PublicNightInputs in, int next, Set<UUID> victims, List<Requirement> requirements) {
        if (next == in.executions().size()) return Stream.of(new Contribution(victims, in.round(), requirements, null));
        var execution = in.executions().get(next);
        return Stream.concat(retaliations(in, next + 1, victims, requirements), execution.countedVoters().stream()
            .filter(in.victims()::contains).filter(in.aliveBeforeNight()::contains).filter(victim -> !victims.contains(victim))
            .flatMap(victim -> {
                var chosen = new LinkedHashSet<>(victims);
                chosen.add(victim);
                var prerequisites = new java.util.ArrayList<>(requirements);
                prerequisites.add(new Requirement(List.of(execution.victim()), role -> role.archetype() == RoleArchetype.ACCOMPLICE));
                return retaliations(in, next + 1, chosen, prerequisites);
            }));
    }

    private static Contribution requiring(Contribution contribution, List<UUID> witnesses, Predicate<RoleDefinition> requirement) {
        return new Contribution(contribution.victims(), contribution.roleRound(), List.of(new Requirement(witnesses, requirement)),
            contribution.instigatorVictim());
    }
}
