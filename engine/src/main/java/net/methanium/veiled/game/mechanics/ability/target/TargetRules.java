package net.methanium.veiled.game.mechanics.ability.target;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;

import java.util.HashSet;
import java.util.List;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.GamePlayer;


public final class TargetRules {
    private TargetRules() {}

    public static final TargetRule NONE =
        (context, target) ->
            target instanceof AbilityTarget.NoTarget;

    public static final TargetRule ANY_PLAYER =
        (context, target) -> target instanceof AbilityTarget.PlayerTarget player
            && context.session().findPlayer(player.playerId()) != null;

    public static final TargetRule DEAD_PLAYER =
        (context, target) -> target instanceof AbilityTarget.PlayerTarget player
            && context.session().findPlayer(player.playerId()) != null && !context.alive(player.playerId());

    public static TargetRule otherDeadPlayer() {
        return (context, target) -> DEAD_PLAYER.valid(context, target)
            && !((AbilityTarget.PlayerTarget) target).playerId().equals(context.actor().id());
    }

    public static final TargetRule LIVING_PLAYER =
        (context, target) -> {
            if (!(target instanceof
                    AbilityTarget.PlayerTarget playerTarget)) {
                return false;
            }

            var player = context.session().findPlayer(playerTarget.playerId());
            return player != null && context.alive(playerTarget.playerId());
        };

    public static final TargetRule OTHER_LIVING_PLAYER =
        (context, target) -> {
            if (!(target instanceof
                    AbilityTarget.PlayerTarget playerTarget)) {
                return false;
            }

            return !context.actor().id()
                    .equals(playerTarget.playerId())
                && context.session().findPlayer(playerTarget.playerId()) != null
                && context.alive(playerTarget.playerId());
        };

    public static TargetRule exactlyLivingPlayers(int amount, boolean allowSelf) {
        return new PlayerListAvailabilityRule() {
            @Override
            public boolean valid(TargetValidationContext context, AbilityTarget target) {
                if (!(target instanceof AbilityTarget.PlayerListTarget list)
                        || list.players().size() != amount
                        || new HashSet<>(list.players()).size() != amount) return false;
                for (var id : list.players()) {
                    var selected = context.session().findPlayer(id);
                    if (selected == null || !context.alive(id)
                            || (!allowSelf && id.equals(context.actor().id()))) return false;
                }
                return true;
            }

            @Override
            public ExactWork<Boolean> beginLegalTargetList(TargetValidationContext context, TargetSpec spec, List<GamePlayer> seats) {
                if (spec.minimumPlayers() > amount || spec.maximumPlayers() < amount) return ExactWork.completed(false);
                if (amount == 0) return ExactWork.completed(true);
                if (!spec.life().allows(true)) return ExactWork.completed(false);

                var actor = context.actor();
                return spec.beginExcludedPlayers().then(excluded -> new ExactWork.Capture<>("Player list availability is incomplete") {
                    private final java.util.Iterator<GamePlayer> players = seats.iterator();
                    private int eligible;

                    @Override
                    protected Boolean capture(ResolutionWorkBudget budget) {
                        while (players.hasNext()) {
                            if (!budget.trySpend()) return null;
                            var id = players.next().id();
                            if (((allowSelf && spec.allowSelf()) || !id.equals(actor.id()))
                                    && !excluded.contains(id) && context.alive(id) && ++eligible == amount) {
                                return true;
                            }
                        }
                        return false;
                    }
                });
            }
        };
    }

    public static TargetRule playerRoleGuess(boolean allowSelf) {
        return (context, target) -> target instanceof AbilityTarget.PlayerRoleGuessTarget guess
            && context.session().findPlayer(guess.player()) != null
            && knownRole(context.session(), guess.roleId())
            && (allowSelf || !context.actor().id().equals(guess.player()));
    }

    public static TargetRule hunterRoleGuess() {
        return (context, target) -> {
            if (!playerRoleGuess(false).valid(context, target)) return false;
            var guess = (AbilityTarget.PlayerRoleGuessTarget) target;
            var player = context.session().findPlayer(guess.player());
            return player != null && context.alive(player.id())
                && player.effectiveTeam() != Team.BAD;
        };
    }

    public static TargetRule guessList(int minimum, int maximum) {
        return (context, target) -> {
            if (!(target instanceof AbilityTarget.GuessListTarget list)
                    || list.guesses().size() < minimum || list.guesses().size() > maximum) return false;
            return list.guesses().stream().allMatch(guess -> context.session().findPlayer(guess.player()) != null
                && knownRole(context.session(), guess.roleId()));
        };
    }

    private static boolean knownRole(net.methanium.veiled.game.session.state.GameSession session, String roleId) {
        return roleId != null && session.content().roles().containsKey(roleId);
    }
}
