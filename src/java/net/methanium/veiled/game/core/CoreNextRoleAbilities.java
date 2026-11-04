package net.methanium.veiled.game.core;

import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import net.methanium.veiled.game.ability.AbilityAvailability;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionVisibility;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.DysfunctionPolicy;
import net.methanium.veiled.game.ability.EventRules;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.TargetExclusion;
import net.methanium.veiled.game.ability.TargetInputKind;
import net.methanium.veiled.game.ability.TargetSpec;
import net.methanium.veiled.game.ability.TargetSpecContext;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.LethalPolicy;
import net.methanium.veiled.game.action.MatchMemoryEffect;
import net.methanium.veiled.game.action.PlayerNoticeEffect;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.config.role.CoreRoleRuleSettings;

public final class CoreNextRoleAbilities {
    private CoreNextRoleAbilities() {}

    public static void initialize() {
        registerHitman();
        registerHunter();
        registerDevourer();
        registerScythe();
        registerPlaguebearer();
        registerHeretic();
        registerProvocateur();
        registerTurncoat();
        registerProsecutor();
        registerHitmanProgress();
        registerPlagueSpread();
        registerMartyr();
        registerDemagogue();
    }

    private static void registerHitman() {
        AbilityBuilders.requiredNightAction("hitman_kill", TargetRules.LIVING_PLAYER,
            TargetSpec.player(true, false), AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL,
            (context, intent, effects) -> {
                effects.lethal(new LethalAttempt(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), "hitman_kill",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }

    private static void registerHunter() {
        AbilityBuilders.requiredNightAction("hunter_guess", TargetRules.hunterRoleGuess(),
            new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false),
            CoreNextRoleAbilities::hunterTargetSpec,
            AbilityAvailability.NOT_FIRST_NIGHT, 1, UseResetPolicy.EACH_NIGHT,
            ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, effects) -> {
                var guess = (AbilityTarget.PlayerRoleGuessTarget) intent.target();
                boolean correct = context.registration().resolve(guess.player()).roleId().equals(guess.roleId());
                if (context.session().statuses().hasFlag(context.player(intent.actorId()),
                        net.methanium.veiled.game.status.StatusFlag.POISONED)) {
                    correct = context.session().random().chance(0.5);
                }
                if (!correct) return true;
                int count = context.session().memory().getOrDefault(CoreMemoryKeys.HUNTER_TROPHIES, 0);
                effects.matchMemory(new net.methanium.veiled.game.action.MatchMemoryEffect<>(
                    CoreMemoryKeys.HUNTER_TROPHIES, count + 1));
                effects.lethal(new LethalAttempt(intent.actorId(), guess.player(), "hunter_guess",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }

    private static void registerDevourer() {
        AbilityBuilders.requiredNightAction("devourer_devour", (context, target) ->
                TargetRules.LIVING_PLAYER.valid(context, target)
                    && sessionCanDevour(context.session(), context.actor().id(), target),
            TargetSpec.player(true, false), CoreNextRoleAbilities::devourerTargetSpec,
            AbilityAvailability.NOT_FIRST_NIGHT, 1,
            UseResetPolicy.EACH_NIGHT, ResolutionStep.INFORMATION_MODIFIERS,
            (context, intent, effects) -> {
                effects.status(new StatusApplication(intent.actorId(),
                    ((AbilityTarget.PlayerTarget) intent.target()).playerId(), CoreStatuses.DEVOURED, 0,
                    new net.methanium.veiled.game.status.StatusLifetime.SourceDeath()));
                return true;
            });
    }

    private static void registerScythe() {
        AbilityBuilders.requiredNightAction("scythe_anchor", (context, target) ->
                target instanceof AbilityTarget.PlayerDirectionTarget selected
                    && TargetRules.LIVING_PLAYER.valid(context, new AbilityTarget.PlayerTarget(selected.playerId())),
            new TargetSpec(TargetInputKind.PLAYER_DIRECTION, 1, 1, true, false),
            context -> context.actor().role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).isEmpty(),
            1, UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, effects) -> {
                var selection = (AbilityTarget.PlayerDirectionTarget) intent.target();
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.SCYTHE_ROUTE,
                    new ScytheRoute(selection.playerId(), selection.direction())));
                effects.lethal(new LethalAttempt(intent.actorId(), selection.playerId(), "scythe_attack",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
        AbilityBuilders.nightlyEvent("scythe_step", net.methanium.veiled.game.ability.EventRules.ANY,
            ResolutionStep.PROTECTION_AND_LETHAL, net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            context -> context.actor().role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).isPresent()
                && context.session().round() > 0,
            (context, intent, effects) -> {
                var route = context.player(intent.actorId()).role().memory().get(CoreMemoryKeys.SCYTHE_ROUTE).orElseThrow();
                var cursor = context.session().player(route.cursor());
                var target = route.direction() == net.methanium.veiled.game.ability.SeatDirection.CLOCKWISE
                    ? context.session().seats().nextAlive(cursor) : context.session().seats().previousAlive(cursor);
                if (target.id().equals(intent.actorId())) return true;
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.SCYTHE_ROUTE,
                    new ScytheRoute(target.id(), route.direction())));
                effects.lethal(new LethalAttempt(intent.actorId(), target.id(), "scythe_attack",
                    AttackKind.DEMON_NIGHT_KILL, LethalPolicy.NORMAL));
                return true;
            });
    }

    private static void registerPlaguebearer() {
        AbilityBuilders.requiredNightAction("plaguebearer_infect", (context, target) -> {
                    if (!TargetRules.LIVING_PLAYER.valid(context, target)) return false;
                    if (!(target instanceof AbilityTarget.PlayerTarget selected)) return false;
                    var player = context.session().player(selected.playerId());
                    return !PlagueInfection.infectedBy(context.session(), player, context.actor().id());
                },
            TargetSpec.player(true, false), CoreNextRoleAbilities::plaguebearerTargetSpec,
            CoreNextRoleParameters::infectionNight, 1,
            UseResetPolicy.EACH_NIGHT, ResolutionStep.PROTECTION_AND_LETHAL, (context, intent, effects) -> {
                var target = context.session().player(((AbilityTarget.PlayerTarget) intent.target()).playerId());
                PlagueInfection.apply(effects, intent.actorId(), target);
                return true;
            });
    }

    private static void registerHeretic() {
        AbilityBuilders.dayAction("heretic_name_role", (context, target) -> target instanceof AbilityTarget.RoleTarget role
                && context.session().possibleRoleIds().contains(role.roleId())
                && context.session().content().role(role.roleId()).team() != net.methanium.veiled.game.role.Team.BAD,
            new TargetSpec(TargetInputKind.ROLE, 0, 0, false, false), AbilityAvailability.ALWAYS,
            1, UseResetPolicy.NEVER, ActionVisibility.PUBLIC, (context, intent, effects) -> {
                effects.executionRegistrationWin(new net.methanium.veiled.game.action.ExecutionRegistrationWinCommitment(
                    ((AbilityTarget.RoleTarget) intent.target()).roleId(),
                    net.methanium.veiled.game.role.Team.BAD,
                    net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE,
                    "heretic_execution", "win.veiled.heretic_execution",
                    net.methanium.veiled.game.effect.CommittedEffectExpiry.OWNER_DEATH));
                effects.publicNotice(new net.methanium.veiled.game.action.PublicNoticeEffect(
                    "splash.veiled.heretic.title", "splash.veiled.heretic.subtitle",
                    "role.veiled." + ((AbilityTarget.RoleTarget) intent.target()).roleId() + ".name"));
                return true;
            });
    }

    private static void registerProsecutorInfo() {
        AbilityBuilders.startInfo("prosecutor_target", (context, intent, effects) -> {
            UUID target = context.session().memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).orElseThrow();
            effects.observe(net.methanium.veiled.game.action.ObservationRequest.fixed(intent.actorId(),
                net.methanium.veiled.game.information.InformationSubject.none(),
                net.methanium.veiled.game.information.ObservationType.CUSTOM,
                net.methanium.veiled.game.information.InformationValue.player(target),
                net.methanium.veiled.game.information.InformationRecipientPolicy.ALIVE_ONLY));
            return true;
        });
    }

    private static void registerProvocateur() {
        AbilityBuilders.eventTrigger("provocateur_registration_report", AbilityTrigger.ON_MORNING,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.event.GameEvent.MorningStarted morning
                && owner.alive() && !qualifyingProvocateurNominations(session, owner.id(), morning.round() - 1).isEmpty(),
            TargetRules.NONE, TargetSpec.none(), net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            net.methanium.veiled.game.ability.TriggerInteraction.AUTOMATIC,
            net.methanium.veiled.game.ability.PromptVisibility.PRIVATE,
            net.methanium.veiled.game.ability.DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                int reportRound = context.session().round() - 1;
                for (var report : provocateurYesVoters(
                        context.session(), intent.actorId(), reportRound,
                        qualifyingProvocateurNominations(context.session(), intent.actorId(), reportRound))) {
                    effects.observe(net.methanium.veiled.game.action.ObservationRequest.modifiable(intent.actorId(),
                        net.methanium.veiled.game.information.InformationSubject.of(report.voterId()),
                        net.methanium.veiled.game.information.ObservationType.PLAYER_ROLE,
                        net.methanium.veiled.game.information.InformationValue.role(report.registration().roleId()),
                        net.methanium.veiled.game.information.InformationRecipientPolicy.ALIVE_ONLY,
                        roleInformationDomain()));
                }
                return true;
            });
        AbilityBuilders.eventTrigger("provocateur_copy_report", AbilityTrigger.ON_MORNING,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.event.GameEvent.MorningStarted morning
                && owner.alive() && session.matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.PROVOCATEUR_COPIES_NIGHT_INFORMATION)
                && !qualifyingProvocateurNominations(session, owner.id(), morning.round() - 1).isEmpty(),
            TargetRules.NONE, TargetSpec.none(), net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            net.methanium.veiled.game.ability.TriggerInteraction.AUTOMATIC,
            net.methanium.veiled.game.ability.PromptVisibility.PRIVATE,
            net.methanium.veiled.game.ability.DysfunctionPolicy.UNRELIABLE_INFORMATION, (context, intent, effects) -> {
                int reportRound = context.session().round() - 1;
                for (var report : provocateurYesVoters(
                        context.session(), intent.actorId(), reportRound,
                        qualifyingProvocateurNominations(context.session(), intent.actorId(), reportRound))) {
                    var voter = context.session().player(report.voterId());
                    var copiedInformation = voter.knowledge().entries().stream()
                        .filter(entry -> copyableProvocateurInformation(entry, reportRound))
                        .toList();
                    for (var delivered : copiedInformation) {
                        var packet = new net.methanium.veiled.game.information.ReceivedInformationValue(
                            report.voterId(), delivered.type(), delivered.subject(), delivered.value(), delivered.source());
                        var truth = net.methanium.veiled.game.information.InformationValue.receivedInformation(packet);
                        effects.observe(net.methanium.veiled.game.action.ObservationRequest.modifiable(intent.actorId(),
                            net.methanium.veiled.game.information.InformationSubject.of(report.voterId()),
                            net.methanium.veiled.game.information.ObservationType.CUSTOM, truth,
                            net.methanium.veiled.game.information.InformationRecipientPolicy.ALIVE_ONLY,
                            receivedInformationDomain(report.voterId(), delivered)));
                    }
                }
                return true;
            });
    }

    private static void registerTurncoat() {
        AbilityBuilders.requiredNightAction("turncoat_choose", TargetRules.OTHER_LIVING_PLAYER,
            TargetSpec.publicPlayer(true, false),
            context -> context.actor().role().memory().get(CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND)
                .filter(triggerRound -> context.session().round() == triggerRound).isPresent(),
            1, UseResetPolicy.NEVER,
            ResolutionStep.CONTROL, (context, intent, effects) -> {
                UUID chosen = ((AbilityTarget.PlayerTarget) intent.target()).playerId();
                boolean qualified = context.session().player(chosen).effectiveTeam() == Team.GOOD;
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_TARGET_QUALIFIED,
                    qualified));
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_TARGET,
                    chosen));
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_SELECTED_TICK,
                    context.session().currentTick()));
                return true;
            });
        AbilityBuilders.eventTrigger("turncoat_arm", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.event.GameEvent.PlayerExecuted executed
                && !executed.player().equals(owner.id()) && executed.executedRole().team()
                    == net.methanium.veiled.game.role.Team.BAD
                && owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND).isEmpty(),
            TargetRules.NONE, TargetSpec.none(), net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            net.methanium.veiled.game.ability.TriggerInteraction.AUTOMATIC,
            net.methanium.veiled.game.ability.PromptVisibility.PRIVATE, (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(), CoreMemoryKeys.TURNCOAT_TRIGGER_ROUND,
                    context.session().round()));
                return true;
            });
        AbilityBuilders.eventTrigger("turncoat_execution_qualify", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> {
                if (!(event instanceof net.methanium.veiled.game.event.GameEvent.PlayerExecuted executed)) return false;
                UUID target = owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET).orElse(null);
                Long selectedAt = owner.role().memory().get(CoreMemoryKeys.TURNCOAT_SELECTED_TICK).orElse(null);
                return target != null && selectedAt != null && target.equals(executed.player())
                    && owner.role().memory().get(CoreMemoryKeys.TURNCOAT_TARGET_QUALIFIED).orElse(false)
                    && executed.execution().tick() > selectedAt
                    && !session.ledger().diedAfter(owner.id(), selectedAt);
            }, net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY, 1,
            UseResetPolicy.NEVER, net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT,
            (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.TURNCOAT_EXECUTION_QUALIFIED, true));
                return true;
            });
    }

    private static void registerMartyr() {
        AbilityBuilders.eventTrigger("martyr_execution_qualify", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.event.GameEvent.PlayerExecuted executed
                && executed.player().equals(owner.id())
                && executed.execution().round() >= session.matchParameters().roleRules().get(
                    net.methanium.veiled.config.role.CoreRoleRuleSettings.MARTYR_START_DAY),
            net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_OR_DEAD, 1, UseResetPolicy.NEVER,
            net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT, (context, intent, effects) -> {
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.MARTYR_EXECUTION_QUALIFIED, true));
                return true;
            });
    }

    private static void registerDemagogue() {
        AbilityBuilders.eventTrigger("demagogue_execution_qualify", AbilityTrigger.ON_EXECUTION,
            (session, owner, ability, event) -> {
                if (!(event instanceof net.methanium.veiled.game.event.GameEvent.PlayerExecuted executed)
                        || executed.execution().nominationId() == null) return false;
                return session.ledger().nomination(executed.execution().nominationId())
                    .map(nomination -> nomination.nominator().equals(owner.id())).orElse(false);
            }, net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_OR_DEAD, -1, UseResetPolicy.NEVER,
            net.methanium.veiled.game.ability.DysfunctionPolicy.NO_EFFECT, (context, intent, effects) -> {
                var executed = (net.methanium.veiled.game.event.GameEvent.PlayerExecuted) context.event();
                var owner = context.session().player(intent.actorId());
                var progress = owner.role().memory().getOrDefault(CoreMemoryKeys.DEMAGOGUE_PROGRESS,
                    DemagogueProgress.empty());
                effects.roleMemory(new RoleMemoryEffect.Set<>(intent.actorId(),
                    CoreMemoryKeys.DEMAGOGUE_PROGRESS, progress.with(executed.player())));
                return true;
            });
    }

    private static void registerProsecutor() {
        registerProsecutorInfo();
        AbilityBuilders.eventTrigger("prosecutor_bind_nomination", AbilityTrigger.ON_NOMINATION,
            (session, owner, ability, event) -> event instanceof net.methanium.veiled.game.event.GameEvent.PlayerNominated nomination
                && nomination.nominator().equals(owner.id())
                && session.memory().get(CoreMemoryKeys.PROSECUTOR_TARGET).filter(nomination.nominee()::equals).isPresent(),
            TargetRules.NONE, TargetSpec.none(), net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            net.methanium.veiled.game.ability.TriggerInteraction.AUTOMATIC,
            net.methanium.veiled.game.ability.PromptVisibility.PRIVATE, (context, intent, effects) -> {
                var nomination = (net.methanium.veiled.game.event.GameEvent.PlayerNominated) context.event();
                effects.executionWin(new net.methanium.veiled.game.action.ExecutionWinCommitment(
                    nomination.nominee(), nomination.nominationId(), Integer.MAX_VALUE,
                    net.methanium.veiled.game.role.Team.BAD, net.methanium.veiled.game.win.WinPriority.ROLE_OVERRIDE,
                    "prosecutor_execution", "win.veiled.prosecutor_execution"));
                return true;
            });
    }

    private static void registerHitmanProgress() {
        AbilityBuilders.eventTrigger(
            "hitman_progress",
            AbilityTrigger.ON_DEATH_BATCH,
            EventRules.ANY,
            OwnerLifePolicy.ALIVE_OR_DEAD,
            -1,
            UseResetPolicy.NEVER,
            DysfunctionPolicy.UNAFFECTED,
            (context, intent, effects) -> {
                var batch = (GameEvent.DeathsFinalized) context.event();

                var contract = context.session().memory()
                    .get(CoreMemoryKeys.HITMAN_CONTRACT)
                    .orElse(null);
                if (contract == null) return true;

                Set<String> completed = new LinkedHashSet<>(contract.completedRoleIds());

                for (var death : batch.deaths()) {
                    if (death.victimRole() == null) continue;

                    String roleId = death.victimRole().roleId();
                    if (contract.targetRoleIds().contains(roleId)) {
                        completed.add(roleId);
                    }
                }

                if (completed.equals(contract.completedRoleIds())) {
                    return true;
                }

                effects.matchMemory(new MatchMemoryEffect<>(
                    CoreMemoryKeys.HITMAN_CONTRACT,
                    new HitmanContract(contract.targetRoleIds(), completed)
                ));

                if (context.session().matchParameters().roleRules()
                        .get(CoreRoleRuleSettings.HITMAN_SHOW_PROGRESS)) {
                    context.session().players().stream()
                        .filter(GamePlayer::alive)
                        .filter(player -> player.role().definition()
                            .id().equals("hitman"))
                        .findFirst()
                        .ifPresent(player -> effects.notice(
                            new PlayerNoticeEffect(
                                player.id(),
                                "feedback.veiled.hitman.progress"
                            )
                        ));
                }

                return true;
            }
        );
    }

    private static void registerPlagueSpread() {
        AbilityBuilders.eventTrigger("plaguebearer_spread", AbilityTrigger.ON_EVENING,
            net.methanium.veiled.game.ability.EventRules.ANY, net.methanium.veiled.game.ability.TargetRules.NONE,
            TargetSpec.none(), net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_ONLY,
            net.methanium.veiled.game.ability.TriggerInteraction.AUTOMATIC,
            net.methanium.veiled.game.ability.PromptVisibility.PRIVATE, (context, intent, effects) -> {
                var owner = context.session().player(intent.actorId());
                // Snapshot: a player infected during this evening does not become a new spread source.
                var spreaders = context.session().players().stream()
                    .filter(net.methanium.veiled.game.player.GamePlayer::alive)
                    .filter(player -> PlagueInfection.infectedBy(context.session(), player, owner.id()))
                    .toList();
                Set<UUID> spreadTargets = new LinkedHashSet<>();
                for (var spreader : spreaders) spreadNeighbors(context, spreader).stream()
                    .filter(net.methanium.veiled.game.player.GamePlayer::alive)
                    .filter(target -> !PlagueInfection.infectedBy(context.session(), target, owner.id()))
                    .map(net.methanium.veiled.game.player.GamePlayer::id).forEach(spreadTargets::add);
                for (UUID targetId : spreadTargets)
                    PlagueInfection.apply(effects, owner.id(), context.session().player(targetId));
                return true;
            });
    }

    private static TargetSpec hunterTargetSpec(TargetSpecContext context) {
        List<TargetExclusion> exclusions = context.session().players().stream()
            .filter(player -> !player.id().equals(context.actor().id()))
            .filter(player -> player.effectiveTeam() == Team.BAD)
            .map(player -> new TargetExclusion(player.id(), "tooltip.veiled.target.hunter_ally"))
            .toList();
        return new TargetSpec(TargetInputKind.PLAYER_ROLE_GUESS, 1, 1, true, false).withExclusions(exclusions);
    }

    private static TargetSpec devourerTargetSpec(net.methanium.veiled.game.ability.TargetSpecContext context) {
        List<TargetExclusion> exclusions = context.session().players().stream()
            .filter(player -> context.session().statuses()
                .find(player, CoreStatuses.DEVOURED, context.actor().id()).isPresent())
            .map(player -> new TargetExclusion(player.id(), "tooltip.veiled.target.already_devoured"))
            .toList();
        return TargetSpec.player(true, false).withExclusions(exclusions);
    }

    private static TargetSpec plaguebearerTargetSpec(net.methanium.veiled.game.ability.TargetSpecContext context) {
        List<TargetExclusion> exclusions = context.session().players().stream()
            .filter(player -> PlagueInfection.infectedBy(context.session(), player, context.actor().id()))
            .map(player -> new TargetExclusion(player.id(), "tooltip.veiled.target.already_plague_infected"))
            .toList();
        return TargetSpec.player(true, false).withExclusions(exclusions);
    }

    private static boolean sessionCanDevour(net.methanium.veiled.game.GameSession session, UUID owner,
            AbilityTarget target) {
        if (!(target instanceof AbilityTarget.PlayerTarget selected)) return false;
        return session.statuses().find(session.player(selected.playerId()), CoreStatuses.DEVOURED, owner).isEmpty();
    }

    private static List<net.methanium.veiled.game.player.GamePlayer> spreadNeighbors(
            net.methanium.veiled.game.action.ResolutionContext context,
            net.methanium.veiled.game.player.GamePlayer spreader) {
        boolean both = context.session().matchParameters().roleRules().get(
            net.methanium.veiled.config.role.CoreRoleRuleSettings.PLAGUE_SPREAD_BOTH_DIRECTIONS);
        if (both) return List.of(context.session().seats().nextAlive(spreader),
            context.session().seats().previousAlive(spreader)).stream().distinct().toList();
        boolean clockwise = context.session().random(net.methanium.veiled.game.RandomDomain.NIGHT_RESOLUTION).chance(0.5);
        return List.of(clockwise ? context.session().seats().nextAlive(spreader)
            : context.session().seats().previousAlive(spreader));
    }

    private record ProvocateurYesVoter(
            UUID voterId,
            net.methanium.veiled.game.history.RegistrationSnapshot registration) {}

    private static List<ProvocateurYesVoter> provocateurYesVoters(
            net.methanium.veiled.game.GameSession session,
            UUID provocateurId,
            int round,
            Set<Long> nominationIds) {
        Map<UUID, ProvocateurYesVoter> byVoter = new LinkedHashMap<>();
        Map<UUID, Long> latestVoteNomination = new LinkedHashMap<>();
        for (var vote : session.ledger().votes()) {
            if (vote.round() != round || !nominationIds.contains(vote.nominationId())) continue;
            if (vote.lockedIntent() != net.methanium.veiled.game.meeting.VoteIntent.YES) continue;

            var registration = vote.observerRegistrations().stream()
                .filter(snapshot -> snapshot.observer().equals(provocateurId))
                .map(net.methanium.veiled.game.history.ObserverRegistrationSnapshot::registration)
                .findFirst().orElse(null);
            if (registration == null) continue;

            long priorNomination = latestVoteNomination.getOrDefault(vote.voter(), Long.MIN_VALUE);
            if (vote.nominationId() <= priorNomination) continue;
            latestVoteNomination.put(vote.voter(), vote.nominationId());
            byVoter.put(vote.voter(), new ProvocateurYesVoter(vote.voter(), registration));
        }
        return List.copyOf(byVoter.values());
    }

    private static Set<Long> qualifyingProvocateurNominations(
            net.methanium.veiled.game.GameSession session, UUID provocateur, int round) {
        return session.ledger().nominations().stream()
            .filter(nomination -> nomination.round() == round)
            .filter(nomination -> nomination.nominee().equals(provocateur))
            .filter(nomination -> !session.ledger().diedAfter(provocateur, nomination.tick()))
            .map(net.methanium.veiled.game.history.NominationRecord::nominationId)
            .collect(Collectors.toUnmodifiableSet());
    }

    private static boolean copyableProvocateurInformation(
            net.methanium.veiled.game.information.KnowledgeEntry entry, int reportRound) {
        return entry.round() == reportRound
            && entry.phase() == net.methanium.veiled.game.MatchPhase.NIGHT_RESOLUTION
            && entry.value().type()
                != net.methanium.veiled.game.information.InformationValueType.RECEIVED_INFORMATION;
    }

    private static net.methanium.veiled.game.information.InformationDomain roleInformationDomain() {
        return (session, request) -> net.methanium.veiled.game.information.InformationDomains.includingTruth(
            net.methanium.veiled.game.information.InformationDomains.publicRole(
                role -> session.possibleRoleIds().contains(role.id()))).candidates(session, request);
    }

    private static net.methanium.veiled.game.information.InformationDomain receivedInformationDomain(
            UUID originalRecipient, net.methanium.veiled.game.information.KnowledgeEntry original) {
        return (session, request) -> {
            var values = new LinkedHashSet<net.methanium.veiled.game.information.InformationValue>();
            for (var candidate : original.plausibleValues()) {
                if (candidate.type() == net.methanium.veiled.game.information.InformationValueType.RECEIVED_INFORMATION) continue;
                values.add(net.methanium.veiled.game.information.InformationValue.receivedInformation(
                    new net.methanium.veiled.game.information.ReceivedInformationValue(originalRecipient,
                        original.type(), original.subject(), candidate, original.source())));
            }
            values.add(request.mechanicalValue());
            return java.util.List.copyOf(values);
        };
    }
}
