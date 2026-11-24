package net.methanium.veiled.presentation.journal.storage;

import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.session.state.GameOutcome;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticPresentedIdentity;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.life.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.life.NightProtectionRecord;
import net.methanium.veiled.game.history.life.NightStatusApplicationRecord;
import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;

public final class MatchJournal implements net.methanium.veiled.game.history.output.MatchHistoryOutput {
    private final java.util.Set<java.util.UUID> deliveredObservationIds = new java.util.HashSet<>();
    private final java.util.Set<Integer> morningDeathRounds = new java.util.HashSet<>();
    private final Path path;
    private final BufferedWriter writer;
    private AsyncJournalSink sink;
    private net.methanium.veiled.game.history.output.HistoryDrain drain;
    private java.util.ArrayList<String> batch;
    private final StringWriter memory;
    private final JournalFormatter format;
    private final JournalInformationRenderer information;
    private boolean failed;
    private boolean closed;
    private int nightNumber;
    private int dayNumber;

    private MatchJournal(Path path, BufferedWriter writer, StringWriter memory, Map<UUID, String> names) {
        this.path = path;
        this.writer = writer;
        this.memory = memory;
        this.format = new JournalFormatter(names);
        this.information = new JournalInformationRenderer(format);
    }

    public static MatchJournal open(GameSession session) {
        Path path = JournalPaths.newMatch(session.matchId(), session.seed());
        var journal = new MatchJournal(path, null, null, playerNames(session));
        journal.sink = new AsyncJournalSink(path);
        return journal;
    }

    @Override
    public void committed(net.methanium.veiled.game.history.output.CommittedHistoryBatch committed) {
        if (closed) throw new IllegalStateException("History output is sealed");
        batch(() -> {
        for (var entry : committed.entries()) {
            switch (entry) {
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.PhaseStarted phase -> {
                    switch (phase.phase()) {
                        case INITIAL_INFORMATION -> beginInitialInformation();
                        case NIGHT -> beginNight();
                        case MORNING -> beginMorning();
                        case DAY -> beginDay();
                        case MEETING -> beginMeeting();
                    }
                }
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.AbilityChoice value -> abilityChoice(value.actor(), value.abilityId(), value.target());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.AbilityResolved value -> abilityResolved(value.actor(), value.abilityId(), value.target(), value.successful());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.InputWindowTransition value -> {
                    var window = value.fact().value();
                    line("Private choice window " + window.window().value() + " for " + format.player(window.owner())
                        + ": " + window.transition() + " at tick " + value.fact().context().tick()
                        + ", deadline " + window.deadlineTick() + ", remaining " + window.remainingTicks() + ".");
                }
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.InformationDelivered value -> {
                    if (value.deliveryId() == null) informationDelivered(value.observation());
                    else informationDeliveredOnce(value.deliveryId(), value.observation());
                }
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.Nomination value -> nomination(value.nominator(), value.nominee());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.VoteResolved value -> voteResolved(value.vote(), value.update());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.PlacementActivated value -> nominationPlacementEffectActivated(value.nominee(), value.effect());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.ExecutionOrder value -> executionOrder(value.entries());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.MorningDeaths value -> morningDeaths(value.round(), value.deaths());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.NightFacts value -> nightResolutionFacts(value.statuses(), value.protections(), value.lethals());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.Death value -> death(value.death());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.LethalDeathLink value -> {
                    var link = value.link();
                    line("Lethal attempt fact " + link.attemptFactId() + " contributed to death fact " + link.deathFactId()
                        + (link.executionId() == null ? "." : " in execution " + link.executionId().value() + "."));
                }
                case CommittedHistoryBatch.LunaticPresentationAssigned value -> writeLunaticPresentation(value.fact());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.GameEnded value -> gameEnded(value.outcome());
                case net.methanium.veiled.game.history.output.CommittedHistoryBatch.UnresolvedEnd ignored -> unresolvedEnd();
            }
        }
        });
    }

    public void startOpening() { if (sink != null) sink.start(); }
    public java.util.concurrent.CompletableFuture<Void> ready() {
        return sink == null ? java.util.concurrent.CompletableFuture.completedFuture(null) : sink.ready();
    }
    public net.methanium.veiled.game.history.output.HistoryDrain finishAsync() {
        if (drain != null) return drain;
        closed = true;
        if (sink != null) {
            var sinkDrain = sink.finish();
            drain = new net.methanium.veiled.game.history.output.HistoryDrain(sinkDrain.completion(), sinkDrain.workerFinished());
            var outputPath = path;
            drain.outputCompletion().whenComplete((ignored, failure) -> {
                if (failure != null) Veiled.LOGGER.error("Live journal output incomplete: {}", outputPath, failure);
            });
            return drain;
        }
        try { writer.close(); } catch (IOException failure) { throw new IllegalStateException(failure); }
        var done = java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
        drain = new net.methanium.veiled.game.history.output.HistoryDrain(done, done);
        return drain;
    }
    private void submit(List<String> lines) {
        if (sink.append(lines) == AsyncJournalSink.AppendResult.FAILED && !failed) {
            failed = true;
            Veiled.LOGGER.error("Veiled match journal incomplete: {} after sequence {}", path, sink.status().flushed(), sink.status().failure());
        }
    }
    private void batch(Runnable operation) {
        if (batch != null) { operation.run(); return; }
        batch = new java.util.ArrayList<>();
        try { operation.run(); if (sink != null && !batch.isEmpty()) submit(batch); }
        finally { batch = null; }
    }

    public static MatchJournal inMemory(GameSession session) {
        StringWriter memory = new StringWriter();
        return new MatchJournal(null, new BufferedWriter(memory), memory,
            playerNames(session));
    }

    public String text() {
        if (memory == null) throw new IllegalStateException("Journal is file-backed");
        return memory.toString();
    }

    public Path path() { return path; }

    public void writeIntroduction(GameSession session) {
        batch(() -> {
            line("# Veiled Match Journal");
            blank();
            line("Veiled is: A werewolf like social-deduction game with hidden roles, unreliable information, nominations, voting, executions, night actions, and team-based victory conditions.");
            blank();
            writeTeamReference();
            writePublicKnowledge(session);
            writeMatchRules(session);
            section("Possible Roles");
            session.publicRoleDomain().orderedIds().stream()
                .map(session.content()::role)
                .sorted(Comparator.comparing(role -> EnglishCatalog.text(role.nameTranslationKey())))
                .forEach(role -> line(format.roleIdentity(role) + " - "
                    + EnglishCatalog.text(role.abilityTranslationKey())));
            section("Players");
            for (var player : session.playersBySeat()) {
                var actual = player.role().startingDefinition();
                var apparent = player.role().apparentDefinition();
                String name = format.player(player.id());
                line(name + " is the " + format.roleIdentity(actual) + ".");
                if (!actual.id().equals(apparent.id())) {
                    line(name + " is shown " + format.roleIdentity(apparent) + " as their role.");
                }
            }
            session.ledger().facts(LunaticPresentedIdentity.Assigned.class).forEach(this::writeLunaticPresentation);
            writeSeating(session);

        });
    }

    private void writeLunaticPresentation(RecordedFact<LunaticPresentedIdentity.Assigned> fact) {
        var link = fact.value().link();
        line("Lunatic presentation " + fact.id() + ". " + format.player(link.recipient().playerId())
            + " learns that " + format.player(link.subject()) + " is a Lunatic. "
            + format.player(link.actionObserver()) + " observes their choices.");
    }

    private static Map<UUID, String> playerNames(GameSession session) {
        Map<UUID, String> result = new java.util.LinkedHashMap<>();
        for (var player : session.playersBySeat()) result.put(player.id(), session.playerName(player.id()));
        return Map.copyOf(result);
    }

    private void writeTeamReference() {
        section("Teams and Archetypes");
        line("Good team: Villagers and Burdeners.");
        line("Villagers are ordinary Good roles. Burdeners are Good roles whose mechanics can hinder or endanger Good.");
        line("Bad team: Instigators and Accomplices.");
        line("Instigators are central to the standard Good no-Instigator win condition. Accomplices support Bad without necessarily being Instigators.");
        line("Information abilities may use Evil for a player registering as Bad.");
    }

    private void writePublicKnowledge(GameSession session) {
        section("Public Knowledge Before The Match");
        var counts = session.publicRosterCounts();
        line("All players knew the public base roster: "
            + counts.villagers() + " Villager, " + counts.burdeners() + " Burdener, "
            + counts.accomplices() + " Accomplice, " + counts.instigators() + " Instigator, and " + counts.neutrals() + " Neutral slots.");
        line("All players knew every role under Possible Roles could appear. They did not know which roles were selected.");
        line("This post-game journal may reveal the actual roster.");
    }

    private void writeMatchRules(GameSession session) {
        section("Rules Relevant To This Match");
        line("The number of YES votes required for a nomination is calculated from living players only.");
        line("A dead player can spend a remaining dead YES vote. The journal calls this a ghost vote. A ghost vote counts toward the effective YES total, but the dead player does not increase the required threshold.");
        line("Each player begins with " + session.config().deadYesVoteLimit() + " available ghost votes after death.");
        line("The execution board has " + session.config().configuredExecutionSlots() + " slots.");
        line("A nominee already on the execution board cannot be nominated again.");
        line("When the execution board is full, a later nominee must have a higher placement score than the weakest current board member to replace them.");
        line("Execution order uses highest placement score first. Equal scores are ordered by earlier nomination.");
        line("Execution-board placement score can differ from actual effective YES votes.");
        if (session.possibleRoleIds().contains("advocate")) {
            line("Advocate protection blocks board qualification unless its Advocate casts a valid base YES in that nomination's vote.");
        }
        if (session.possibleRoleIds().contains("agitator")) {
            line("An activated Agitator effect bypasses the ordinary threshold and sets placement score to at least the ordinary required YES count plus one.");
        }
        line("Qualification blocks still prevent board entry when another effect bypasses the ordinary vote threshold.");
        line("Victory is evaluated after every execution. If the match ends, remaining scheduled executions do not happen.");
        line("Actual role, apparent role, and registration identity are different concepts.");
        line("Unreliable information is not guaranteed to be false.");
    }

    private void writeSeating(GameSession session) {
        section("Seating");
        line("Clockwise seating order: " + format.players(session.playersBySeat().stream()
            .map(player -> player.id()).toList()) + ".");
    }

    public void beginInitialInformation() { section("Initial Information"); }
    public void beginNight() { section(ordinal(++nightNumber) + " Night"); }
    public void beginMorning() { section(ordinal(++dayNumber) + " Morning"); }
    public void beginDay() { section(ordinal(dayNumber) + " Day"); }
    public void beginMeeting() { section(ordinal(dayNumber) + " Meeting"); }

    public void abilityChoice(UUID actor, String abilityId, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target) {
        line(format.player(actor) + " chooses " + format.target(target) + " for " + EnglishCatalog.abilityName(abilityId) + ".");
    }

    public void abilityResolved(UUID actor, String abilityId, net.methanium.veiled.game.mechanics.ability.target.AbilityTarget target, boolean successful) {
        line(format.player(actor) + " uses " + EnglishCatalog.abilityName(abilityId) + " on " + format.target(target)
            + (successful ? "." : ", but the ability does not resolve successfully."));
    }

    public void informationDelivered(Observation observation) {
        batch(() -> {
            String recipient = format.player(observation.observer());
            if (!observation.subject().players().isEmpty()) {
                line("Information subject: " + format.players(observation.subject().players()) + ".");
            }
            String ability = observation.sourceAbilityId() == null ? "" : EnglishCatalog.abilityName(observation.sourceAbilityId()) + " information: ";
            line(recipient + (ability.isEmpty() ? " is told: " : "'s " + ability)
                + information.render(observation, observation.deliveredValue()) + ".");
            if (observation.unreliable()) {
                if (observation.mechanicalValue().equals(observation.deliveredValue())) {
                    line("This information was generated unreliably, but the delivered result happened to match the undistorted mechanical result.");
                } else {
                line("The undistorted mechanical result was: " + information.render(observation, observation.mechanicalValue())
                    + ". The delivered information was unreliable.");
                }
            }

        });
    }

    public void informationDeliveredOnce(java.util.UUID deliveryId, Observation observation) {
        if (!deliveredObservationIds.add(deliveryId)) return;
        informationDelivered(observation);
    }

    public void nomination(UUID nominator, UUID nominee) {
        line(format.player(nominator) + " nominates " + format.player(nominee) + ".");
    }

    public void voteResolved(VoteOutcomeRecord vote, BoardUpdate update) {
        batch(() -> {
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

        });
    }

    public void nominationPlacementEffectActivated(UUID nominee,
            net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect effect) {
        String activation = effect.activation() == net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect.ActivationKind.NOMINATION
            ? "nominates" : "casts a valid YES vote on";
        line(format.player(effect.source()) + "'s Agitator effect activates when they " + activation + " "
            + format.player(nominee) + ".");
    }

    public void executionOrder(java.util.List<BoardEntry> entries) {
        line(entries.isEmpty() ? "The meeting ends with no execution."
            : "Execution order: " + format.players(entries.stream().map(BoardEntry::nominee).toList()) + ".");
    }

    public void morningDeaths(java.util.List<DeathRecord> deaths) {
        line(deaths.isEmpty() ? "No player died during the preceding night."
            : "Players dead after the night: "
                + format.players(deaths.stream().map(DeathRecord::victim).toList()) + ".");
    }

    public void morningDeaths(int round, java.util.List<DeathRecord> deaths) {
        if (!morningDeathRounds.add(round)) return;
        morningDeaths(deaths);
    }

    public void nightResolutionFacts(List<NightStatusApplicationRecord> statuses,
            List<NightProtectionRecord> protections, List<NightLethalAttemptRecord> lethals) {
        batch(() -> {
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

        });
    }

    public void death(DeathRecord death) {
        batch(() -> {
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

        });
    }

    public void gameEnded(GameOutcome outcome) {
        batch(() -> {
            section("Result");
            String team = format.team(outcome.winningTeam());
            line("The " + team + " team wins.");
            line("Winning rule: " + outcome.ruleId() + ".");
            if (outcome.reasonTranslationKey() != null) line("Reason: " + EnglishCatalog.text(outcome.reasonTranslationKey()) + ".");

        });
    }

    public void unresolvedEnd() {
        section("Match End");
        line("The match ended without a resolved winner.");
    }

    public void section(String name) {
        batch(() -> { blank(); line("## " + name); blank(); });
        if (sink != null) sink.checkpoint();
    }
    public void line(String text) { write(text); }
    public void blank() { write(""); }

    private void write(String text) {
        if (failed || closed) return;
        if (sink != null) {
            if (batch != null) batch.add(text);
            else submit(List.of(text));
            return;
        }
        try {
            writer.write(text);
            writer.newLine();
            writer.flush();
        } catch (IOException exception) {
            failed = true;
            Veiled.LOGGER.error("Veiled match journal failed: {}", path, exception);
        }
    }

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

    @Override public void close() {
        if (!closed) finishAsync();
    }
}
