package net.methanium.veiled.game.content.core.abilities.information;

import net.methanium.veiled.game.content.core.abilities.policy.*;

import net.methanium.veiled.game.mechanics.death.life.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.domain.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;

import java.util.List;
import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailability;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.policy.ActionVisibility;
import net.methanium.veiled.game.mechanics.ability.policy.DysfunctionPolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffectPolicy;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryRemoveEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemorySetEffect;
import net.methanium.veiled.game.knowledge.information.delivery.InformationRecipientPolicy;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;

public final class JugglerInformation {
    public record Submission(List<net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess> guesses,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary ownerLife, boolean unreliable) {
        public Submission { guesses = List.copyOf(guesses); java.util.Objects.requireNonNull(ownerLife); }
    }

    private JugglerInformation() {}

    public static void registerGuesses() {
        AbilityBuilders.dayAction("juggler_guesses", TargetRules.guessList(1, 5),
            new TargetSpec(net.methanium.veiled.game.mechanics.ability.target.TargetInputKind.GUESS_LIST, 1, 5, false, false),
            AbilityAvailability.FIRST_DAY_ONLY, 1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC,
            DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                var guesses = ((AbilityTarget.GuessListTarget) intent.target()).guesses();
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.JUGGLER_SUBMISSION,
                    new Submission(guesses, net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(
                        context.player(intent.actorId())), context.unreliableInformation())));
                return true;
            });
    }

    public static void registerResult() {
        AbilityBuilders.nightlyInfo("juggler_result", context -> context.actor().role().memory()
                .get(CoreMemoryKeys.JUGGLER_SUBMISSION)
                .filter(submission -> submission.ownerLife().sameLivingLife(context.actor())).isPresent()
                && !context.actor().role().memory().getOrDefault(CoreMemoryKeys.JUGGLER_RESULT_RESOLVED, false), DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
            var owner = context.player(intent.actorId());
            var submission = owner.role().memory().get(CoreMemoryKeys.JUGGLER_SUBMISSION).orElse(null);
            if (submission == null || !submission.ownerLife().sameLivingLife(owner)) return false;
            var guesses = submission.guesses();
            int correct = 0;
            for (var guess : guesses) {
                if (context.registration().resolve(guess.player()).roleId().equals(guess.roleId())) correct++;
            }
            ObservationRequest request = ObservationRequest.modifiable(intent.actorId(), new InformationSubject.None(),
                ObservationType.COUNT_RESULT, InformationValue.integer(correct), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.knowledge.information.domain.PublicInformationDomains.jugglerCounts(intent.actorId(), guesses))
                .withValidity(new net.methanium.veiled.game.knowledge.information.delivery.InformationValidity.SameLivingLife(submission.ownerLife()));
            if (submission.unreliable()) {
                request = request.forcedUnreliable();
            }
            effects.observe(request);
            effects.setRoleMemory(new RoleMemorySetEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_RESULT_RESOLVED,
                true, RoleMemoryEffectPolicy.ALWAYS));
            effects.removeRoleMemory(new RoleMemoryRemoveEffect(intent.actorId(), CoreMemoryKeys.JUGGLER_SUBMISSION,
                RoleMemoryEffectPolicy.ALWAYS));
            return true;
        });
    }
}
