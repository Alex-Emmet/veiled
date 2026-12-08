package net.methanium.veiled.game.mechanics.ability.target.search;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.PlayerRoleGuess;
import net.methanium.veiled.game.mechanics.ability.target.SeatDirection;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.TargetValidationContext;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.random.GameRandom;

public final class TargetCandidateDomain {
    public enum ListOrder { COMBINATIONS, ORDERED }

    private static final List<SeatDirection> DIRECTIONS = List.of(SeatDirection.values());

    private final TargetSpec spec;
    private final List<UUID> players;
    private final List<String> roles;
    private final List<String> texts;

    private TargetCandidateDomain(TargetSpec spec, List<UUID> players, List<String> roles, List<String> texts) {
        this.spec = spec;
        this.players = players;
        this.roles = roles;
        this.texts = List.copyOf(texts);
    }

    public static ExactWork<TargetCandidateDomain> begin(TargetValidationContext context, TargetSpec spec,
            Supplier<List<GamePlayer>> seats, ExactWork<List<String>> texts) {
        var session = context.session();
        var actor = context.actor();
        var players = switch (spec.kind()) {
            case PLAYER, PLAYER_LIST, PLAYER_DIRECTION, PLAYER_ROLE_GUESS, GUESS_LIST ->
                spec.beginExcludedPlayers().then(exclusions -> DomainSearch.filter(seats.get().iterator(), player -> {
                    var id = player.id();
                    return ExactWork.completed((spec.allowSelf() || !actor.id().equals(id)) && !exclusions.contains(id)
                        && spec.life().allows(context.alive(id)));
                }, GamePlayer::id));
            default -> ExactWork.completed(List.<UUID>of());
        };
        var roles = switch (spec.kind()) {
            case ROLE, PLAYER_ROLE_GUESS, GUESS_LIST -> DomainSearch.filter(
                session.publicRoleDomain().orderedIds().iterator(), id ->
                    ExactWork.completed(spec.allowedRoleIds() == null || spec.allowedRoleIds().contains(id)), id -> id);
            default -> ExactWork.completed(List.<String>of());
        };
        return players.then(eligiblePlayers -> roles.then(eligibleRoles ->
            texts.map(generated -> new TargetCandidateDomain(spec, eligiblePlayers, eligibleRoles, generated))));
    }

    public Iterator<? extends AbilityTarget> candidates(GameRandom random, boolean randomOrder, ListOrder order) {
        var playerOrder = randomOrder ? random.shuffled(players) : players;
        var roleOrder = randomOrder ? random.shuffled(roles) : roles;
        return switch (spec.kind()) {
            case NONE -> List.of(new AbilityTarget.NoTarget()).iterator();
            case PLAYER -> playerOrder.stream().map(AbilityTarget.PlayerTarget::new).iterator();
            case ROLE -> roleOrder.stream().map(AbilityTarget.RoleTarget::new).iterator();
            case PLAYER_ROLE_GUESS -> playerOrder.stream().flatMap(player ->
                roleOrder.stream().map(role -> new AbilityTarget.PlayerRoleGuessTarget(player, role))).iterator();
            case PLAYER_DIRECTION -> playerOrder.stream().flatMap(player -> (randomOrder
                    ? random.shuffled(DIRECTIONS) : DIRECTIONS).stream()
                .map(direction -> new AbilityTarget.PlayerDirectionTarget(player, direction))).iterator();
            case PLAYER_LIST -> playerLists(playerOrder, order, AbilityTarget.PlayerListTarget::new);
            case GUESS_LIST -> guessLists(playerOrder, roleOrder, order);
            case TEXT -> texts.stream().map(AbilityTarget.TextTarget::new).iterator();
        };
    }

    private <T> Iterator<T> playerLists(List<UUID> players, ListOrder order, Function<List<UUID>, T> target) {
        return new Iterator<>() {
            final int maximum = Math.min(spec.maximumPlayers(), players.size());
            int size = spec.minimumPlayers();
            Iterator<List<UUID>> groups = size <= maximum ? selections(players, size, order) : null;

            @Override
            public boolean hasNext() {
                if (groups != null && !groups.hasNext()) {
                    groups = size < maximum ? selections(players, ++size, order) : null;
                }
                return groups != null;
            }

            @Override
            public T next() {
                if (!hasNext()) throw new NoSuchElementException();
                return target.apply(groups.next());
            }
        };
    }

    private Iterator<AbilityTarget.GuessListTarget> guessLists(List<UUID> players, List<String> roles, ListOrder order) {
        var groups = playerLists(roles.isEmpty() ? List.of() : players, order, Function.identity());
        return new Iterator<>() {
            List<UUID> group;
            int[] choices;

            @Override
            public boolean hasNext() { return group != null || groups.hasNext(); }

            @Override
            public AbilityTarget.GuessListTarget next() {
                if (group == null) {
                    group = groups.next();
                    choices = new int[group.size()];
                }
                var guesses = new ArrayList<PlayerRoleGuess>(group.size());
                for (int index = 0; index < choices.length; index++) {
                    guesses.add(new PlayerRoleGuess(group.get(index), roles.get(choices[index])));
                }
                int index = choices.length - 1;
                while (index >= 0 && ++choices[index] == roles.size()) choices[index--] = 0;
                if (index < 0) group = null;
                return new AbilityTarget.GuessListTarget(guesses);
            }
        };
    }

    public ExactWork<AbilityTarget> beginSample(GameRandom random) {
        return switch (spec.kind()) {
            case PLAYER_LIST, GUESS_LIST -> beginSampleList(random, spec.kind() == TargetInputKind.GUESS_LIST);
            default -> ExactWork.once(() -> sampleSingle(random));
        };
    }

    private AbilityTarget sampleSingle(GameRandom random) {
        return switch (spec.kind()) {
            case NONE -> new AbilityTarget.NoTarget();
            case PLAYER -> players.isEmpty() ? null : new AbilityTarget.PlayerTarget(random.choose(players));
            case ROLE -> roles.isEmpty() ? null : new AbilityTarget.RoleTarget(random.choose(roles));
            case PLAYER_ROLE_GUESS -> players.isEmpty() || roles.isEmpty() ? null :
                new AbilityTarget.PlayerRoleGuessTarget(random.choose(players), random.choose(roles));
            case PLAYER_DIRECTION -> players.isEmpty() ? null :
                new AbilityTarget.PlayerDirectionTarget(random.choose(players), random.choose(DIRECTIONS));
            case TEXT -> texts.isEmpty() ? null : new AbilityTarget.TextTarget(random.choose(texts));
            case PLAYER_LIST, GUESS_LIST -> throw new IllegalStateException("List samples require resumable selection");
        };
    }

    private ExactWork<AbilityTarget> beginSampleList(GameRandom random, boolean guesses) {
        int maximum = guesses && roles.isEmpty() ? 0 : Math.min(spec.maximumPlayers(), players.size());
        if (maximum < spec.minimumPlayers()) return ExactWork.completed(null);
        return ExactWork.once(() -> random.betweenInclusive(spec.minimumPlayers(), maximum)).then(size -> {
            var positions = new HashMap<Integer, Integer>();
            var selected = new ArrayList<UUID>();
            var selectedGuesses = new ArrayList<PlayerRoleGuess>();
            Iterable<Integer> indexes = () -> IntStream.range(0, size).iterator();
            return ExactWork.forEach(indexes, index -> {
                int chosen = random.betweenInclusive(index, players.size() - 1);
                var player = players.get(positions.getOrDefault(chosen, chosen));
                positions.put(chosen, positions.getOrDefault(index, index));
                if (guesses) selectedGuesses.add(new PlayerRoleGuess(player, random.choose(roles)));
                else selected.add(player);
            }).map(ignored -> guesses ? new AbilityTarget.GuessListTarget(selectedGuesses)
                : new AbilityTarget.PlayerListTarget(selected));
        });
    }

    private static Iterator<List<UUID>> selections(List<UUID> players, int size, ListOrder order) {
        return order == ListOrder.COMBINATIONS ? new PlayerCombinations(players, size)
            : new OrderedPlayers(players, size);
    }

    private static final class OrderedPlayers implements Iterator<List<UUID>> {
        private final List<UUID> players;
        private final int[] indexes;
        private final BitSet used = new BitSet();
        private boolean available = true;

        OrderedPlayers(List<UUID> players, int size) {
            this.players = players;
            indexes = new int[size];
            fillSuffix(0);
        }

        @Override public boolean hasNext() { return available; }

        @Override
        public List<UUID> next() {
            if (!hasNext()) throw new NoSuchElementException();
            var group = new ArrayList<UUID>(indexes.length);
            for (int index : indexes) group.add(players.get(index));
            advance();
            return List.copyOf(group);
        }

        private void advance() {
            for (int position = indexes.length - 1; position >= 0; position--) {
                int previous = indexes[position];
                used.clear(previous);
                int next = used.nextClearBit(previous + 1);
                if (next >= players.size()) continue;
                indexes[position] = next;
                used.set(next);
                fillSuffix(position + 1);
                return;
            }
            available = false;
        }

        private void fillSuffix(int first) {
            int next = 0;
            for (int position = first; position < indexes.length; position++) {
                next = used.nextClearBit(next);
                indexes[position] = next;
                used.set(next);
            }
        }
    }
}
