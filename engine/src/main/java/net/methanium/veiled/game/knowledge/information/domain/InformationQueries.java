package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.knowledge.information.grimoire.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationQueryScope;

public final class InformationQueries {
    private InformationQueries() {}

    public static InformationValue registeredRole(GameSession session, UUID observer, UUID target) {
        return InformationValue.role(session.registration().resolve(observer, target).roleId());
    }

    public static InformationValue registeredRole(RegistrationQueryScope scope, UUID target) {
        return InformationValue.role(scope.resolve(target).roleId());
    }

    public static InformationValue registeredTeam(GameSession session, UUID observer, UUID target) {
        return InformationValue.team(session.registration().resolve(observer, target).team().name());
    }

    public static InformationValue registeredArchetype(GameSession session, UUID observer, UUID target) {
        return InformationValue.archetype(session.registration().resolve(observer, target).archetype().name());
    }

    public static InformationValue candidateRole(List<UUID> players, String roleId) {
        return InformationValue.candidateRole(players, roleId);
    }

    public static InformationValue booleanValue(boolean value) { return InformationValue.yesNo(value); }
    public static InformationValue integerValue(int value) { return InformationValue.integer(value); }
    public static InformationValue rolePair(List<String> roles) { return InformationValue.roles(roles); }
    public static InformationValue playerPair(List<UUID> players) { return InformationValue.players(players); }
    public static InformationValue grimoire(List<GrimoireEntry> entries) { return InformationValue.grimoire(entries); }
}
