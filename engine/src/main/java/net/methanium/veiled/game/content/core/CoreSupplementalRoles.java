package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import java.util.List;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.event.EventRules;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.knowledge.memory.MemoryKey;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleEffectDudPolicy;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.definition.RoleTextKeys;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.rules.RoleWinRule;
import net.methanium.veiled.game.mechanics.win.model.WinPriority;
import net.methanium.veiled.game.mechanics.win.model.WinRecipient;

final class CoreSupplementalRoles {
    private static final MemoryKey<Boolean> TRAP_TRIGGERED = new MemoryKey<>("trap_maker_triggered", Boolean.class);

    private CoreSupplementalRoles() {}

    static void abilities() {
        AbilityBuilders.requiredNightAction("healer_protect", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.INFORMATION_MODIFIERS, (context, intent, out) -> {
                out.status(new StatusApplication(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    CoreStatuses.POISON_PROTECTION, 1));
                return true;
            });
        AbilityBuilders.dayAction("suicide_bomber_detonate", ActionWindow.OPEN_DAY, TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.livingAtLeast(6), 1, UseResetPolicy.NEVER,
            ActionVisibility.PUBLIC, (context, intent, out) -> {
                out.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "suicide_bomber_detonate",
                    AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                out.lethal(new LethalAttempt(intent.actorId(), ((AbilityTarget.PlayerTarget) intent.target()).playerId(),
                    "suicide_bomber_detonate", AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.nightlyEvent("trap_maker_check", EventRules.ANY, ResolutionStep.POST_LETHAL,
            OwnerLifePolicy.ALIVE_OR_DEAD, (context, intent, out) -> {
                boolean attacked = context.session().selectedRoles().facts(net.methanium.veiled.game.history.life.AttackReception.class).stream()
                    .anyMatch(attempt -> attempt.round() == context.session().round() && attempt.recipient().equals(intent.actorId())
                        && attempt.kind() == AttackKind.DEMON_NIGHT_KILL);
                if (attacked) out.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), TRAP_TRIGGERED, true));
                return true;
            });
        AbilityBuilders.nightlyEvent("floh_check", EventRules.ANY, ResolutionStep.PROTECTION_AND_LETHAL,
            OwnerLifePolicy.ALIVE_ONLY, AbilityAvailability.NOT_FIRST_NIGHT, (context, intent, out) -> {
                var ledger = context.session().ledger();
                int round = context.selectedRound();
                boolean nominated = ledger.nominationsInRound(round).stream()
                    .anyMatch(nomination -> nomination.nominator().equals(intent.actorId()));
                boolean votedYes = ledger.votesInRound(round).stream()
                    .anyMatch(vote -> vote.voter().equals(intent.actorId()) && vote.baseYes());
                if (!nominated || !votedYes || !ledger.hadSuccessfulExecution(round)) {
                    out.lethal(new LethalAttempt(intent.actorId(), intent.actorId(), "floh_check",
                        AttackKind.ABILITY_KILL, LethalPolicy.NORMAL));
                }
                return true;
            });
    }

    static void roles() {
        register("healer", Team.GOOD, RoleArchetype.VILLAGER, List.of("healer_protect"), List.of());
        register("suicide_bomber", Team.BAD, RoleArchetype.ACCOMPLICE, List.of("suicide_bomber_detonate"), List.of());
        register("trap_maker", Team.GOOD, RoleArchetype.VILLAGER, List.of("trap_maker_check"), List.of(
            new RoleWinRule("trap_maker_attacked", "win.veiled.trap_maker.attacked", WinPriority.ROLE_OVERRIDE,
                WinRecipient.GOOD, context -> context.owner().role().memory().getOrDefault(TRAP_TRIGGERED, false),
                RoleEffectDudPolicy.UNAFFECTED)));
        register("floh", Team.GOOD, RoleArchetype.BURDENER, List.of("floh_check"), List.of());
    }

    private static void register(String id, Team team, RoleArchetype archetype, List<String> abilities,
            List<RoleWinRule> wins) {
        RoleRegistry.register(new RoleDefinition(id, RoleTextKeys.veiled(id, "role.veiled." + id + ".timing"),
            team, archetype, abilities, RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleSetupHooks.NONE, wins, List.of()));
    }
}
