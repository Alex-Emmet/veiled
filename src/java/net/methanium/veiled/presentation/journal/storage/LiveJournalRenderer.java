package net.methanium.veiled.presentation.journal.storage;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticPresentedIdentity;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;
import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.game.session.state.GameOutcome;
import net.methanium.veiled.presentation.journal.render.EnglishCatalog;
import net.methanium.veiled.presentation.journal.render.JournalFormatter;
import net.methanium.veiled.presentation.journal.render.JournalInformationRenderer;
import net.methanium.veiled.presentation.journal.render.QualificationNarrativeFormatter;

final class LiveJournalRenderer {
    private final Set<UUID> deliveredObservationIds = new HashSet<>();
    private final Set<Integer> morningDeathRounds = new HashSet<>();
    private Consumer<String> output;
    private JournalFormatter format;
    private JournalInformationRenderer information;
    private int nightNumber;
    private int dayNumber;

    void render(JournalWork work, Consumer<String> output) {
        this.output = output;
        try {
            switch (work) {
                case JournalIntroduction introduction -> writeIntroduction(introduction);
                case JournalWork.Events events -> committed(events.batch());
            }
        } finally {
            this.output = null;
        }
    }

    private void committed(CommittedHistoryBatch committed) {
        for (var entry : committed.entries()) {
            switch (entry) {
                case CommittedHistoryBatch.PhaseStarted phase -> {
                    switch (phase.phase()) {
                        case INITIAL_INFORMATION -> beginInitialInformation();
                        case NIGHT -> beginNight();
                        case MORNING -> beginMorning();
                        case DAY -> beginDay();
                        case MEETING -> beginMeeting();
                    }
                }
                case CommittedHistoryBatch.AbilityChoice value -> abilityChoice(value.actor(), value.abilityId(), value.target());
                case CommittedHistoryBatch.AbilityResolved value -> abilityResolved(value.actor(), value.abilityId(), value.target(), value.successful());
                case CommittedHistoryBatch.InputWindowTransition value -> {
                    var window = value.fact().value();
                    line("Private choice window " + window.window().value() + " for " + format.player(window.owner())
                        + ": " + window.transition() + " at tick " + value.fact().context().tick()
                        + ", deadline " + window.deadlineTick() + ", remaining " + window.remainingTicks() + ".");
                }
                case CommittedHistoryBatch.InformationDelivered value -> {
                    if (value.deliveryId() == null || deliveredObservationIds.add(value.deliveryId())) {
                        informationDelivered(value);
                    }
                }
                case CommittedHistoryBatch.Nomination value -> nomination(value.nominator(), value.nominee());
                case CommittedHistoryBatch.VoteResolved value -> voteResolved(value.vote(), value.update());
                case CommittedHistoryBatch.PlacementActivated value -> nominationPlacementEffectActivated(value.nominee(), value.effect());
                case CommittedHistoryBatch.ExecutionOrder value -> executionOrder(value.entries());
                case CommittedHistoryBatch.MorningDeaths value -> morningDeaths(value.round(), value.deaths());
                case CommittedHistoryBatch.NightFacts value -> nightResolutionFacts(value.statuses(), value.protections(), value.lethals());
                case CommittedHistoryBatch.Death value -> death(value.death());
                case CommittedHistoryBatch.LethalDeathLink value -> {
                    var link = value.link();
                    line("Lethal attempt fact " + link.attemptFactId() + " contributed to death fact " + link.deathFactId()
                        + (link.executionId() == null ? "." : " in execution " + link.executionId().value() + "."));
                }
                case CommittedHistoryBatch.LunaticPresentationAssigned value -> writeLunaticPresentation(value.fact());
                case CommittedHistoryBatch.GameEnded value -> gameEnded(value.outcome());
                case CommittedHistoryBatch.UnresolvedEnd ignored -> unresolvedEnd();
            }
        }
    }

    private void writeIntroduction(JournalIntroduction introduction) {
        format = new JournalFormatter(introduction.players().stream()
            .collect(Collectors.toUnmodifiableMap(JournalIntroduction.Player::id, JournalIntroduction.Player::name)));
        information = new JournalInformationRenderer(format);

        line("# Veiled Match Journal");
        blank();
        line("Veiled is: A werewolf like social-deduction game with hidden roles, unreliable information, nominations, voting, executions, night actions, and team-based victory conditions.");
        blank();
        writeTeamReference();
        writePublicKnowledge(introduction);
        writeMatchRules(introduction);
        section("Possible Roles");
        introduction.possibleRoles().stream()
            .sorted(Comparator.comparing(role -> EnglishCatalog.text(role.nameKey())))
            .forEach(role -> line(roleIdentity(role) + " - " + EnglishCatalog.text(role.abilityKey())));
        section("Players");
        for (var player : introduction.players()) {
            String name = format.player(player.id());
            line(name + " is the " + roleIdentity(player.actual()) + ".");
            if (!player.actual().id().equals(player.apparent().id())) {
                line(name + " is shown " + roleIdentity(player.apparent()) + " as their role.");
            }
        }
        introduction.presentations().forEach(this::writeLunaticPresentation);
        section("Seating");
        line("Clockwise seating order: " + format.players(introduction.players().stream()
            .map(JournalIntroduction.Player::id).toList()) + ".");
    }

    private String roleIdentity(JournalIntroduction.Role role) {
        return format.roleIdentity(role.nameKey(), role.team(), role.archetype());
    }

    private void writeLunaticPresentation(RecordedFact<LunaticPresentedIdentity.Assigned> fact) {
        var link = fact.value().link();
        line("Lunatic presentation " + fact.id() + ". " + format.player(link.recipient().playerId())
            + " learns that " + format.player(link.subject()) + " is a Lunatic. "
            + format.player(link.actionObserver()) + " observes their choices.");
    }

    private void writeTeamReference() {
        section("Teams and Archetypes");
        line("Good team: Villagers and Burdeners.");
        line("Villagers are ordinary Good roles. Burdeners are Good roles whose mechanics can hinder or endanger Good.");
        line("Bad team: Instigators and Accomplices.");
        line("Instigators are central to the standard Good no-Instigator win condition. Accomplices support Bad without necessarily being Instigators.");
        line("Information abilities may use Evil for a player registering as Bad.");
    }

    private void writePublicKnowledge(JournalIntroduction introduction) {
        section("Public Knowledge Before The Match");
        var counts = introduction.counts();
        line("All players knew the public base roster: "
            + counts.villagers() + " Villager, " + counts.burdeners() + " Burdener, "
            + counts.accomplices() + " Accomplice, " + counts.instigators() + " Instigator, and " + counts.neutrals() + " Neutral slots.");
        line("All players knew every role under Possible Roles could appear. They did not know which roles were selected.");
        line("This post-game journal may reveal the actual roster.");
    }

    private void writeMatchRules(JournalIntroduction introduction) {
        section("Rules Relevant To This Match");
        line("The number of YES votes required for a nomination is calculated from living players only.");
        line("A dead player can spend a remaining dead YES vote. The journal calls this a ghost vote. A ghost vote counts toward the effective YES total, but the dead player does not increase the required threshold.");
        line("Each player begins with " + introduction.ghostVotes() + " available ghost votes after death.");
        line("The execution board has " + introduction.executionSlots() + " slots.");
        line("A nominee already on the execution board cannot be nominated again.");
        line("When the execution board is full, a later nominee must have a higher placement score than the weakest current board member to replace them.");
        line("Execution order uses highest placement score first. Equal scores are ordered by earlier nomination.");
        line("Execution-board placement score can differ from actual effective YES votes.");
        if (introduction.advocate()) {
            line("Advocate protection blocks board qualification unless its Advocate casts a valid base YES in that nomination's vote.");
        }
        if (introduction.agitator()) {
            line("An activated Agitator effect bypasses the ordinary threshold and sets placement score to at least the ordinary required YES count plus one.");
        }
        line("Qualification blocks still prevent board entry when another effect bypasses the ordinary vote threshold.");
        line("Victory is evaluated after every execution. If the match ends, remaining scheduled executions do not happen.");
        line("Actual role, apparent role, and registration identity are different concepts.");
        line("Unreliable information is not guaranteed to be false.");
    }

    private void beginInitialInformation() { section("Initial Information"); }
    private void beginNight() { section(ordinal(++nightNumber) + " Night"); }
    private void beginMorning() { section(ordinal(++dayNumber) + " Morning"); }
    private void beginDay() { section(ordinal(dayNumber) + " Day"); }
    private void beginMeeting() { section(ordinal(dayNumber) + " Meeting"); }

    private void abilityChoice(UUID actor, String abilityId, AbilityTarget target) {
        line(format.player(actor) + " chooses " + format.target(target) + " for " + EnglishCatalog.abilityName(abilityId) + ".");
    }

    private void abilityResolved(UUID actor, String abilityId, AbilityTarget target, boolean successful) {
        line(format.player(actor) + " uses " + EnglishCatalog.abilityName(abilityId) + " on " + format.target(target)
            + (successful ? "." : ", but the ability does not resolve successfully."));
    }

    private void informationDelivered(CommittedHistoryBatch.InformationDelivered observation) {
        String recipient = format.player(observation.observer());
        if (!observation.subject().players().isEmpty()) {
            line("Information subject: " + format.players(observation.subject().players()) + ".");
        }
        String ability = observation.sourceAbilityId() == null ? "" : EnglishCatalog.abilityName(observation.sourceAbilityId()) + " information: ";
        line(recipient + (ability.isEmpty() ? " is told: " : "'s " + ability)
            + information.render(observation.sourceAbilityId(), observation.subject(), observation.deliveredValue()) + ".");
        if (observation.unreliable()) {
            if (observation.mechanicalValue().equals(observation.deliveredValue())) {
                line("This information was generated unreliably, but the delivered result happened to match the undistorted mechanical result.");
            } else {
            line("The undistorted mechanical result was: " + information.render(observation.sourceAbilityId(), observation.subject(), observation.mechanicalValue())
                + ". The delivered information was unreliable.");
            }
        }
    }

    private void nomination(UUID nominator, UUID nominee) {
        line(format.player(nominator) + " nominates " + format.player(nominee) + ".");
    }

    private void voteResolved(VoteOutcomeRecord vote, BoardUpdate update) {
        line(vote.shownYes().isEmpty() ? "Nobody votes YES." : format.players(vote.shownYes()) + " vote YES.");
        if (!vote.shownYes().equals(vote.effectiveYes())) {
            line("Effective YES votes: " + format.players(vote.effectiveYes()) + ".");
        }
        line(vote.yesVotes() + " YES votes are counted. " + vote.requiredVotes() + " are required.");
        if (vote.thresholdBypassed()) line("The ordinary vote threshold is bypassed.");
        if (vote.placementScore() != vote.yesVotes()) {
            line("The nomination has " + vote.yesVotes() + " actual effective YES votes and a placement score of " + vote.placementScore() + ".");
        }
        for (var block : vote.qualificationBlocks()) {
            line(QualificationNarrativeFormatter.describeBlock(format, block, vote.nominee()));
        }
        switch (update) {
            case BoardUpdate.Rejected rejected -> line(format.player(vote.nominee()) + " does not enter the execution board: "
                + switch (rejected.reason()) {
                    case NOMINEE_NOT_LIVING -> "the nominee is no longer living.";
                    case PASSING_THRESHOLD_NOT_MET -> "the passing threshold was not met.";
                    case QUALIFICATION_BLOCKED -> "a recorded qualification rule blocked the nomination.";
                    case ALREADY_ON_BOARD -> "the nominee is already on the board.";
                    case PLACEMENT_SCORE_TOO_LOW -> "the placement score was not high enough.";
                });
            case BoardUpdate.Added added -> line(format.player(vote.nominee()) + " is added to the execution board with "
                + added.entry().placementScore() + " placement score.");
            case BoardUpdate.Replaced replaced -> line(format.player(replaced.added().nominee()) + " replaces "
                + format.player(replaced.removed().nominee()) + " on the execution board.");
        }
    }

    private void nominationPlacementEffectActivated(UUID nominee,
            BoardPlacementEffect effect) {
        String activation = effect.activation() == BoardPlacementEffect.ActivationKind.NOMINATION
            ? "nominates" : "casts a valid YES vote on";
        line(format.player(effect.source()) + "'s Agitator effect activates when they " + activation + " "
            + format.player(nominee) + ".");
    }

    private void executionOrder(List<BoardEntry> entries) {
        line(entries.isEmpty() ? "The meeting ends with no execution."
            : "Execution order: " + format.players(entries.stream().map(BoardEntry::nominee).toList()) + ".");
    }

    private void morningDeaths(List<DeathRecord> deaths) {
        line(deaths.isEmpty() ? "No player died during the preceding night."
            : "Players dead after the night: "
                + format.players(deaths.stream().map(DeathRecord::victim).toList()) + ".");
    }

    private void morningDeaths(int round, List<DeathRecord> deaths) {
        if (!morningDeathRounds.add(round)) return;
        morningDeaths(deaths);
    }

    private void nightResolutionFacts(List<NightStatusApplicationRecord> statuses,
            List<NightProtectionRecord> protections, List<NightLethalAttemptRecord> lethals) {
        section("Night resolution facts");
        for (NightStatusApplicationRecord status : statuses) {
            line(format.player(status.actor()) + "'s " + EnglishCatalog.abilityName(status.abilityId())
                + " applies " + status.statusId() + " to " + format.player(status.target()) + ".");
        }
        for (NightProtectionRecord protection : protections) {
            line(format.player(protection.target()) + " is protected by " + format.player(protection.actor())
                + "'s " + EnglishCatalog.abilityName(protection.abilityId()) + ".");
        }
        for (NightLethalAttemptRecord lethal : lethals) {
            line(format.player(lethal.target()) + " is targeted by " + format.player(lethal.actor())
                + "'s " + EnglishCatalog.abilityName(lethal.abilityId()) + ".");
        }
    }

    private void death(DeathRecord death) {
        String role = death.victimRole() == null ? "unknown role" : format.role(death.victimRole().roleId());
        String verb = switch (death.cause()) {
            case EXECUTION -> "is executed and dies";
            case NIGHT_KILL -> "dies from a night attack";
            default -> "dies";
        };
        line(format.player(death.victim()) + ", the " + role + ", " + verb + ".");
        for (var source : death.sources()) {
            line("The death was caused by " + format.player(source.actor()) + " using "
                + EnglishCatalog.abilityName(source.abilityId()) + ".");
        }
    }

    private void gameEnded(GameOutcome outcome) {
        section("Result");
        String team = format.team(outcome.winningTeam());
        line("The " + team + " team wins.");
        line("Winning rule: " + outcome.ruleId() + ".");
        if (outcome.reasonTranslationKey() != null) line("Reason: " + EnglishCatalog.text(outcome.reasonTranslationKey()) + ".");
    }

    private void unresolvedEnd() {
        section("Match End");
        line("The match ended without a resolved winner.");
    }

    private void section(String name) {
        blank();
        line("## " + name);
        blank();
    }

    private void line(String text) { output.accept(text); }
    private void blank() { line(""); }

    private static String ordinal(int value) {
        return switch (value) {
            case 1 -> "First";
            case 2 -> "Second";
            case 3 -> "Third";
            case 4 -> "Fourth";
            case 5 -> "Fifth";
            case 6 -> "Sixth";
            case 7 -> "Seventh";
            case 8 -> "Eighth";
            case 9 -> "Ninth";
            case 10 -> "Tenth";
            default -> value + (value % 100 >= 11 && value % 100 <= 13 ? "th" : switch (value % 10) {
                case 1 -> "st";
                case 2 -> "nd";
                case 3 -> "rd";
                default -> "th";
            });
        };
    }

}
