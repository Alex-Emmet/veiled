package net.methanium.veiled.network.recap;

import static net.methanium.veiled.network.recap.RecapCodec.uuid;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionKind;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;
import net.methanium.veiled.presentation.recap.model.BallotEntryStatus;
import net.methanium.veiled.presentation.recap.model.BallotVoterView;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.methanium.veiled.presentation.recap.model.RecapBounds;
import net.methanium.veiled.presentation.recap.model.RecapPlayer;
import net.methanium.veiled.presentation.recap.model.RecapRole;
import net.methanium.veiled.presentation.recap.model.RecapRow;
import net.methanium.veiled.presentation.recap.model.RecapSectionId;
import net.methanium.veiled.presentation.recap.model.RecapSectionKind;
import net.methanium.veiled.presentation.recap.model.ResultContribution;
import net.methanium.veiled.presentation.recap.model.ResultEdge;
import net.methanium.veiled.presentation.recap.model.VictoryTitlePlan;
import net.methanium.veiled.presentation.text.GameTerm;

public final class RecapArchiveRecords {
    private static final RecapCodec.ValueEncoding ARCHIVE = RecapCodec.ValueEncoding.ARCHIVE;

    private RecapArchiveRecords() {}

    @FunctionalInterface
    public interface RecordSink {
        void write(RecordWriter record) throws IOException;

        default void write(String identity, RecordWriter record) throws IOException {
            write(record);
        }

        default void write(String identity, List<Long> evidence, RecordWriter record) throws IOException {
            write(identity, record);
        }
    }

    @FunctionalInterface
    public interface RecordWriter {
        void write(DataOutputStream out) throws IOException;
    }

    public static void write(MatchRecap recap, RecapArchiveSection section, RecordSink sink) throws IOException {
        var story = recap.story();
        var history = recap.publicHistory();

        switch (section) {
            case PLAYERS -> {
                for (var player : recap.players()) sink.write(player.id().toString(), out -> ARCHIVE.player(out, player));
            }
            case ROLES -> {
                for (var role : recap.roles()) sink.write(role.id(), out -> ARCHIVE.role(out, role));
            }
            case SETTINGS -> {
                for (var setting : new TreeMap<>(recap.settings()).entrySet()) {
                    sink.write(setting.getKey(), out -> ARCHIVE.setting(out, setting.getKey(), setting.getValue()));
                }
            }
            case GLOSSARY -> {
                for (var term : GameTerm.values()) {
                    sink.write(term.id(), out -> {
                        ARCHIVE.text(out, term.id());
                        ARCHIVE.text(out, term.nameTranslationKey());
                        ARCHIVE.text(out, term.descriptionTranslationKey());
                    });
                }
            }
            case TITLE -> sink.write(out -> ARCHIVE.message(out, story.title(), 0));
            case SUBTITLES -> {
                for (int i = 0; i < story.subtitles().size(); i++) {
                    int subtitleIndex = i;
                    var subtitle = story.subtitles().get(i);
                    sink.write(out -> {
                        out.writeInt(subtitleIndex);
                        ARCHIVE.message(out, subtitle.message(), 0);
                    });
                }
            }
            case ENDING_RULES -> {
                for (var rule : story.endingRuleIds()) sink.write(out -> ARCHIVE.text(out, rule));
            }
            case CONTRIBUTIONS -> {
                for (var contribution : story.contributions()) {
                    sink.write(out -> ARCHIVE.contribution(out, contribution));
                }
            }
            case EDGES -> {
                for (var edge : story.edges()) sink.write(out -> ARCHIVE.edge(out, edge));
            }
            case TITLE_PLAN, TITLE_PLAN_CONTRIBUTIONS, TITLE_PLAN_ENDING_RULES, TITLE_PLAN_EVIDENCE -> {
                if (story.titlePlan() != null) writeTitlePlan(story.titlePlan(), section, sink);
            }
            case TIMELINE, TIMELINE_DETAILS, TIMELINE_EVIDENCE, BALLOT_VOTERS, BALLOT_REASONS -> {
                for (var row : recap.rows()) writeTimeline(row, section, sink);
            }
            case PUBLIC_ACTIONS -> {
                for (var action : history.actions()) sink.write(out -> ARCHIVE.action(out, action));
            }
            case PUBLIC_DECLARATIONS -> {
                for (var declaration : history.declarations()) {
                    sink.write(out -> ARCHIVE.declaration(out, declaration));
                }
            }
            case PUBLIC_DEATHS -> {
                for (var death : history.deathAnnouncements()) sink.write(out -> ARCHIVE.deathAnnouncement(out, death));
            }
            case METADATA -> sink.write(out -> ARCHIVE.metadata(out, recap));
            case SUBTITLE_EVIDENCE -> {
                for (int i = 0; i < story.subtitles().size(); i++) {
                    int subtitleIndex = i;
                    for (long factId : story.subtitles().get(i).supportingFactIds()) {
                        sink.write(Integer.toString(subtitleIndex), out -> {
                            out.writeInt(subtitleIndex);
                            out.writeLong(factId);
                        });
                    }
                }
            }
            case CONTRIBUTION_SUBJECTS -> {
                for (var contribution : story.contributions()) {
                    for (var subject : contribution.subjects()) {
                        sink.write(out -> {
                            out.writeLong(contribution.eventId());
                            ARCHIVE.identity(out, subject);
                        });
                    }
                }
            }
            case CONTRIBUTION_EVIDENCE -> {
                for (var contribution : story.contributions()) {
                    for (long factId : contribution.evidenceFactIds()) {
                        writeEvidence(sink, contribution.eventId(), factId);
                    }
                }
            }
        }
    }

    private static void writeEvidence(RecordSink sink, long parentId, long factId) throws IOException {
        sink.write(Long.toString(parentId), out -> {
            out.writeLong(parentId);
            out.writeLong(factId);
        });
    }

    private static void writeTitlePlan(VictoryTitlePlan plan, RecapArchiveSection section, RecordSink sink)
            throws IOException {
        switch (section) {
            case TITLE_PLAN -> sink.write(out -> ARCHIVE.text(out, plan.templateId()));
            case TITLE_PLAN_CONTRIBUTIONS -> {
                for (long eventId : plan.orderedContributionIds()) sink.write(out -> out.writeLong(eventId));
            }
            case TITLE_PLAN_ENDING_RULES -> {
                for (var rule : plan.selectedEndingRuleIds()) sink.write(out -> ARCHIVE.text(out, rule));
            }
            case TITLE_PLAN_EVIDENCE -> {
                for (long factId : plan.supportingFactIds()) sink.write(out -> out.writeLong(factId));
            }
            default -> throw new IllegalArgumentException("Not a title plan section: " + section);
        }
    }

    public static void writeTimeline(RecapRow row, RecapArchiveSection section, RecordSink sink) throws IOException {
        String identity = Long.toString(row.rowId());
        switch (section) {
            case TIMELINE -> sink.write(identity, row.supportingFactIds(), out -> {
                ARCHIVE.timeline(out, row);
                out.writeBoolean(!row.details().isEmpty());
                out.writeBoolean(!row.supportingFactIds().isEmpty());
                out.writeBoolean(row.ballot().isPresent());
                if (row.ballot().isPresent()) out.writeLong(row.ballot().orElseThrow().nominationId());
            });
            case TIMELINE_DETAILS -> {
                for (var detail : row.details()) {
                    sink.write(identity, out -> {
                        out.writeLong(row.rowId());
                        ARCHIVE.message(out, detail, 0);
                    });
                }
            }
            case TIMELINE_EVIDENCE -> {
                for (long factId : row.supportingFactIds()) writeEvidence(sink, row.rowId(), factId);
            }
            case BALLOT_VOTERS, BALLOT_REASONS -> {
                if (row.ballot().isEmpty()) return;
                var voters = row.ballot().orElseThrow().voters();
                for (int i = 0; i < voters.size(); i++) {
                    var voter = voters.get(i);
                    if (section == RecapArchiveSection.BALLOT_VOTERS) {
                        writeBallotRow(sink, row.rowId(), i, out -> ARCHIVE.voter(out, voter));
                    } else {
                        for (var reason : voter.reasons()) {
                            writeBallotRow(sink, row.rowId(), i, out -> ARCHIVE.message(out, reason, 0));
                        }
                    }
                }
            }
            default -> throw new IllegalArgumentException("Not a timeline section: " + section);
        }
    }

    private static void writeBallotRow(RecordSink sink, long rowId, int voterIndex, RecordWriter value) throws IOException {
        sink.write(Long.toString(rowId), out -> {
            out.writeLong(rowId);
            out.writeInt(voterIndex);
            value.write(out);
        });
    }

    /** Reads one complete logical record and leaves the input open. */
    public static RecapArchiveRow read(RecapArchiveSection section, InputStream input) throws IOException {
        var in = new DataInputStream(input);
        try {
            RecapArchiveRow row = switch (section) {
                case PLAYERS -> new RecapArchiveRow.Player(readPlayer(in));
                case ROLES -> new RecapArchiveRow.Role(readRole(in));
                case SETTINGS -> new RecapArchiveRow.Setting(ARCHIVE.text(in), ARCHIVE.text(in));
                case GLOSSARY -> new RecapArchiveRow.Glossary(ARCHIVE.text(in), ARCHIVE.text(in), ARCHIVE.text(in));
                case TITLE -> new RecapArchiveRow.Title(ARCHIVE.message(in, 0));
                case SUBTITLES -> new RecapArchiveRow.Subtitle(nonNegative(in), ARCHIVE.message(in, 0));
                case ENDING_RULES -> new RecapArchiveRow.EndingRule(ARCHIVE.text(in));
                case CONTRIBUTIONS -> readContribution(in);
                case EDGES -> new RecapArchiveRow.Edge(readEdge(in));
                case TITLE_PLAN -> new RecapArchiveRow.TitlePlan(ARCHIVE.text(in));
                case TIMELINE -> readTimeline(in);
                case TIMELINE_DETAILS -> new RecapArchiveRow.TimelineDetail(positiveId(in), ARCHIVE.message(in, 0));
                case TIMELINE_EVIDENCE -> new RecapArchiveRow.TimelineEvidence(positiveId(in), positiveId(in));
                case BALLOT_VOTERS -> readVoter(in);
                case BALLOT_REASONS -> new RecapArchiveRow.BallotReason(
                    positiveId(in), nonNegative(in), ARCHIVE.message(in, 0));
                case PUBLIC_ACTIONS -> new RecapArchiveRow.PublicAction(readAction(in));
                case PUBLIC_DECLARATIONS -> new RecapArchiveRow.Declaration(
                    new PublicDeclaration(in.readLong(), in.readInt(), ARCHIVE.text(in), ARCHIVE.text(in), ARCHIVE.text(in)));
                case PUBLIC_DEATHS -> new RecapArchiveRow.Death(readDeath(in));
                case METADATA -> readMetadata(in);
                case SUBTITLE_EVIDENCE -> new RecapArchiveRow.SubtitleEvidence(nonNegative(in), positiveId(in));
                case CONTRIBUTION_SUBJECTS -> new RecapArchiveRow.ContributionSubject(eventId(in), readIdentity(in));
                case CONTRIBUTION_EVIDENCE -> new RecapArchiveRow.ContributionEvidence(eventId(in), positiveId(in));
                case TITLE_PLAN_CONTRIBUTIONS -> new RecapArchiveRow.TitlePlanContribution(eventId(in));
                case TITLE_PLAN_ENDING_RULES -> new RecapArchiveRow.TitlePlanEndingRule(ARCHIVE.text(in));
                case TITLE_PLAN_EVIDENCE -> new RecapArchiveRow.TitlePlanEvidence(positiveId(in));
            };
            if (in.read() != -1) throw new IOException("Trailing archive record bytes in " + section);
            return row;
        } catch (IllegalArgumentException failure) {
            throw new IOException("Invalid archive record in " + section, failure);
        }
    }

    private static RecapArchiveRow.Metadata readMetadata(DataInputStream in) throws IOException {
        UUID matchId = uuid(in);
        long revision = in.readLong();
        RecapProtocol.revision(revision);
        var bounds = new RecapBounds(in.readLong(), in.readLong());
        Team winner = ARCHIVE.enumeration(in, Team.class);
        return new RecapArchiveRow.Metadata(matchId, revision, bounds, winner, in.readBoolean());
    }

    private static RecapPlayer readPlayer(DataInputStream in) throws IOException {
        return new RecapPlayer(uuid(in), ARCHIVE.text(in), in.readInt(), ARCHIVE.text(in), ARCHIVE.text(in),
            ARCHIVE.enumeration(in, Team.class), in.readBoolean(), ARCHIVE.enumeration(in, PersonalResult.class));
    }

    private static RecapRole readRole(DataInputStream in) throws IOException {
        return new RecapRole(ARCHIVE.text(in), ARCHIVE.text(in), ARCHIVE.text(in), ARCHIVE.text(in), ARCHIVE.text(in),
            ARCHIVE.enumeration(in, Team.class), ARCHIVE.enumeration(in, RoleArchetype.class), ARCHIVE.text(in));
    }

    private static RecapArchiveRow.Contribution readContribution(DataInputStream in) throws IOException {
        long id = eventId(in);
        String presentationId = ARCHIVE.text(in);
        var kind = ARCHIVE.enumeration(in, ResultContribution.Kind.class);
        var actor = in.readBoolean() ? readIdentity(in) : null;
        return new RecapArchiveRow.Contribution(id, presentationId, kind, actor);
    }

    private static HistoricalIdentity readIdentity(DataInputStream in) throws IOException {
        return new HistoricalIdentity(uuid(in), nonNegative(in), ARCHIVE.text(in), ARCHIVE.text(in), ARCHIVE.text(in),
            ARCHIVE.enumeration(in, Team.class));
    }

    private static ResultEdge readEdge(DataInputStream in) throws IOException {
        long from = eventId(in);
        long to = eventId(in);
        if (from == to) throw new IOException("Archive edge references the same event twice");
        return new ResultEdge(from, to, ARCHIVE.enumeration(in, ResultEdge.Relationship.class));
    }

    private static RecapArchiveRow.Timeline readTimeline(DataInputStream in) throws IOException {
        long rowId = positiveId(in);
        var section = new RecapSectionId(nonNegative(in), ARCHIVE.enumeration(in, RecapSectionKind.class), in.readLong());
        if (section.occurrence() < 0) throw new IOException("Negative archive section occurrence");
        var sentence = ARCHIVE.message(in, 0);
        boolean details = in.readBoolean();
        boolean evidence = in.readBoolean();
        var nomination = in.readBoolean() ? OptionalLong.of(in.readLong()) : OptionalLong.empty();
        return new RecapArchiveRow.Timeline(rowId, section, sentence, nomination, details, evidence);
    }

    private static RecapArchiveRow.BallotVoter readVoter(DataInputStream in) throws IOException {
        long rowId = positiveId(in);
        int voterIndex = nonNegative(in);
        UUID player = uuid(in);
        var status = ARCHIVE.enumeration(in, BallotEntryStatus.class);
        boolean hasVote = in.readBoolean();
        var shown = hasVote ? ARCHIVE.enumeration(in, VoteIntent.class) : null;
        var counted = hasVote ? ARCHIVE.enumeration(in, EffectiveVoteState.class) : null;
        var voter = new BallotVoterView(player, status, shown, counted, List.of());
        return new RecapArchiveRow.BallotVoter(rowId, voterIndex, voter);
    }

    private static PublicActionView readAction(DataInputStream in) throws IOException {
        int round = in.readInt();
        long tick = in.readLong();
        UUID actorId = uuid(in);
        String presentation = ARCHIVE.text(in);
        var kind = ARCHIVE.enumeration(in, PublicActionKind.class);
        var targetKind = ARCHIVE.enumeration(in, TargetInputKind.class);
        var playerIds = readPlayerIds(in);
        String role = ARCHIVE.optionalText(in);
        var guesses = new ArrayList<PlayerRoleGuess>();
        for (int remaining = nonNegative(in); remaining > 0; remaining--) {
            guesses.add(new PlayerRoleGuess(uuid(in), ARCHIVE.text(in)));
        }
        var target = new AbilityTargetData(targetKind, playerIds, role, guesses, ARCHIVE.optionalText(in));
        return new PublicActionView(round, tick, actorId, presentation, kind, target);
    }

    private static PublicDeathAnnouncement readDeath(DataInputStream in) throws IOException {
        long sequence = in.readLong();
        int round = in.readInt();
        return new PublicDeathAnnouncement(sequence, round, readPlayerIds(in), ARCHIVE.text(in), ARCHIVE.text(in));
    }

    private static List<UUID> readPlayerIds(DataInputStream in) throws IOException {
        var players = new ArrayList<UUID>();
        for (int remaining = nonNegative(in); remaining > 0; remaining--) players.add(uuid(in));
        return players;
    }

    private static int nonNegative(DataInputStream in) throws IOException {
        int value = in.readInt();
        if (value < 0) throw new IOException("Negative archive count or index");
        return value;
    }

    private static long positiveId(DataInputStream in) throws IOException {
        long id = in.readLong();
        if (id <= 0) throw new IOException("Invalid archive row or evidence ID");
        return id;
    }

    private static long eventId(DataInputStream in) throws IOException {
        long id = in.readLong();
        if (id == 0) throw new IOException("Invalid archive event ID");
        return id;
    }
}
