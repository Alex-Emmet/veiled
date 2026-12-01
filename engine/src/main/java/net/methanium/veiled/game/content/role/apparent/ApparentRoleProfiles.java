package net.methanium.veiled.game.content.role.apparent;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityRule;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityNature;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.AbilityExecutionMode;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetExclusion;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpecResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.participant.player.GamePlayer.RoleMutation;

/** Shares permitted targeting metadata, replacing all mechanical effects with bounded simulation. */
public final class ApparentRoleProfiles {
    private static final Set<String> SUPPORTED = Set.of("imp", "shabaloth", "greater_imp", "general", "fang_gu",
        "tribunal", "marionettist", "tyrant", "headsman", "reaper", "mimic", "po", "scythe", "hunter",
        "hitman", "adder", "plaguebearer", "devourer", "hydra", "harbinger");
    private static final Set<String> SUPPORTED_ACTIONS = Set.of("imp_kill", "shabaloth_kill", "greater_imp_kill", "fang_gu_kill",
        "tribunal_kill", "marionettist_kill", "tyrant_kill", "headsman_kill", "reaper_kill", "mimic_kill", "po_kill",
        "scythe_anchor", "hunter_guess", "hitman_kill", "adder_poison", "plaguebearer_infect", "devourer_devour",
        "harbinger_mark", "harbinger_kill", "hostage_kill");
    private ApparentRoleProfiles() {}
    public static boolean supports(String role) { return SUPPORTED.contains(role); }

    public static List<AbilityDefinition> definitions(GameSession session, String role) {
        if (!supports(role)) throw new IllegalArgumentException("Unsupported apparent Instigator: " + role);
        var owned = new java.util.LinkedHashSet<>(session.content().role(role).abilityIds());
        if (session.possibleRoleIds().contains("harbinger")) owned.add("harbinger_kill");
        if (session.players().stream().anyMatch(player -> player.role() != null && player.role().definition().id().equals("hostage"))) owned.add("hostage_kill");
        var result = new java.util.ArrayList<AbilityDefinition>();
        if (role.equals("hydra")) result.add(inert(session.content().ability("hydra_resolve"), "hydra_consensus",
            (context, target) -> true, context -> net.methanium.veiled.game.mechanics.action.night.CollectiveNightActionService.HYDRA_TARGETS,
            AbilityAvailability.NOT_FIRST_NIGHT));
        result.addAll(owned.stream().map(session.content()::ability)
            .filter(ability -> ability.actionWindow() != ActionWindow.NONE).map(ability -> {
                if (!SUPPORTED_ACTIONS.contains(ability.id())) throw new IllegalArgumentException("Unsupported apparent action: " + ability.id());
                TargetRule rule = ability.targetRule();
                TargetSpecResolver targets = ability::effectiveTargetSpec;
                AbilityAvailabilityRule available = ability.availabilityRule();
                switch (ability.id()) {
                    case "po_kill" -> {
                        targets = context -> session.apparentRoles().state(context.actor().id()).poChargeRound == session.round() - 1
                            ? TargetSpec.exactlyPlayers(3, true, true) : TargetSpec.playerList(0, 1, true, true);
                        rule = (context, target) -> true; // The profile's typed specification owns cardinality.
                    }
                    case "scythe_anchor" -> available = context -> session.apparentRoles().state(context.actor().id()).route == null;
                    case "hunter_guess" -> {
                        rule = TargetRules.playerRoleGuess(false);
                        targets = context -> excluded(new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
                            session.players().stream().filter(player -> session.apparentRoles().state(context.actor().id())
                                    .perceivedTeam.get(player.id()) == net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE)
                                .map(GamePlayer::id).collect(java.util.stream.Collectors.toSet()), "tooltip.veiled.target.hunter_ally");
                    }
                    case "devourer_devour" -> {
                        rule = TargetRules.LIVING_PLAYER;
                        targets = context -> excluded(TargetSpec.player(true, false), session.apparentRoles().state(context.actor().id()).devoured,
                            "tooltip.veiled.target.already_devoured");
                    }
                    case "plaguebearer_infect" -> {
                        rule = TargetRules.LIVING_PLAYER;
                        targets = context -> excluded(TargetSpec.player(true, false), session.apparentRoles().state(context.actor().id()).infected,
                            "tooltip.veiled.target.already_plague_infected");
                        available = context -> {
                            int offset = session.round() - session.apparentRoles().state(context.actor().id()).plagueStartRound;
                            int interval = session.matchParameters().roleRules().get(net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_INFECTION_INTERVAL);
                            return offset >= 0 && (interval == 0 ? offset == 0 : offset % interval == 0);
                        };
                    }
                    case "harbinger_kill" -> available = context -> session.apparentRoles().harbingerAttack(context.actor());
                    case "hostage_kill" -> available = context -> {
                        var state = session.apparentRoles().state(context.actor().id());
                        return state.perceivedLeader && state.hostage != null && session.presentation().publiclyAlive(state.hostage)
                            && (session.phase() != net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION || state.hostageOrderRound != session.round());
                    };
                    default -> { }
                }
                return inert(ability, ability.id(), rule, targets, available);
            }).toList());
        return List.copyOf(result);
    }

    public static void install(GameSession session, GamePlayer player, RoleDefinition apparent) {
        var abilities = new ArrayList<AbilityInstance>();
        for (var definition : definitions(session, apparent.id())) {
            var ability = session.prepareAbilityInstance(player.id(), player.roleGeneration(), abilities.size(), definition);
            ability.setNature(AbilityNature.APPARENT);
            abilities.add(ability);
        }
        player.role().setApparentDefinition(apparent);
        RoleMutation.refreshApparentAbilities(player, abilities);
    }

    public static void installSetupProfile(GameSession session, GamePlayer player, RoleDefinition apparent,
            AbilityExecutionMode executionMode) {
        var role = player.role();
        int previous = player.roleGeneration();
        int generation = Math.incrementExact(previous);
        var abilities = new ArrayList<AbilityInstance>();
        for (var id : apparent.abilityIds()) {
            var ability = session.prepareAbilityInstance(player.id(), generation, abilities.size(), session.content().ability(id));
            ability.setExecutionMode(executionMode);
            abilities.add(ability);
        }

        for (var ability : player.abilities()) session.actions().invalidateAbility(ability.instanceId());
        role.setApparentDefinition(apparent);
        if (executionMode == AbilityExecutionMode.NORMAL) role.setFunctionalDefinition(apparent);
        RoleMutation.install(player, previous, role, player.teamOverride(), abilities);
    }

    public static List<java.util.UUID> killBadgeTargets(GameSession session, GamePlayer actor, String slot, AbilityTarget target) {
        if (target == null) return List.of();
        return switch (slot) {
            case "imp_kill", "shabaloth_kill", "greater_imp_kill", "fang_gu_kill", "tribunal_kill", "marionettist_kill",
                    "tyrant_kill", "headsman_kill", "reaper_kill", "mimic_kill", "po_kill", "hitman_kill", "hydra_consensus", "harbinger_kill" ->
                switch (target) {
                    case AbilityTarget.PlayerTarget player -> List.of(player.playerId());
                    case AbilityTarget.PlayerListTarget players -> players.players();
                    default -> List.of();
                };
            case "hunter_guess" -> List.of(((AbilityTarget.PlayerRoleGuessTarget) target).player());
            case "scythe_anchor" -> List.of(((AbilityTarget.PlayerDirectionTarget) target).playerId());
            case "hostage_kill" -> {
                var hostage = session.apparentRoles().state(actor.id()).hostage;
                yield hostage == null ? List.of() : List.of(hostage);
            }
            default -> List.of();
        };
    }

    private static TargetSpec excluded(TargetSpec spec, java.util.Set<java.util.UUID> excluded, String reason) {
        return new TargetSpec(spec.kind(), spec.minimumPlayers(), spec.maximumPlayers(), spec.life(), spec.allowSelf(), spec.lifeView(),
            excluded.stream().map(id -> new TargetExclusion(id, reason)).toList());
    }

    private static AbilityDefinition inert(AbilityDefinition source, String id, TargetRule rule,
            TargetSpecResolver targets, AbilityAvailabilityRule available) {
        boolean hydra = id.equals("hydra_consensus");
        return new AbilityDefinition(id, hydra ? "ability.veiled.hydra_consensus.name" : source.nameTranslationKey(),
            hydra ? "ability.veiled.hydra_consensus.description" : source.descriptionTranslationKey(),
            hydra ? AbilityTrigger.ACTIVE_NIGHT : source.trigger(), hydra ? ActionWindow.NIGHT : source.actionWindow(),
            hydra ? ResolutionTiming.NIGHT_END : source.resolutionTiming(), source.resolutionStep(), source.deliveryTiming(), source.consumptionTiming(),
            hydra ? UseResetPolicy.EACH_NIGHT : source.resetPolicy(), OwnerLifePolicy.ALIVE_ONLY, source.pendingDeathPolicy(),
            source.targetValidationPolicy(), hydra ? 1 : source.maximumUses(), hydra ? (context, target) -> true : rule,
            (context, intent, output) -> true, available, source.targetSpec(), targets, TriggerInteraction.AUTOMATIC,
            PromptVisibility.PRIVATE, ActionVisibility.PRIVATE, source.eventRule(),
            hydra ? ChoiceRequirement.REQUIRED : source.choiceRequirement(), source.promptTimeoutPolicy(), DysfunctionPolicy.UNAFFECTED)
            .withConcepts(hydra ? net.methanium.veiled.game.mechanics.action.night.CollectiveNightActionService.HYDRA_CONCEPTS
                : source.concepts());
    }
}
