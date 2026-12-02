package net.methanium.veiled.presentation.journal.analysis;

import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.history.HistoryView;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.role.RoleSnapshot;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.presentation.text.GameTerm;
import net.methanium.veiled.presentation.text.VeiledMarkup;

public final class NarrativeDossierBuilder {
    private final net.methanium.veiled.game.content.ContentCatalog content;
    private final net.methanium.veiled.game.content.role.roster.model.RosterCounts publicRoster;
    private final HistoryView ledger;
    private final JournalFormatter format;

    public NarrativeDossierBuilder(GameSession session, HistoryView ledger) {
        this(session.content(), session.historySnapshot().result(), ledger);
    }

    public NarrativeDossierBuilder(net.methanium.veiled.game.content.ContentCatalog content,
            net.methanium.veiled.game.history.output.FinalHistorySnapshot snapshot) {
        this(content, snapshot.result(), new net.methanium.veiled.game.history.output.FinalFactIndex(snapshot.facts()));
    }

    public NarrativeDossierBuilder(net.methanium.veiled.game.content.ContentCatalog content,
            net.methanium.veiled.game.history.output.FinalResultSnapshot result, HistoryView ledger) {
        this.content = content;
        this.publicRoster = result.publicRosterCounts();
        this.ledger = ledger;
        var names = new java.util.LinkedHashMap<java.util.UUID, String>();
        result.players().forEach(player -> names.put(player.id(), player.name()));
        ledger.initialPlayers().forEach(player -> names.putIfAbsent(player.player(), player.username()));
        format = new JournalFormatter(names, content);
    }

    public NarrativeDossier build() {
        var labels = new NarrativeSourceLabeler(content, ledger.initialPlayers(), format);
        var threads = new PostGameNarrativeAnalyzer(format, labels).analyze(ledger);
        var projector = new NarrativeInformationProjector(format, labels);
        var information = ledger.timeline().stream().map(projector::project).flatMap(Optional::stream)
            .sorted(Comparator.comparingLong(NarrativeInformation::factId)).toList();
        var roles = relevantRoleIds().stream().map(this::describeRole).toList();
        var terms = collectTerminology(roles, information, threads).stream().map(this::describeTerm)
            .sorted(Comparator.comparing(NarrativeTermDefinition::name)).toList();
        var facts = new NarrativeFactProjector(format, labels).project(ledger, threads);
        var players = ledger.initialPlayers().stream().map(player -> new NarrativePlayerTruth(player.player(),
            identity(player.actualRole()), identity(player.apparentRole()))).toList();
        return new NarrativeDossier(players, roles, terms, information, facts, threads,
            ledger.outcome().map(this::projectOutcome).orElse(null), publicSetup());
    }

    private NarrativeRoleDescription describeRole(String roleId) {
        var role = content.role(roleId);
        var parsed = VeiledMarkup.parse(EnglishCatalog.requireText(role.abilityTranslationKey()));
        var terms = new LinkedHashSet<>(parsed.terms());
        if (role.team() != net.methanium.veiled.game.content.role.definition.Team.NEUTRAL)
            terms.add(role.team() == net.methanium.veiled.game.content.role.definition.Team.GOOD ? GameTerm.GOOD : GameTerm.EVIL);
        terms.add(GameTerm.require(role.archetype().name().toLowerCase(java.util.Locale.ROOT)));
        String description = parsed.plainText();
        if (role.afterDeathTranslationKey() != null && !role.afterDeathTranslationKey().isBlank()) {
            var afterDeath = VeiledMarkup.parse(EnglishCatalog.requireText(role.afterDeathTranslationKey()));
            description += " " + afterDeath.plainText();
            terms.addAll(afterDeath.terms());
        }
        return new NarrativeRoleDescription(role.id(), identity(new RoleSnapshot(role.id(), role.team(), role.archetype())),
            description, terms);
    }

    private NarrativeTermDefinition describeTerm(GameTerm term) {
        return new NarrativeTermDefinition(term, EnglishCatalog.plainText(term.nameTranslationKey()),
            EnglishCatalog.plainText(term.descriptionTranslationKey()));
    }

    private Set<GameTerm> collectTerminology(List<NarrativeRoleDescription> roles,
            List<NarrativeInformation> information, List<StoryThread> threads) {
        Set<GameTerm> terms = new LinkedHashSet<>();
        roles.forEach(role -> terms.addAll(role.terminology()));
        information.forEach(value -> terms.addAll(value.terminology()));
        threads.forEach(thread -> terms.addAll(thread.terminology()));
        return terms;
    }

    private Set<String> relevantRoleIds() {
        Set<String> roles = new LinkedHashSet<>();
        ledger.initialPlayers().forEach(player -> {
            roles.add(player.actualRole().roleId());
            roles.add(player.apparentRole().roleId());
        });
        ledger.timeline().forEach(fact -> {
            if (fact.value() instanceof Observation observation) {
                collectRoles(roles, observation.deliveredValue());
                collectRoles(roles, observation.mechanicalValue());
                observation.provenance().registrations().stream()
                    .filter(net.methanium.veiled.game.knowledge.information.registration.RegistrationResolution::changed)
                    .forEach(value -> {
                        roles.add(value.actualIdentity().roleId());
                        roles.add(value.registeredIdentity().roleId());
                    });
            }
        });
        ledger.knowledgeGrants().forEach(grant -> collectRoles(roles, grant.entry().value()));
        ledger.roleChanges().forEach(change -> { roles.add(change.previousRole()); roles.add(change.newRole()); });
        ledger.outcome().ifPresent(outcome -> outcome.players().forEach(player -> roles.add(player.actualRole().roleId())));
        return roles;
    }

    private void collectRoles(Set<String> roles, InformationValue value) {
        switch (value.type()) {
            case ROLE -> roles.add(value.roleId());
            case ROLES -> roles.addAll(value.roleIds());
            case CANDIDATE_ROLE -> { if (!value.candidateRole().noMatchingRegistration()) roles.add(value.candidateRole().roleId()); }
            case PLAYER_ROLE_PAIRS -> value.playerRoles().forEach(pair -> roles.add(pair.roleId()));
            case GRIMOIRE -> value.grimoire().forEach(entry -> roles.add(entry.roleId()));
            default -> { }
        }
    }

    private NarrativeOutcome projectOutcome(MatchOutcomeRecord record) {
        String reason = record.outcome().reasonTranslationKey() == null ? null
            : EnglishCatalog.plainText(record.outcome().reasonTranslationKey());
        return new NarrativeOutcome(team(record.outcome().winningTeam()), reason,
            record.players().stream().map(player -> new NarrativeFinalPlayer(player.player(), player.alive(),
                identity(player.actualRole()))).toList());
    }

    private String identity(RoleSnapshot role) {
        return format.role(role.roleId()) + " [" + team(role.team()) + ", " + format.archetype(role.archetype()) + "]";
    }

    private String team(net.methanium.veiled.game.content.role.definition.Team team) {
        return team == net.methanium.veiled.game.content.role.definition.Team.BAD ? "Evil" : format.team(team);
    }

    private String publicSetup() {
        var counts = publicRoster;
        return "Base roster: " + counts.villagers() + " Villager, " + counts.burdeners() + " Burdener, "
            + counts.accomplices() + " Accomplice, " + counts.instigators() + " Instigator, " + counts.neutrals() + " Neutral slots. "
            + "Players knew roles in the possible-role pool could appear, but not the selected roles.";
    }
}
