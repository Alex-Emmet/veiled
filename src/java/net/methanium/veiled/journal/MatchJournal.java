package net.methanium.veiled.journal;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.GameOutcome;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.meeting.BoardEntry;
import net.methanium.veiled.game.meeting.BoardUpdate;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.meeting.VoteResolution;
import net.methanium.veiled.game.role.Team;

public final class MatchJournal implements AutoCloseable {
    private final Path path;
    private final BufferedWriter writer;
    private final JournalFormatter format;
    private boolean failed;
    private boolean closed;
    private int nightNumber;
    private int dayNumber;

    private MatchJournal(Path path, BufferedWriter writer, Map<UUID, String> names) {
        this.path = path;
        this.writer = writer;
        this.format = new JournalFormatter(names);
    }

    public static MatchJournal open(GameSession session) {
        Path path = JournalPaths.newMatch(session.seed());
        try {
            Files.createDirectories(path.getParent());
            BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            Map<UUID, String> names = new LinkedHashMap<>();
            for (var player : session.playersBySeat()) names.put(player.id(), session.playerName(player.id()));
            return new MatchJournal(path, writer, names);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not create Veiled journal " + path, exception);
        }
    }

    public Path path() { return path; }

    public void writeIntroduction(GameSession session) {
        line("# Veiled Match Journal");
        blank();
        line("Veiled is: A werewolf like social-deduction game with hidden roles, unreliable information, nominations, voting, executions, night actions, and team-based victory conditions.");
        blank();
        section("Narrator Instructions");
        line(NarratorInstructions.POST_GAME);
        writeMatchRules(session);
        section("Possible Roles");
        session.publicPreset().possibleRoleIds().stream()
            .map(net.methanium.veiled.game.role.RoleRegistry::get)
            .sorted(Comparator.comparing(role -> EnglishCatalog.text(role.nameTranslationKey())))
            .forEach(role -> line(EnglishCatalog.text(role.nameTranslationKey()) + " - "
                + EnglishCatalog.text(role.descriptionTranslationKey())));
        section("Players");
        for (var player : session.playersBySeat()) {
            var actual = player.role().startingDefinition();
            var apparent = player.role().apparentDefinition();
            String name = format.player(player.id());
            line(name + " is the " + format.role(actual.id()) + ".");
            if (!actual.id().equals(apparent.id())) {
                line(name + " is shown the " + format.role(apparent.id()) + " as their role.");
            }
        }
        writeSeating(session);
    }

    private void writeMatchRules(GameSession session) {
        section("Rules Relevant To This Match");
        line("The number of YES votes required for a nomination is calculated from living players only.");
        line("A dead player can spend a remaining dead YES vote. The journal calls this a ghost vote. A ghost vote counts toward the effective YES total, but the dead player does not increase the required threshold.");
        line("Each player begins with " + session.config().deadYesVoteLimit() + " available ghost votes after death.");
        line("The execution board has " + session.config().configuredExecutionSlots() + " slots.");
        line("A nominee already on the execution board cannot be nominated again.");
        line("When the execution board is full, a later nominee must receive more effective YES votes than the weakest current board member to replace them.");
        line("Execution order is highest vote total first. Equal vote totals are ordered by earlier nomination.");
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
        line(recipient + " is told: " + format.informationValue(observation.deliveredValue()) + ".");
        if (!observation.trueValue().equals(observation.deliveredValue())) {
            line("The true server result was: " + format.informationValue(observation.trueValue())
                + ". The information given to " + recipient + " was unreliable.");
        }
    }

    public void nomination(UUID nominator, UUID nominee) {
        line(format.player(nominator) + " nominates " + format.player(nominee) + ".");
    }

    public void voteResolved(UUID nominee, Map<UUID, VoteIntent> intents, VoteResolution resolution,
            BoardUpdate update) {
        List<UUID> shownYes = intents.entrySet().stream().filter(entry -> entry.getValue() == VoteIntent.YES)
            .map(Map.Entry::getKey).toList();
        List<UUID> countedYes = resolution.effectiveVotes().entrySet().stream().filter(Map.Entry::getValue)
            .map(Map.Entry::getKey).toList();
        line(shownYes.isEmpty() ? "Nobody votes YES." : format.players(shownYes) + " vote YES.");
        if (!shownYes.equals(countedYes)) line("Effective YES votes: " + format.players(countedYes) + ".");
        line(resolution.yesCount() + " YES votes are counted. " + resolution.requiredCount() + " are required.");
        switch (update) {
            case BoardUpdate.Rejected ignored -> line(format.player(nominee) + " does not enter the execution board.");
            case BoardUpdate.Added added -> line(format.player(nominee) + " is added to the execution board with "
                + added.entry().yesVotes() + " votes.");
            case BoardUpdate.Replaced replaced -> line(format.player(replaced.added().nominee()) + " replaces "
                + format.player(replaced.removed().nominee()) + " on the execution board.");
        }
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
