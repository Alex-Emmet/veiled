package net.methanium.veiled.game.core;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.TargetLifeRequirement;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.action.KnowledgeGrant;
import net.methanium.veiled.game.action.ObservationRequest;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.history.AbilityDecisionRecord;
import net.methanium.veiled.game.information.InformationDomain;
import net.methanium.veiled.game.information.InformationDomains;
import net.methanium.veiled.game.information.InformationRecipientPolicy;
import net.methanium.veiled.game.information.InformationSubject;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.KnowledgeEntry;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.Team;

final class CoreExpandedInformationAbilities {
    private CoreExpandedInformationAbilities() {}

    static void initialize() {
        AbilityBuilders.startInfo("steward_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            var good = context.session().playersBySeat().stream().filter(player -> !player.id().equals(intent.actorId()))
                .filter(player -> context.registration().resolve(player.id()).team() == Team.GOOD).toList();
            if (good.isEmpty()) throw new IllegalStateException("Steward has no valid Good registration");
            observe(out, intent.actorId(), InformationSubject.none(), InformationValue.player(context.session().random().choose(good).id()),
                InformationRecipientPolicy.ALIVE_ONLY, net.methanium.veiled.game.information.PublicInformationDomains.steward(intent.actorId()));
            return true;
        });
        AbilityBuilders.startInfo("knight_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            var candidates = context.session().playersBySeat().stream().map(GamePlayer::id)
                .filter(id -> !id.equals(intent.actorId()))
                .filter(id -> context.registration().resolve(id).archetype() != RoleArchetype.INSTIGATOR).toList();
            if (candidates.size() < 2) throw new IllegalStateException("Knight has fewer than two valid players");
            observe(out, intent.actorId(), InformationSubject.none(),
                InformationValue.players(context.session().random().shuffled(candidates).subList(0, 2)),
                InformationRecipientPolicy.ALIVE_ONLY, net.methanium.veiled.game.information.PublicInformationDomains.knight(intent.actorId()));
            return true;
        });
        AbilityBuilders.startInfo("noble_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            List<UUID> good = new ArrayList<>();
            List<UUID> evil = new ArrayList<>();
            for (var player : context.session().playersBySeat()) {
                if (player.id().equals(intent.actorId())) continue;
                switch (context.registration().resolve(player.id()).team()) {
                    case GOOD -> good.add(player.id());
                    case BAD -> evil.add(player.id());
                }
            }
            if (evil.isEmpty() || good.size() < 2) throw new IllegalStateException("Noble has no valid three-player reading");
            List<UUID> result = new ArrayList<>(context.session().random().shuffled(good).subList(0, 2));
            result.add(context.session().random().choose(evil));
            observe(out, intent.actorId(), InformationSubject.none(), InformationValue.players(context.session().random().shuffled(result)),
                InformationRecipientPolicy.ALIVE_ONLY, net.methanium.veiled.game.information.PublicInformationDomains.noble(intent.actorId()));
            return true;
        });
        AbilityBuilders.startInfo("shugenja_info", DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
            int seats = context.session().seats().clockwise().size();
            int clockwise = Integer.MAX_VALUE;
            int anticlockwise = Integer.MAX_VALUE;
            for (var player : context.session().playersBySeat()) {
                if (player.id().equals(intent.actorId()) || context.registration().resolve(player.id()).team() != Team.BAD) continue;
                int distance = context.session().seats().clockwiseDistance(intent.actorId(), player.id());
                clockwise = Math.min(clockwise, distance);
                anticlockwise = Math.min(anticlockwise, seats - distance);
            }
            if (clockwise == Integer.MAX_VALUE) throw new IllegalStateException("Shugenja has no Evil registration");
            boolean result = clockwise == anticlockwise ? context.session().random().chance(0.5) : clockwise < anticlockwise;
            var request = net.methanium.veiled.game.action.ObservationRequest.modifiable(intent.actorId(), InformationSubject.none(),
                ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(result), InformationRecipientPolicy.ALIVE_ONLY,
                net.methanium.veiled.game.information.PublicBooleanDomains.nearestEvilDirection(intent.actorId()));
            out.observe(request);
            return true;
        });
        AbilityBuilders.nightAction("seamstress_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, TargetLifeRequirement.LIVING, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.NEVER, CoreActionPolicies.LOCKED_INFORMATION, DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                var players = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                boolean same = context.registration().resolve(players.get(0)).team() == context.registration().resolve(players.get(1)).team();
                var request = net.methanium.veiled.game.action.ObservationRequest.modifiable(intent.actorId(), InformationSubject.players(players),
                    ObservationType.BOOLEAN_RESULT, InformationValue.yesNo(same), InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.information.PublicBooleanDomains.sameTeam(intent.actorId(), players.get(0), players.get(1)));
                out.observe(request);
                return true;
            });
        AbilityBuilders.requiredNightAction("chambermaid_info", TargetRules.exactlyLivingPlayers(2, false),
            TargetSpec.exactlyPlayers(2, TargetLifeRequirement.LIVING, false), AbilityAvailability.ALWAYS, 1,
            UseResetPolicy.EACH_NIGHT, CoreActionPolicies.LOCKED_INFORMATION, DysfunctionPolicy.UNRELIABLE_INFORMATION,
            (context, intent, out) -> {
                var players = ((AbilityTarget.PlayerListTarget) intent.target()).players();
                int count = (int) players.stream().filter(player -> selectedActiveNightAbility(context.session(), player, context.selectedRound())).count();
                observe(out, intent.actorId(), InformationSubject.players(players), InformationValue.integer(count),
                    InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.information.PublicNightActionDomains.chambermaid(intent.actorId(), players, context.selectedRound()));
                return true;
            });
        AbilityBuilders.nightAction("nightwatchman_info", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.player(TargetLifeRequirement.LIVING, false), AbilityAvailability.ALWAYS, 1, UseResetPolicy.NEVER,
            CoreActionPolicies.LOCKED_INFORMATION, DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, out) -> {
                UUID recipient = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                observe(out, recipient, InformationSubject.none(), InformationValue.player(intent.actorId()),
                    InformationRecipientPolicy.ALIVE_OR_DEAD,
                    net.methanium.veiled.game.information.PublicInformationDomains.possibleRoleHolder(
                        recipient, "nightwatchman", player -> !player.id().equals(recipient)));
                return true;
            });
        AbilityBuilders.startInfo("snitch_safe_claims", (context, intent, out) -> {
            for (var recipient : context.session().playersBySeat()) {
                var archetype = recipient.role().startingDefinition().archetype();
                if (archetype == RoleArchetype.INSTIGATOR) {
                    out.knowledge(new KnowledgeGrant(recipient.id(), new KnowledgeEntry(ObservationType.CUSTOM,
                        InformationSubject.none(), InformationValue.player(intent.actorId()), "snitch_identity",
                        0, net.methanium.veiled.game.MatchPhase.STARTING)));
                }
                if (archetype != RoleArchetype.ACCOMPLICE) continue;
                var claims = context.session().roleKnowledge().randomAbsentRoles(CoreRoleParameters.SNITCH_SAFE_CLAIM_COUNT,
                    role -> role.team() == Team.GOOD, context.session().random());
                out.knowledge(new KnowledgeGrant(recipient.id(), new KnowledgeEntry(ObservationType.ROLE_ABSENT,
                    InformationSubject.player(intent.actorId()), InformationValue.roles(claims.stream().map(RoleDefinition::id).toList()), "snitch_safe_claims",
                    0, net.methanium.veiled.game.MatchPhase.STARTING)));
            }
            return true;
        });
    }

    private static boolean selectedActiveNightAbility(GameSession session, UUID player, int selectedRound) {
        return session.ledger().abilityDecisionsInRound(selectedRound).stream()
            .filter(record -> record.actor().equals(player) && record.kind() == AbilityDecisionRecord.DecisionKind.SELECTED)
            .anyMatch(record -> record.abilityId().equals("hydra_consensus")
                || session.content().ability(record.abilityId()).trigger() == AbilityTrigger.ACTIVE_NIGHT);
    }

    private static void observe(ResolutionAccumulator out, UUID observer, InformationSubject subject,
            InformationValue value, InformationRecipientPolicy recipient, InformationDomain domain) {
        ObservationType type = switch (value.type()) {
            case BOOLEAN -> ObservationType.BOOLEAN_RESULT;
            case INTEGER -> ObservationType.COUNT_RESULT;
            default -> ObservationType.CUSTOM;
        };
        out.observe(ObservationRequest.modifiable(observer, subject, type, value, recipient, domain));
    }
}
