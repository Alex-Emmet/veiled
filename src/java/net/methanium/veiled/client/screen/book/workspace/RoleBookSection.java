package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.presentation.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.reference.RoleBookTermStyle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.methanium.veiled.presentation.text.GameTerm;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

enum RoleBookSection {
    TERMINOLOGY, VILLAGER, BURDENER, NEUTRAL, ACCOMPLICE, INSTIGATOR;

    record Entry(String id, Component title, String description, RolePublicView role, boolean sectionHeader) {
        Entry(String id, Component title, String description, RolePublicView role) {
            this(id, title, description, role, false);
        }
    }

    private enum TermGroup {
        TEAMS_AND_ROLES("teams_and_roles", GameTerm.GOOD, GameTerm.EVIL, GameTerm.NEUTRAL,
            GameTerm.VILLAGER, GameTerm.BURDENER, GameTerm.ACCOMPLICE, GameTerm.INSTIGATOR),
        MATCH_STATE_AND_IDENTITY("match_state_and_identity", GameTerm.COUNTS, GameTerm.MAY, GameTerm.REGISTRATION,
            GameTerm.TRUE_IDENTITY, GameTerm.GOOD_VICTORY, GameTerm.EVIL_VICTORY, GameTerm.IN_PLAY, GameTerm.NEIGHBOUR,
            GameTerm.ALIVE_NEIGHBOUR, GameTerm.LIVING, GameTerm.DEAD, GameTerm.SUCCESSION, GameTerm.RETURN_TO_LIFE,
            GameTerm.APPARENT_ROLE, GameTerm.POSSIBLE_ROLE, GameTerm.ROLE_STATE, GameTerm.SAFE_CLAIM,
            GameTerm.UNINTERRUPTED_LIFE, GameTerm.PUBLICLY_ALIVE),
        VOTING_AND_NOMINATIONS("voting_and_nominations", GameTerm.BASE_VOTE, GameTerm.VALID_YES_VOTE,
            GameTerm.PASSING_THRESHOLD, GameTerm.EFFECTIVE_VOTE, GameTerm.NOMINATION, GameTerm.NOMINATOR,
            GameTerm.NOMINEE, GameTerm.PASS),
        EXECUTION("execution", GameTerm.PLACEMENT_SCORE, GameTerm.QUALIFY_FOR_EXECUTION_BOARD,
            GameTerm.EXECUTION_BOARD, GameTerm.EXECUTION),
        ABILITIES_AND_INFORMATION("abilities_and_information", GameTerm.UNRELIABLE_INFORMATION, GameTerm.GRIMOIRE,
            GameTerm.DUD_ABILITY, GameTerm.ACTIVE_NIGHT_ABILITY, GameTerm.LINEAGE, GameTerm.TINKERER_CHANCE,
            GameTerm.TINKERER_ANY_TIME, GameTerm.ABILITY_MUTATION),
        NIGHT_ACTIONS_AND_EFFECTS("night_actions_and_effects", GameTerm.UNSTOPPABLE, GameTerm.SAFE,
            GameTerm.POISONED, GameTerm.PROTECTION, GameTerm.NIGHT_KILL, GameTerm.EVIL_NIGHT_KILL,
            GameTerm.INSTIGATOR_NIGHT_KILL, GameTerm.REDIRECTION, GameTerm.LOCKED_ACTION, GameTerm.LIVING_AT_RESOLUTION,
            GameTerm.ATTACK_RECEPTION, GameTerm.TARGET_CHANGE, GameTerm.DEVOURED);

        private final String key;
        private final List<GameTerm> terms;

        TermGroup(String key, GameTerm... terms) {
            this.key = key;
            this.terms = List.of(terms);
        }
    }

    String key() { return name().toLowerCase(Locale.ROOT); }

    Component title() {
        return Component.translatable(this == TERMINOLOGY ? "role_book.veiled.terminology" : "archetype.veiled." + key());
    }

    List<Entry> entries(BookReferenceView view) {
        var entries = new ArrayList<Entry>();
        entries.add(new Entry("section:" + key(), Component.translatable(this == TERMINOLOGY
            ? "role_book.veiled.about" : "role_book.veiled.archetype").withStyle(this == TERMINOLOGY
                ? ChatFormatting.DARK_PURPLE : this == NEUTRAL ? ChatFormatting.DARK_GRAY : VeiledRoleText.archetypeColor(name())),
            "role_book.veiled.section." + key(), null));
        if (this == TERMINOLOGY) {
            var termComparator = Comparator.comparing(
                (GameTerm term) -> Component.translatable(term.nameTranslationKey()).getString(), String.CASE_INSENSITIVE_ORDER);
            for (var group : TermGroup.values()) {
                entries.add(new Entry("header:" + group.key, Component.translatable("role_book.veiled.terms." + group.key),
                    null, null, true));
                group.terms.stream().sorted(termComparator).forEach(term -> entries.add(new Entry("term:" + term.id(),
                    RoleBookTermStyle.style(term, Component.translatable(term.nameTranslationKey())),
                    term.descriptionTranslationKey(), null)));
            }
        } else {
            view.roles().stream().filter(role -> VeiledRoleText.displayArchetype(role).equals(name()))
                .sorted(Comparator.comparing(role -> Component.translatable(role.name()).getString(), String.CASE_INSENSITIVE_ORDER))
                .forEach(role -> entries.add(new Entry(role.id(), VeiledRoleText.roleName(role), null, role)));
        }
        return List.copyOf(entries);
    }
}
