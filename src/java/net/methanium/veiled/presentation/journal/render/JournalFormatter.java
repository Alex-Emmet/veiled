package net.methanium.veiled.presentation.journal.render;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.content.ContentCatalog;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.Team;

public final class JournalFormatter {
    private final Map<UUID, String> names;
    private final ContentCatalog content;

    public JournalFormatter(Map<UUID, String> names) {
        this(names, null);
    }

    public JournalFormatter(Map<UUID, String> names, ContentCatalog content) {
        this.names = Map.copyOf(names);
        this.content = content;
    }

    public String player(UUID id) {
        return names.getOrDefault(id, id.toString());
    }

    public String players(List<UUID> ids) {
        return join(ids.stream().map(this::player).toList());
    }

    public String role(String id) {
        return content == null ? EnglishCatalog.roleName(id)
            : EnglishCatalog.requireText(content.role(id).nameTranslationKey());
    }

    public String team(Team team) {
        return switch (team) {
            case GOOD -> "Good";
            case BAD -> "Bad";
            case NEUTRAL -> "Neutral";
        };
    }

    public String archetype(RoleArchetype archetype) {
        return switch (archetype) {
            case VILLAGER -> "Villager";
            case BURDENER -> "Burdener";
            case ACCOMPLICE -> "Accomplice";
            case INSTIGATOR -> "Instigator";
            case NEUTRAL -> "Neutral";
        };
    }

    public String roleIdentity(RoleDefinition role) {
        return roleIdentity(role.nameTranslationKey(), role.team(), role.archetype());
    }

    public String roleIdentity(String nameKey, Team team, RoleArchetype archetype) {
        return EnglishCatalog.requireText(nameKey) + " [" + team(team) + ", " + archetype(archetype) + "]";
    }

    public String target(AbilityTarget target) {
        return switch (target) {
            case AbilityTarget.NoTarget ignored -> "no target";
            case AbilityTarget.PlayerTarget value -> player(value.playerId());
            case AbilityTarget.PlayerListTarget value -> players(value.players());
            case AbilityTarget.PlayerRoleGuessTarget value -> player(value.player()) + " as " + role(value.roleId());
            case AbilityTarget.GuessListTarget value -> join(value.guesses().stream()
                .map(guess -> player(guess.player()) + " as " + role(guess.roleId())).toList());
            case AbilityTarget.TextTarget value -> "\"" + value.text() + "\"";
            case AbilityTarget.RoleTarget value -> role(value.roleId());
            case AbilityTarget.PlayerDirectionTarget value -> player(value.playerId()) + " (" + value.direction() + ")";
        };
    }

    public String informationValue(InformationValue value) {
        return switch (value.type()) {
            case BOOLEAN -> Boolean.TRUE.equals(value.booleanValue()) ? "YES" : "NO";
            case INTEGER -> Integer.toString(value.integerValue());
            case TEXT -> value.textValue();
            case ROLE -> role(value.roleId());
            case TEAM, ARCHETYPE -> value.roleId();
            case PLAYER -> player(value.player());
            case PLAYERS -> players(value.players());
            case ROLES -> join(value.roleIds().stream().map(this::role).toList());
            case PLAYER_ROLE_PAIRS -> join(value.playerRoles().stream()
                .map(pair -> player(pair.player()) + " is the " + role(pair.roleId())).toList());
            case CANDIDATE_ROLE -> value.candidateRole().noMatchingRegistration()
                ? "no matching role is in play"
                : players(value.candidateRole().players()) + " contains the " + role(value.candidateRole().roleId());
            case GRIMOIRE -> join(value.grimoire().stream()
                .map(entry -> player(entry.player()) + ": " + role(entry.roleId())).toList());
            case RECEIVED_INFORMATION -> value.receivedInformation().toString();
        };
    }

    public static String join(List<String> values) {
        if (values.isEmpty()) return "nobody";
        if (values.size() == 1) return values.getFirst();
        if (values.size() == 2) return values.get(0) + " and " + values.get(1);
        return String.join(", ", values.subList(0, values.size() - 1)) + " and " + values.getLast();
    }
}
