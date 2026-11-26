package net.methanium.veiled.network.recap;

import java.io.*;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.*;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.role.HistoricalIdentity;
import net.methanium.veiled.presentation.recap.MatchRecapProjector.Timeline;
import net.methanium.veiled.presentation.recap.RecapPresentationRegistry;
import net.methanium.veiled.presentation.recap.model.*;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionKind;
import net.methanium.veiled.network.view.gameplay.publicview.PublicActionView;

/** Versioned value encoding. No class names, callbacks, or ledger objects cross the wire. */
public final class RecapCodec {
    private static final ValueEncoding NETWORK = ValueEncoding.NETWORK;
    private static final int MAGIC = 0x56524350;
    private RecapCodec() {}

    public static byte[] encode(MatchRecap recap) {
        return encode(recap, recap.rows().size(), sink -> {
            for (var row : recap.rows()) sink.accept(row);
        });
    }

    public static byte[] encode(MatchRecap recap, int rowCount, Timeline timeline) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(new OutputStream() {
            private int written;
            @Override public void write(int value) throws IOException {
                if (++written > RecapProtocol.LIMITS.maxTotalBytes()) throw new IOException("Recap exceeds byte limit");
                bytes.write(value);
            }
            @Override public void write(byte[] value, int offset, int length) throws IOException {
                if (length > RecapProtocol.LIMITS.maxTotalBytes() - written) throw new IOException("Recap exceeds byte limit");
                written += length; bytes.write(value, offset, length);
            }
        })) {
            out.writeInt(MAGIC); out.writeInt(RecapProtocol.SCHEMA_VERSION);
            NETWORK.metadata(out, recap);
            count(out, recap.players().size(), RecapProtocol.MAX_PLAYERS);
            for (var player : recap.players()) NETWORK.player(out, player);
            count(out, recap.roles().size(), 512);
            for (var role : recap.roles()) NETWORK.role(out, role);
            count(out, recap.settings().size(), 512);
            for (var setting : new TreeMap<>(recap.settings()).entrySet()) {
                NETWORK.setting(out, setting.getKey(), setting.getValue());
            }
            NETWORK.message(out, recap.story().title(), 0);
            count(out, recap.story().subtitles().size(), RecapProtocol.LIMITS.maxRows());
            for (var subtitle : recap.story().subtitles()) {
                NETWORK.message(out, subtitle.message(), 0);
                ids(out, subtitle.supportingFactIds());
            }
            count(out, recap.story().endingRuleIds().size(), 256);
            for (var id : recap.story().endingRuleIds()) NETWORK.text(out, id);
            count(out, recap.story().contributions().size(), RecapProtocol.LIMITS.maxRows());
            for (var contribution : recap.story().contributions()) {
                NETWORK.contribution(out, contribution);
                count(out, contribution.subjects().size(), RecapProtocol.MAX_PLAYERS);
                for (var subject : contribution.subjects()) NETWORK.identity(out, subject);
                ids(out, contribution.evidenceFactIds());
            }
            count(out, recap.story().edges().size(), RecapProtocol.LIMITS.maxListEntries());
            for (var edge : recap.story().edges()) NETWORK.edge(out, edge);
            var plan = recap.story().titlePlan(); out.writeBoolean(plan != null);
            if (plan != null) {
                NETWORK.text(out, plan.templateId()); ids(out, plan.orderedContributionIds());
                count(out, plan.selectedEndingRuleIds().size(), 256);
                for (var ending : plan.selectedEndingRuleIds()) NETWORK.text(out, ending);
                ids(out, plan.supportingFactIds());
            }
            count(out, rowCount, RecapProtocol.LIMITS.maxRows());
            timeline.write(row -> {
                NETWORK.timeline(out, row);
                NETWORK.messages(out, row.details(), 0); out.writeBoolean(row.ballot().isPresent());
                if (row.ballot().isPresent()) {
                    var ballot = row.ballot().orElseThrow(); out.writeLong(ballot.nominationId());
                    count(out, ballot.voters().size(), RecapProtocol.MAX_PLAYERS);
                    for (var voter : ballot.voters()) {
                        NETWORK.voter(out, voter);
                        NETWORK.messages(out, voter.reasons(), 0);
                    }
                }
                ids(out, row.supportingFactIds());
            });
            publicHistory(out, recap.publicHistory());
        } catch (IOException failure) { throw new IllegalArgumentException("Cannot encode recap", failure); }
        return bytes.toByteArray();
    }

    public static MatchRecap decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > RecapProtocol.LIMITS.maxTotalBytes())
            throw new IllegalArgumentException("Invalid recap length");
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != MAGIC || in.readInt() != RecapProtocol.SCHEMA_VERSION)
                throw new IllegalArgumentException("Unsupported recap schema");
            UUID matchId = uuid(in); long revision = in.readLong(); RecapProtocol.revision(revision);
            var bounds = new RecapBounds(in.readLong(), in.readLong());
            Team team = enumeration(in, Team.values()); boolean aborted = in.readBoolean();
            List<RecapPlayer> players = new ArrayList<>(); Set<UUID> playerIds = new HashSet<>();
            for (int n = count(in, RecapProtocol.MAX_PLAYERS); n > 0; n--) {
                var player = new RecapPlayer(uuid(in), text(in), in.readInt(), text(in), text(in),
                    enumeration(in, Team.values()), in.readBoolean(), enumeration(in, PersonalResult.values()));
                if (!playerIds.add(player.id())) throw new IllegalArgumentException("Duplicate recap player");
                players.add(player);
            }
            List<RecapRole> roles = new ArrayList<>(); Set<String> roleIds = new HashSet<>();
            for (int n = count(in, 512); n > 0; n--) {
                var role = new RecapRole(text(in), text(in), text(in), text(in), text(in), enumeration(in, Team.values()),
                    enumeration(in, net.methanium.veiled.game.content.role.definition.RoleArchetype.values()), text(in));
                if (!roleIds.add(role.id())) throw new IllegalArgumentException("Duplicate recap role");
                roles.add(role);
            }
            Map<String, String> settings = new LinkedHashMap<>();
            for (int n = count(in, 512); n > 0; n--) {
                if (settings.put(text(in), text(in)) != null) throw new IllegalArgumentException("Duplicate recap setting");
            }
            var title = message(in, 0); List<RecapSubtitle> subtitles = new ArrayList<>();
            for (int n = count(in, RecapProtocol.LIMITS.maxRows()); n > 0; n--)
                subtitles.add(new RecapSubtitle(message(in, 0), ids(in, bounds.historyThroughFactId())));
            List<String> endings = new ArrayList<>();
            for (int n = count(in, 256); n > 0; n--) endings.add(text(in));
            List<ResultContribution> contributions = new ArrayList<>(); Set<Long> events = new HashSet<>();
            for (int n = count(in, RecapProtocol.LIMITS.maxRows()); n > 0; n--) {
                long id = in.readLong();
                if (id == 0 || !events.add(id)) throw new IllegalArgumentException("Invalid result contribution ID");
                String presentation = text(in); var kind = enumeration(in, ResultContribution.Kind.values());
                var actor = in.readBoolean() ? identity(in) : null;
                List<HistoricalIdentity> subjects = new ArrayList<>();
                for (int s = count(in, RecapProtocol.MAX_PLAYERS); s > 0; s--) subjects.add(identity(in));
                contributions.add(new ResultContribution(id, presentation, kind, actor, subjects, ids(in, bounds.historyThroughFactId())));
            }
            List<ResultEdge> edges = new ArrayList<>();
            for (int n = count(in, RecapProtocol.LIMITS.maxListEntries()); n > 0; n--) {
                var edge = new ResultEdge(in.readLong(), in.readLong(), enumeration(in, ResultEdge.Relationship.values()));
                if (!events.contains(edge.fromEvent()) || !events.contains(edge.toEvent()) || edge.fromEvent() == edge.toEvent())
                    throw new IllegalArgumentException("Invalid result relationship");
                edges.add(edge);
            }
            VictoryTitlePlan plan = null;
            if (in.readBoolean()) {
                String template = text(in); List<Long> order = new ArrayList<>();
                for (int n = count(in, RecapProtocol.LIMITS.maxListEntries()); n > 0; n--) {
                    long id = in.readLong(); if (!events.contains(id)) throw new IllegalArgumentException("Invalid title contribution");
                    order.add(id);
                }
                List<String> selected = new ArrayList<>();
                for (int n = count(in, 256); n > 0; n--) selected.add(text(in));
                if (!selected.equals(endings)) throw new IllegalArgumentException("Inconsistent selected endings");
                plan = new VictoryTitlePlan(template, order, selected, ids(in, bounds.historyThroughFactId()));
            }
            List<RecapRow> rows = new ArrayList<>(); Set<Long> rowIds = new HashSet<>();
            for (int n = count(in, RecapProtocol.LIMITS.maxRows()); n > 0; n--) {
                long rowId = in.readLong();
                if (rowId <= 0 || !rowIds.add(rowId)) throw new IllegalArgumentException("Invalid recap row ID");
                var section = new RecapSectionId(in.readInt(), enumeration(in, RecapSectionKind.values()), in.readLong());
                if (section.round() < 0 || section.occurrence() < 0) throw new IllegalArgumentException("Invalid recap section");
                var sentence = message(in, 0); var details = messages(in, 0);
                Optional<BallotTooltipView> ballot = Optional.empty();
                if (in.readBoolean()) {
                    long nominationId = in.readLong(); List<BallotVoterView> voters = new ArrayList<>();
                    Set<UUID> voterIds = new HashSet<>();
                    for (int v = count(in, RecapProtocol.MAX_PLAYERS); v > 0; v--) {
                        UUID id = uuid(in); var status = enumeration(in, BallotEntryStatus.values());
                        boolean locked = in.readBoolean();
                        var voter = new BallotVoterView(id, status, locked ? enumeration(in, VoteIntent.values()) : null,
                            locked ? enumeration(in, EffectiveVoteState.values()) : null, messages(in, 0));
                        if (!voterIds.add(id)) throw new IllegalArgumentException("Duplicate ballot voter");
                        voters.add(voter);
                    }
                    ballot = Optional.of(new BallotTooltipView(nominationId, voters));
                }
                rows.add(new RecapRow(rowId, section, sentence, details, ballot, ids(in, bounds.historyThroughFactId())));
            }
            var history = publicHistory(in);
            if (in.available() != 0) throw new IllegalArgumentException("Trailing recap bytes");
            return new MatchRecap(matchId, revision, bounds, team, aborted, players,
                new VictoryStory(title, subtitles, endings, contributions, edges, plan), rows, roles, settings, history);
        } catch (IOException failure) { throw new IllegalArgumentException("Malformed recap", failure); }
    }

    private static void publicHistory(DataOutputStream out, FinalPublicHistory history) throws IOException {
        count(out, history.actions().size(), RecapProtocol.LIMITS.maxRows());
        for (var action : history.actions()) NETWORK.action(out, action);
        count(out, history.declarations().size(), RecapProtocol.LIMITS.maxRows());
        for (var declaration : history.declarations()) NETWORK.declaration(out, declaration);
        count(out, history.deathAnnouncements().size(), RecapProtocol.LIMITS.maxRows());
        for (var announcement : history.deathAnnouncements()) NETWORK.deathAnnouncement(out, announcement);
    }

    private static FinalPublicHistory publicHistory(DataInputStream in) throws IOException {
        var actions = new ArrayList<PublicActionView>();
        for (int i = count(in, RecapProtocol.LIMITS.maxRows()); i > 0; i--) {
            int round = in.readInt();
            long tick = in.readLong();
            UUID actor = uuid(in);
            String presentation = text(in);
            var kind = enumeration(in, PublicActionKind.values());
            var targetKind = enumeration(in, TargetInputKind.values());
            var players = new ArrayList<UUID>();
            for (int count = count(in, RecapProtocol.MAX_PLAYERS); count > 0; count--) players.add(uuid(in));
            String role = optionalText(in);
            var guesses = new ArrayList<PlayerRoleGuess>();
            for (int count = count(in, RecapProtocol.MAX_PLAYERS); count > 0; count--) {
                guesses.add(new PlayerRoleGuess(uuid(in), text(in)));
            }
            var target = new AbilityTargetData(targetKind, players, role, guesses, optionalText(in));
            actions.add(new PublicActionView(round, tick, actor, presentation, kind, target));
        }
        var declarations = new ArrayList<PublicDeclaration>();
        for (int i = count(in, RecapProtocol.LIMITS.maxRows()); i > 0; i--) {
            declarations.add(new PublicDeclaration(in.readLong(), in.readInt(), text(in), text(in), text(in)));
        }
        var announcements = new ArrayList<PublicDeathAnnouncement>();
        for (int i = count(in, RecapProtocol.LIMITS.maxRows()); i > 0; i--) {
            announcements.add(deathAnnouncement(in));
        }
        return new FinalPublicHistory(actions, declarations, announcements);
    }

    private static PublicDeathAnnouncement deathAnnouncement(DataInputStream in) throws IOException {
        long sequence = in.readLong();
        int round = in.readInt();
        var players = new ArrayList<UUID>();
        for (int remaining = count(in, RecapProtocol.MAX_PLAYERS); remaining > 0; remaining--) players.add(uuid(in));
        return new PublicDeathAnnouncement(sequence, round, players, text(in), text(in));
    }

    private static String optionalText(DataInputStream in) throws IOException {
        return in.readBoolean() ? text(in) : null;
    }

    private static RecapMessage message(DataInputStream in, int depth) throws IOException {
        return ValueEncoding.NETWORK.message(in, depth);
    }

    private static List<RecapMessage> messages(DataInputStream in, int depth) throws IOException {
        return ValueEncoding.NETWORK.messages(in, depth);
    }

    private static void ids(DataOutputStream out, List<Long> values) throws IOException {
        count(out, values.size(), RecapProtocol.LIMITS.maxListEntries());
        for (long id : values) out.writeLong(id);
    }
    private static List<Long> ids(DataInputStream in, long maximum) throws IOException {
        List<Long> result = new ArrayList<>();
        for (int n = count(in, RecapProtocol.LIMITS.maxListEntries()); n > 0; n--) {
            long id = in.readLong(); if (id <= 0 || id > maximum) throw new IllegalArgumentException("Invalid evidence ID");
            result.add(id);
        }
        return List.copyOf(result);
    }
    private static String text(DataInputStream in) throws IOException {
        int length = count(in, RecapProtocol.MAX_STRING_BYTES);
        if (length > in.available()) throw new EOFException();
        return utf8(in.readNBytes(length));
    }

    private static String utf8(byte[] bytes) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }

    private static void uuid(DataOutputStream out, UUID value) throws IOException {
        out.writeLong(value.getMostSignificantBits());
        out.writeLong(value.getLeastSignificantBits());
    }
    static UUID uuid(DataInputStream in) throws IOException { return new UUID(in.readLong(), in.readLong()); }
    private static HistoricalIdentity identity(DataInputStream in) throws IOException {
        var identity = new HistoricalIdentity(uuid(in), in.readInt(), text(in), text(in), text(in), enumeration(in, Team.values()));
        if (identity.roleGeneration() < 0) throw new IllegalArgumentException("Invalid historical generation");
        return identity;
    }
    private static <T> T enumeration(DataInputStream in, T[] values) throws IOException {
        int index = in.readUnsignedByte(); if (index >= values.length) throw new IllegalArgumentException("Invalid recap enum"); return values[index];
    }
    private static void count(DataOutputStream out, int value, int maximum) throws IOException { checkedCount(value, maximum); out.writeInt(value); }
    private static int count(DataInputStream in, int maximum) throws IOException { int value = in.readInt(); checkedCount(value, maximum); return value; }
    private static void checkedCount(int value, int maximum) {
        if (value < 0 || value > maximum) throw new IllegalArgumentException("Invalid recap count");
    }
    private static void depth(int depth) {
        if (depth > RecapProtocol.LIMITS.maxTextDepth()) throw new IllegalArgumentException("Recap text nesting exceeds limit");
    }

    enum ValueEncoding {
        NETWORK,
        ARCHIVE;

        void metadata(DataOutputStream out, MatchRecap recap) throws IOException {
            uuid(out, recap.matchId());
            out.writeLong(recap.revision());
            out.writeLong(recap.bounds().outcomeEvaluatedAfterFactId());
            out.writeLong(recap.bounds().historyThroughFactId());
            enumeration(out, recap.winningTeam());
            out.writeBoolean(recap.aborted());
        }

        void player(DataOutputStream out, RecapPlayer player) throws IOException {
            uuid(out, player.id());
            text(out, player.name());
            out.writeInt(player.seat());
            text(out, player.startingRoleId());
            text(out, player.finalRoleId());
            enumeration(out, player.finalTeam());
            out.writeBoolean(player.alive());
            enumeration(out, player.result());
        }

        void role(DataOutputStream out, RecapRole role) throws IOException {
            text(out, role.id());
            text(out, role.nameKey());
            text(out, role.timingKey());
            text(out, role.descriptionKey());
            text(out, role.afterDeathKey());
            enumeration(out, role.defaultTeam());
            enumeration(out, role.archetype());
            text(out, role.displayArchetype());
        }

        void setting(DataOutputStream out, String key, String value) throws IOException {
            text(out, key);
            text(out, value);
        }

        void contribution(DataOutputStream out, ResultContribution contribution) throws IOException {
            out.writeLong(contribution.eventId());
            text(out, contribution.presentationId());
            enumeration(out, contribution.kind());
            out.writeBoolean(contribution.actor() != null);
            if (contribution.actor() != null) identity(out, contribution.actor());
        }

        void edge(DataOutputStream out, ResultEdge edge) throws IOException {
            out.writeLong(edge.fromEvent());
            out.writeLong(edge.toEvent());
            enumeration(out, edge.relationship());
        }

        void timeline(DataOutputStream out, RecapRow row) throws IOException {
            out.writeLong(row.rowId());
            out.writeInt(row.section().round());
            enumeration(out, row.section().kind());
            out.writeLong(row.section().occurrence());
            message(out, row.sentence(), 0);
        }

        void voter(DataOutputStream out, BallotVoterView voter) throws IOException {
            uuid(out, voter.player());
            enumeration(out, voter.status());
            out.writeBoolean(voter.shown() != null);
            if (voter.shown() != null) {
                enumeration(out, voter.shown());
                enumeration(out, voter.counted());
            }
        }

        void action(DataOutputStream out, PublicActionView action) throws IOException {
            out.writeInt(action.round());
            out.writeLong(action.tick());
            uuid(out, action.actorId());
            text(out, action.presentationId());
            enumeration(out, action.kind());
            var target = action.target();
            enumeration(out, target.kind());
            listSize(out, target.players().size(), RecapProtocol.MAX_PLAYERS);
            for (var player : target.players()) uuid(out, player);
            optionalText(out, target.roleId());
            listSize(out, target.guesses().size(), RecapProtocol.MAX_PLAYERS);
            for (var guess : target.guesses()) {
                uuid(out, guess.player());
                text(out, guess.roleId());
            }
            optionalText(out, target.text());
        }

        void declaration(DataOutputStream out, PublicDeclaration declaration) throws IOException {
            out.writeLong(declaration.sequence());
            out.writeInt(declaration.round());
            text(out, declaration.titleTranslationKey());
            text(out, declaration.subtitleTranslationKey());
            text(out, declaration.argument());
        }

        void deathAnnouncement(DataOutputStream out, PublicDeathAnnouncement announcement) throws IOException {
            out.writeLong(announcement.sequence());
            out.writeInt(announcement.round());
            listSize(out, announcement.players().size(), RecapProtocol.MAX_PLAYERS);
            for (var player : announcement.players()) uuid(out, player);
            text(out, announcement.titleTranslationKey());
            text(out, announcement.argument());
        }

        void message(DataOutputStream out, RecapMessage value, int depth) throws IOException {
            depth(depth);
            if (this == NETWORK && depth == 0) RecapPresentationRegistry.validate(value);
            text(out, value.key());
            listSize(out, value.arguments().size(), 32);
            for (var arg : value.arguments()) {
                switch (arg) {
                    case RecapMessage.Player player -> {
                        out.writeByte(0);
                        uuid(out, player.id());
                    }
                    case RecapMessage.Role role -> {
                        out.writeByte(1);
                        text(out, role.id());
                    }
                    case RecapMessage.Text literal -> {
                        out.writeByte(2);
                        text(out, literal.value());
                    }
                    case RecapMessage.Number number -> {
                        out.writeByte(3);
                        out.writeLong(number.value());
                    }
                    case RecapMessage.Nested nested -> {
                        out.writeByte(4);
                        message(out, nested.value(), depth + 1);
                    }
                    case RecapMessage.Sequence sequence -> {
                        out.writeByte(5);
                        messages(out, sequence.values(), depth + 1);
                    }
                    case RecapMessage.TeamRef team -> {
                        out.writeByte(6);
                        enumeration(out, team.value());
                    }
                    case RecapMessage.ArchetypeRef archetype -> {
                        out.writeByte(7);
                        enumeration(out, archetype.value());
                    }
                    case RecapMessage.TermRef term -> {
                        out.writeByte(8);
                        text(out, term.id());
                    }
                }
            }
        }

        RecapMessage message(DataInputStream in, int depth) throws IOException {
            depth(depth);
            String key = text(in);
            var args = new ArrayList<RecapMessage.Argument>();
            for (int n = listSize(in, 32); n > 0; n--) {
                args.add(switch (in.readUnsignedByte()) {
                    case 0 -> new RecapMessage.Player(uuid(in));
                    case 1 -> new RecapMessage.Role(text(in));
                    case 2 -> new RecapMessage.Text(text(in));
                    case 3 -> new RecapMessage.Number(in.readLong());
                    case 4 -> new RecapMessage.Nested(message(in, depth + 1));
                    case 5 -> new RecapMessage.Sequence(messages(in, depth + 1));
                    case 6 -> new RecapMessage.TeamRef(enumeration(in, Team.class));
                    case 7 -> new RecapMessage.ArchetypeRef(enumeration(in, RoleArchetype.class));
                    case 8 -> new RecapMessage.TermRef(text(in));
                    default -> throw new IllegalArgumentException("Unknown recap argument");
                });
            }
            var message = new RecapMessage(key, args);
            if (this == NETWORK && depth == 0) RecapPresentationRegistry.validate(message);
            return message;
        }

        private List<RecapMessage> messages(DataInputStream in, int depth) throws IOException {
            var result = new ArrayList<RecapMessage>();
            for (int n = listSize(in, RecapProtocol.LIMITS.maxListEntries()); n > 0; n--) {
                result.add(message(in, depth));
            }
            return List.copyOf(result);
        }

        private void messages(DataOutputStream out, List<RecapMessage> values, int depth) throws IOException {
            listSize(out, values.size(), RecapProtocol.LIMITS.maxListEntries());
            for (var value : values) message(out, value, depth);
        }

        void identity(DataOutputStream out, HistoricalIdentity identity) throws IOException {
            uuid(out, identity.player());
            out.writeInt(identity.roleGeneration());
            text(out, identity.actualRoleId());
            text(out, identity.functionalRoleId());
            text(out, identity.apparentRoleId());
            enumeration(out, identity.effectiveTeam());
        }

        void text(DataOutputStream out, String value) throws IOException {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            listSize(out, bytes.length, RecapProtocol.MAX_STRING_BYTES);
            out.write(bytes);
        }

        String text(DataInputStream in) throws IOException {
            if (this == NETWORK) return RecapCodec.text(in);

            int length = listSize(in, Integer.MAX_VALUE);
            byte[] bytes = in.readNBytes(length);
            if (bytes.length != length) throw new EOFException();
            return utf8(bytes);
        }

        String optionalText(DataInputStream in) throws IOException {
            return in.readBoolean() ? text(in) : null;
        }

        <E extends Enum<E>> E enumeration(DataInputStream in, Class<E> type) throws IOException {
            return this == NETWORK ? RecapCodec.enumeration(in, type.getEnumConstants()) : Enum.valueOf(type, text(in));
        }

        int listSize(DataInputStream in, int networkMaximum) throws IOException {
            return count(in, this == NETWORK ? networkMaximum : Integer.MAX_VALUE);
        }

        private void optionalText(DataOutputStream out, String value) throws IOException {
            out.writeBoolean(value != null);
            if (value != null) text(out, value);
        }

        private void enumeration(DataOutputStream out, Enum<?> value) throws IOException {
            if (this == NETWORK) {
                out.writeByte(value.ordinal());
            } else {
                text(out, value.name());
            }
        }

        private void listSize(DataOutputStream out, int value, int networkMaximum) throws IOException {
            if (this == NETWORK) checkedCount(value, networkMaximum);
            out.writeInt(value);
        }
    }
}
