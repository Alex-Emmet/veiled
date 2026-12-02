package net.methanium.veiled.server.setup;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.search.PreparedPublicRoster;
import net.methanium.veiled.game.content.role.roster.search.RosterAnalysisService;
import net.methanium.veiled.game.content.role.roster.search.RosterConfigurationValidator;
import net.methanium.veiled.game.content.role.roster.search.RosterPlanner;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyIssue;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyQueries;
import net.methanium.veiled.game.content.role.synergy.RoleSynergyValidator;
import net.methanium.veiled.game.session.state.RoleRuleValues;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import static net.methanium.veiled.config.role.CoreRoleRuleSettings.HITMAN_TARGET_LIST_LENGTH;

public final class PublicRosterPreparation implements AutoCloseable {
    private static final int MAX_CACHED = 16;
    private final WorldIoExecutor worker;
    private final LinkedHashMap<Key, Job> jobs = new LinkedHashMap<>(16, .75f, true);
    private final AtomicLong settlements = new AtomicLong();
    private Job waiting;

    public PublicRosterPreparation() {
        this(new WorldIoExecutor("Veiled-Public-Roster", 4));
    }

    PublicRosterPreparation(WorldIoExecutor worker) {
        this.worker = worker;
    }

    public record Key(ContentCatalog content, RosterConfiguration configuration, RoleRuleValues rules,
            List<UUID> participants, long pinRevision, Map<UUID, String> pins) {
        public Key {
            participants = List.copyOf(participants);
            pins = Map.copyOf(pins);
        }
    }

    public record Ready(Key key, PreparedPublicRoster roster, RosterConfigurationValidator.Result validation,
            List<RoleSynergyIssue> synergy, boolean pinsFeasible, int minimumHitmanSlots) {
        public Ready { synergy = List.copyOf(synergy); }
    }

    public final class Job implements AutoCloseable {
        private final Key key;
        private final WorldIoExecutor.CancellableSubmission<Ready> submission;
        private final long admissionGeneration;
        private int consumers;

        private Job(Key key) {
            this.key = key;
            var cancelled = new AtomicBoolean();
            admissionGeneration = settlements.get();
            this.submission = worker.submitCancellable(() -> prepare(key, () -> {
                if (cancelled.get()) throw new CancellationException("Public roster preparation cancelled");
            }), () -> cancelled.set(true));
            if (submission.admitted()) submission.workerFinished().thenRun(settlements::incrementAndGet);
        }

        public Key key() { return key; }
        public CompletableFuture<Ready> completion() { return submission.completion(); }
        public Ready ready() { return completion().state() == Future.State.SUCCESS ? completion().resultNow() : null; }

        @Override
        public void close() {
            if (--consumers == 0 && !submission.completion().isDone()) {
                jobs.remove(key, this);
                submission.cancel();
            }
        }
    }

    public Job retain(Key key) {
        var job = jobs.get(key);
        if (job == null) {
            job = new Job(key);
            if (job.submission.admitted()) jobs.put(key, job);
            while (jobs.size() > MAX_CACHED) {
                var evicted = jobs.entrySet().stream().filter(entry -> entry.getValue() != waiting
                    && entry.getValue().completion().isDone()).findFirst();
                if (evicted.isEmpty()) break;
                jobs.remove(evicted.get().getKey());
            }
        }
        job.consumers++;
        return job;
    }

    public Job waiting(Key key) {
        if (waiting != null && waiting.key.equals(key)
                && (waiting.submission.admitted() || waiting.admissionGeneration == settlements.get())) return waiting;
        if (waiting != null) waiting.close();
        waiting = retain(key);
        return waiting;
    }

    public static Ready prepare(Key key, Runnable checkCancellation) {
        var content = key.content();
        var configuration = key.configuration();
        int count = key.participants().size();
        var planner = new RosterPlanner(content, checkCancellation);
        var analysis = new RosterAnalysisService(planner);
        var validator = new RosterConfigurationValidator(content, analysis);
        var validation = validator.validate(configuration, count);
        var roster = PreparedPublicRoster.capture(content, configuration, configuration.publicCounts().total(), analysis);
        var synergy = validation.valid() ? new RoleSynergyValidator(planner, new RoleSynergyQueries(content, planner))
            .analyze(configuration, count, key.rules()) : List.<RoleSynergyIssue>of();
        var pins = key.pins();
        boolean pinsFeasible = pins.isEmpty() || key.participants().containsAll(pins.keySet())
            && configuration.possibleRoleIds().containsAll(pins.values())
            && pins.values().stream().allMatch(content.roles()::containsKey)
            && planner.findWithForcedRoles(configuration, count,
                pins.values().stream().sorted().map(content::role).toList()).isPresent();
        int minimum = key.rules() != null && key.rules().get(HITMAN_TARGET_LIST_LENGTH) != null
            && configuration.possibleRoleIds().contains("hitman") ? validator.minimumVillagerBurdenerSlots(configuration, count) : 0;
        checkCancellation.run();
        return new Ready(key, roster, validation, synergy, pinsFeasible, minimum);
    }

    @Override
    public void close() {
        shutdown();
    }

    public CompletableFuture<Void> shutdown() {
        if (waiting != null) waiting.close();
        waiting = null;
        jobs.clear();
        return worker.terminate();
    }
}
