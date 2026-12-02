package net.methanium.veiled.game.content.core.abilities.information;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.game.content.core.abilities.policy.AbilityBuilders;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.transition.AbsentGoodRoleReservations;
import net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.KnowledgeGrant;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class SnitchInformation {
    private SnitchInformation() {}

    public static void registerSnitch() {
        AbilityBuilders.startInfo("snitch_safe_claims", (context, intent, out) -> {
            grants(context.session(), intent.actorId(), recipient -> context.session().absentGoodRoles()
                .requireBundle(AbsentGoodRoleReservations.startingSnitch(recipient)).roleIds(), 0, MatchPhase.STARTING)
                .forEach(out::knowledge);
            return true;
        });
    }

    public static List<KnowledgeGrant> grants(GameSession session, UUID snitch, Function<UUID, List<String>> claims,
            int round, MatchPhase phase) {
        var grants = new ArrayList<KnowledgeGrant>();
        for (var recipient : session.playersBySeat()) {
            var archetype = recipient.role().startingDefinition().archetype();
            if (archetype == RoleArchetype.INSTIGATOR) {
                grants.add(new KnowledgeGrant(recipient.id(), new KnowledgeEntry(ObservationType.CUSTOM,
                    InformationSubject.none(), InformationValue.player(snitch), "snitch_identity", round, phase)));
            }
            if (archetype == RoleArchetype.ACCOMPLICE) {
                grants.add(new KnowledgeGrant(recipient.id(), new KnowledgeEntry(ObservationType.ROLE_ABSENT,
                    InformationSubject.player(snitch), InformationValue.roles(claims.apply(recipient.id())), "snitch_safe_claims",
                    round, phase)));
            }
        }
        return List.copyOf(grants);
    }
}
