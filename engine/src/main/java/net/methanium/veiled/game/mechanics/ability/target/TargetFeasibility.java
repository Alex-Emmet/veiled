package net.methanium.veiled.game.mechanics.ability.target;

import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Supplier;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public final class TargetFeasibility {
    public enum State { YES, NO, PENDING }

    private final GameSession session;
    private final GamePlayer actor;
    private final AbilityInstance ability;
    private final TargetSpec spec;
    private TargetSearchInputs inputs;
    private ExactWork<Boolean> search;
    private State state = State.PENDING;
    private boolean cancelled;

    private TargetFeasibility(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        this.session = session;
        this.actor = actor;
        this.ability = ability;
        this.spec = spec;
    }

    public State state() { return state; }

    public State advance(ResolutionWorkBudget budget) {
        if (cancelled) throw new IllegalStateException("Cancelled target feasibility search");
        if (inputs == null || !inputs.matches(session)) {
            if (search != null) search.cancel();
            inputs = new TargetSearchInputs(session);
            search = beginSearch();
            state = State.PENDING;
        }
        if (state == State.PENDING && search.advance(budget)) {
            state = search.completedValue() ? State.YES : State.NO;
        }
        return state;
    }

    public void cancel() {
        cancelled = true;
        if (search != null) search.cancel();
    }

    static TargetFeasibility begin(GameSession session, GamePlayer actor, AbilityInstance ability, TargetSpec spec) {
        return new TargetFeasibility(session, actor, ability, spec);
    }

    private ExactWork<Boolean> beginSearch() {
        // Text is supplied by the player and has no finite feasibility domain.
        if (spec.kind() == TargetInputKind.TEXT) return ExactWork.completed(true);

        var context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        var rule = ability.definition().targetRule();
        if (spec.kind() == TargetInputKind.PLAYER_LIST && rule instanceof PlayerListAvailabilityRule listRule) {
            return listRule.beginLegalTargetList(context, spec, inputs.seats());
        }

        // Generated candidates satisfy the captured target spec before the ability-specific check.
        return beginCandidates(context, spec, false, inputs::seats).then(candidates ->
            DomainSearch.any(candidates, candidate ->
                ExactWork.completed(rule.valid(context, candidate))));
    }

    public static Iterator<? extends AbilityTarget> candidates(GameSession session, GamePlayer actor,
            AbilityInstance ability, TargetSpec spec, boolean randomOrder) {
        var context = new TargetValidationContext(session, actor, ability, spec.lifeView());
        return beginCandidates(context, spec, randomOrder, session::playersBySeat).finishBlocking();
    }

    private static ExactWork<Iterator<? extends AbilityTarget>> beginCandidates(TargetValidationContext context,
            TargetSpec spec, boolean randomOrder, Supplier<List<GamePlayer>> seats) {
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
        return players.then(eligiblePlayers -> roles.map(eligibleRoles ->
            orderedCandidates(session, spec, randomOrder, eligiblePlayers, eligibleRoles)));
    }

    private static Iterator<? extends AbilityTarget> orderedCandidates(GameSession session, TargetSpec spec, boolean randomOrder,
            List<UUID> players, List<String> roles) {
        var playerOrder = randomOrder ? session.random().shuffled(players) : players;
        var roleOrder = randomOrder ? session.random().shuffled(roles) : roles;
        return switch (spec.kind()) {
            case NONE -> List.of(new AbilityTarget.NoTarget()).iterator();
            case PLAYER -> playerOrder.stream().map(AbilityTarget.PlayerTarget::new).iterator();
            case ROLE -> roleOrder.stream().map(AbilityTarget.RoleTarget::new).iterator();
            case PLAYER_ROLE_GUESS -> playerOrder.stream().flatMap(player ->
                roleOrder.stream().map(role -> new AbilityTarget.PlayerRoleGuessTarget(player, role))).iterator();
            case PLAYER_DIRECTION -> playerOrder.stream().flatMap(player -> (randomOrder
                    ? session.random().shuffled(List.of(SeatDirection.values())) : List.of(SeatDirection.values())).stream()
                .map(direction -> new AbilityTarget.PlayerDirectionTarget(player, direction))).iterator();
            case PLAYER_LIST -> playerLists(playerOrder, spec, AbilityTarget.PlayerListTarget::new);
            case GUESS_LIST -> guessLists(playerOrder, roleOrder, spec);
            case TEXT -> java.util.Collections.emptyIterator();
        };
    }

    private static <T> Iterator<T> playerLists(List<UUID> players, TargetSpec spec,
            java.util.function.Function<List<UUID>, T> target) {
        return new Iterator<>() {
            final int maximum = Math.min(spec.maximumPlayers(), players.size());
            int size = spec.minimumPlayers();
            PlayerCombinations combinations = size <= maximum ? new PlayerCombinations(players, size) : null;

            @Override
            public boolean hasNext() {
                if (combinations != null && !combinations.hasNext()) {
                    combinations = size < maximum ? new PlayerCombinations(players, ++size) : null;
                }
                return combinations != null;
            }

            @Override
            public T next() {
                if (!hasNext()) throw new NoSuchElementException();
                return target.apply(combinations.next());
            }
        };
    }

    private static Iterator<AbilityTarget.GuessListTarget> guessLists(List<UUID> players, List<String> roles, TargetSpec spec) {
        var groups = playerLists(roles.isEmpty() ? List.of() : players, spec, java.util.function.Function.identity());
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
                var guesses = new java.util.ArrayList<PlayerRoleGuess>(group.size());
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
}
