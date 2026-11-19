package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.role.PlayerInitialState;
import net.methanium.veiled.game.history.role.RoleSnapshot;

import net.methanium.veiled.game.knowledge.information.delivery.Observation;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.knowledge.information.registration.*;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import org.junit.jupiter.api.Test;

class NarrativeInformationTest {
    private final JournalInformationRenderer renderer = new JournalInformationRenderer(new JournalFormatter(Map.of()));

    @Test
    void chefInformationUsesPairLanguage() {
        assertEquals("2 neighboring pairs in which both players count as Evil",
            renderer.render("chef_info", InformationValue.integer(2)));
        assertEquals("1 neighboring pair in which both players count as Evil",
            renderer.render("chef_info", InformationValue.integer(1)));
        assertEquals("2 living neighbors count as Evil", renderer.render("empath_info", InformationValue.integer(2)));
        assertEquals("1 dead player counts as Evil", renderer.render("oracle_info", InformationValue.integer(1)));
    }

    @Test
    void candidateInformationDoesNotIdentifyTheMatchingPlayer() {
        RoleRegistry.initialize();
        String value = renderer.render("washerwoman_info",
            InformationValue.candidateRole(List.of(UUID.randomUUID(), UUID.randomUUID()), "undertaker"));
        assertTrue(value.contains("either"));
        assertTrue(value.contains(" or "));
        assertTrue(value.contains("counts as"));
        assertFalse(value.contains(" contains "));
        assertFalse(value.contains(" is the "));
        assertEquals("no player counts as a matching role for this reading",
            renderer.render("librarian_info", InformationValue.candidateNoMatch()));
    }

    @Test
    void unchangedRegistrationsAreNotNarratorEvidence() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        UUID observer = UUID.randomUUID();
        var actual = new RegistrationIdentity("recluse", Team.GOOD, RoleArchetype.BURDENER);
        var registered = new RegistrationIdentity("scarlet_woman", Team.BAD, RoleArchetype.ACCOMPLICE);
        var observation = new Observation(ObservationType.CUSTOM, observer, new InformationSubject.None(),
            InformationValue.candidateRole(List.of(observer, UUID.randomUUID()), "scarlet_woman"),
            InformationValue.candidateRole(List.of(observer, UUID.randomUUID()), "scarlet_woman"),
            InformationRecipientPolicy.ALIVE_ONLY, 1, MatchPhase.NIGHT_RESOLUTION, "investigator_info", false,
            new InformationProvenance(List.of(new RegistrationResolution(observer, actual, actual, null),
                new RegistrationResolution(UUID.randomUUID(), actual, registered, "recluse")), Set.of()));
        var content = ContentCatalog.fromRegistries();
        var format = new JournalFormatter(Map.of(), content);
        var projector = new NarrativeInformationProjector(format, new NarrativeSourceLabeler(content, List.of(), format));
        var projected = projector.observation(new RecordedFact<>(1, new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 1), observation), observation);
        assertEquals(1, projected.changedRegistrations().size());
        assertTrue(projected.changedRegistrations().getFirst().registeredIdentity().contains("Scarlet Woman"));
        assertEquals("Investigator starting information", projected.source());
    }

    @Test
    void everyCurrentInformationAbilityHasASpecificSourceLabel() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        var format = new JournalFormatter(Map.of(), content);
        var labels = new NarrativeSourceLabeler(content, List.of(), format);
        for (var ability : content.abilities().values()) {
            // InformationPresentations covers both observations and direct knowledge grants.
            try { InformationPresentations.require(ability.id()); }
            catch (IllegalArgumentException ignored) { continue; }
            assertNotEquals("recorded role information", labels.information(UUID.randomUUID(), ability.id()), ability.id());
        }
        assertEquals("recorded role information", labels.information(UUID.randomUUID(), "future_unknown_ability"));
    }

    @Test
    void apparentRoleInformationIsLabeledAsApparent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
        var content = ContentCatalog.fromRegistries();
        UUID player = UUID.randomUUID();
        var initial = new PlayerInitialState(player, "Alice", 0,
            new RoleSnapshot("drunk", Team.GOOD, RoleArchetype.BURDENER),
            new RoleSnapshot("chef", Team.GOOD, RoleArchetype.VILLAGER));
        var labels = new NarrativeSourceLabeler(content, List.of(initial), new JournalFormatter(Map.of(), content));
        assertEquals("apparent Chef starting information", labels.information(player, "chef_info"));
    }
}
