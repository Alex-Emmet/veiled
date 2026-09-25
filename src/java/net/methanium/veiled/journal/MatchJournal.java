package net.methanium.veiled.journal;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.GameOutcome;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.VoteOutcomeRecord;
import net.methanium.veiled.game.history.NightLethalAttemptRecord;
import net.methanium.veiled.game.history.NightProtectionRecord;
import net.methanium.veiled.game.history.NightStatusApplicationRecord;
import net.methanium.veiled.game.meeting.BoardEntry;
import net.methanium.veiled.game.meeting.BoardUpdate;

public final class MatchJournal implements AutoCloseable {
    private final Path path;
    private final BufferedWriter writer;
    private final StringWriter memory;
    private final JournalFormatter format;
    private final JournalInformationRenderer information;
    private final NarratorNameRegistry names;
    private final MatchLedger ledger;
    private boolean failed;
    private boolean closed;
    private int nightNumber;
    private int dayNumber;

    private MatchJournal(Path path, BufferedWriter writer, StringWriter memory, NarratorNameRegistry names, MatchLedger ledger) {
        this.path = path;
        this.writer = writer;
        this.memory = memory;
        this.names = names;
        this.ledger = ledger;
        this.format = new JournalFormatter(names);
        this.information = new JournalInformationRenderer(format);
    }

    public static MatchJournal open(GameSession session) {
        Path path = JournalPaths.newMatch(session.matchId(), session.seed());
        try {
            Files.createDirectories(path.getParent());
            BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            NarratorNameRegistry names = NarratorNameRegistry.create(session);
            return new MatchJournal(path, writer, null, names, session.ledger());
        } catch (IOException exception) {
            throw new IllegalStateException("Could not create Veiled journal " + path, exception);
        }
    }

    public static MatchJournal inMemory(GameSession session) {
        StringWriter memory = new StringWriter();
        return new MatchJournal(null, new BufferedWriter(memory), memory,
            NarratorNameRegistry.create(session), session.ledger());
    }

    public String text() {
        if (memory == null) throw new IllegalStateException("Journal is file-backed");
        return memory.toString();
    }

    public Path path() { return path; }

    public void writeIntroduction(GameSession session) {
        line("# Veiled Match Journal");
        blank();
        line("Veiled is: A werewolf like social-deduction game with hidden roles, unreliable information, nominations, voting, executions, night actions, and team-based victory conditions.");
        blank();
        section("Narrator Instructions");
        line(NarratorInstructions.POST_GAME);
        writePlayerNames();
        writeTeamReference();
        writePublicKnowledge(session);
        writeMatchRules(session);
        section("Possible Roles");
        session.possibleRoleIds().stream()
            .map(net.methanium.veiled.game.role.RoleRegistry::get)
            .sorted(Comparator.comparing(role -> EnglishCatalog.text(role.nameTranslationKey())))
            .forEach(role -> line(format.roleIdentity(role) + " - "
                + EnglishCatalog.text(role.descriptionTranslationKey())));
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
        writeSeating(session);
    }

    private void writePlayerNames() {
        section("Player Names");
        line("Use simplified names throughout narration. Original Minecraft names appear only for identification.");
        blank();
        for (NarratorName name : names.all()) {
            line(name.display().equals(name.original()) ? name.display() : name.display() + " = " + name.original());
        }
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
        var counts = session.publicPreset().countsFor(session.players().size());
        line("All players knew the public archetype preset and its base roster for this player count: "
            + counts.villagers() + " Villager, " + counts.burdeners() + " Burdener, "
            + counts.accomplices() + " Accomplice, and " + counts.instigators() + " Instigator slots.");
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

    public void abilityChoice(UUID actor, String abilityId, net.methanium.veiled.game.ability.AbilityTarget target) {
        line(format.player(actor) + " chooses " + format.target(target) + " for " + EnglishCatalog.abilityName(abilityId) + ".");
    }

    public void abilityResolved(UUID actor, String abilityId, net.methanium.veiled.game.ability.AbilityTarget target, boolean successful) {
        line(format.player(actor) + " uses " + EnglishCatalog.abilityName(abilityId) + " on " + format.target(target)
            + (successful ? "." : ", but the ability does not resolve successfully."));
    }

    public void informationDelivered(Observation observation) {
        String recipient = format.player(observation.observer());
        String ability = observation.sourceAbilityId() == null ? "" : EnglishCatalog.abilityName(observation.sourceAbilityId()) + " information: ";
        line(recipient + (ability.isEmpty() ? " is told: " : "'s " + ability)
            + information.render(observation, observation.deliveredValue()) + ".");
        if (observation.unreliable()) {
            if (observation.trueValue().equals(observation.deliveredValue())) {
                line("This information was generated unreliably, but the delivered result happened to match the true server result.");
            } else {
            line("The true server result was: " + information.render(observation, observation.trueValue())
                + ". The delivered information was unreliable.");
            }
        }
    }

    public void nomination(UUID nominator, UUID nominee) {
        line(format.player(nominator) + " nominates " + format.player(nominee) + ".");
    }

    public void voteResolved(VoteOutcomeRecord vote, BoardUpdate update) {
        line(vote.shownYes().isEmpty() ? "Nobody votes YES." : format.players(vote.shownYes()) + " vote YES.");
        if (!vote.shownYes().equals(vote.effectiveYes())) {
            line("Effective YES votes: " + format.players(vote.effectiveYes()) + ".");
        }
        line(vote.yesVotes() + " YES votes are counted. " + vote.requiredVotes() + " are required.");
        if (vote.thresholdBypassed()) line("The ordinary vote threshold is bypassed.");
        if (vote.placementScore() != vote.yesVotes()) {
            line("The nomination has " + vote.yesVotes() + " actual effective YES votes and a placement score of " + vote.placementScore() + ".");
        }
        for (UUID source : vote.qualificationBlockSources()) {
            line(format.player(source) + " blocks this nominee from qualifying for the execution board.");
        }
        switch (update) {
            case BoardUpdate.Rejected ignored -> line(format.player(vote.nominee()) + " does not enter the execution board.");
            case BoardUpdate.Added added -> line(format.player(vote.nominee()) + " is added to the execution board with "
                + added.entry().placementScore() + " placement score.");
            case BoardUpdate.Replaced replaced -> line(format.player(replaced.added().nominee()) + " replaces "
                + format.player(replaced.removed().nominee()) + " on the execution board.");
        }
    }

    public void nominationPlacementEffectActivated(net.methanium.veiled.game.meeting.NominationSession nomination,
            net.methanium.veiled.game.meeting.BoardPlacementEffect effect) {
        String activation = effect.activation() == net.methanium.veiled.game.meeting.BoardPlacementEffect.ActivationKind.NOMINATION
            ? "nominates" : "casts a valid YES vote on";
        line(format.player(effect.source()) + "'s Agitator effect activates when they " + activation + " "
            + format.player(nomination.nominee()) + ".");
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

    public void nightResolutionFacts(MatchLedger ledger, int round) {
        section("Night resolution facts");
        for (NightStatusApplicationRecord status : ledger.statusApplicationsTonight(round)) {
            line(format.player(status.actor()) + "'s " + EnglishCatalog.abilityName(status.abilityId())
                + " applies " + status.statusId() + " to " + format.player(status.target()) + ".");
        }
        for (NightProtectionRecord protection : ledger.protectionsTonight(round)) {
            line(format.player(protection.target()) + " is protected by " + format.player(protection.actor())
                + "'s " + EnglishCatalog.abilityName(protection.abilityId()) + ".");
        }
        for (NightLethalAttemptRecord lethal : ledger.lethalAttemptsTonight(round)) {
            line(format.player(lethal.target()) + " is targeted by " + format.player(lethal.actor())
                + "'s " + EnglishCatalog.abilityName(lethal.abilityId()) + ".");
        }
    }

    public void death(DeathRecord death) {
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

    public void gameEnded(GameOutcome outcome) {
        writeSuggestedStoryThreads();
        section("Result");
        String team = switch (outcome.winningTeam()) {
            case GOOD -> "Good";
            case BAD -> "Bad";
            case NEUTRAL -> "Neutral";
        };
        line("The " + team + " team wins.");
        line("Winning rule: " + outcome.ruleId() + ".");
        if (outcome.reasonTranslationKey() != null) line("Reason: " + EnglishCatalog.text(outcome.reasonTranslationKey()) + ".");
    }

    private void writeSuggestedStoryThreads() {
        List<StoryThread> threads = new PostGameNarrativeAnalyzer(format).analyze(ledger);
        if (threads.isEmpty()) return;
        section("Suggested Story Threads");
        line("Deterministic connections from recorded facts. These are narration suggestions, not additional game events.");
        for (StoryThread thread : threads) line("- " + thread.narratorHint());
    }

    public void section(String name) { blank(); line("## " + name); blank(); }
    public void line(String text) { write(text); }
    public void blank() { write(""); }

    private void write(String text) {
        if (failed || closed) return;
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
        if (closed) return;
        closed = true;
        try {
            writer.close();
        } catch (IOException exception) {
            Veiled.LOGGER.error("Could not close Veiled journal {}", path, exception);
        }
    }
}
