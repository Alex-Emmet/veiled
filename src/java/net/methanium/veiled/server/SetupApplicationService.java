package net.methanium.veiled.server;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.settings.GameSettingCatalog;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import java.util.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload.Status;
import net.minecraft.server.level.ServerPlayer;

public final class SetupApplicationService {
    private record Operation(UUID actor, UUID id) {}
    private record Outcome(String digest, SetupApplyResultPayload result) {}
    record Room(net.minecraft.server.MinecraftServer server, java.util.function.Supplier<UUID> epoch,
            java.util.function.BooleanSupplier waiting, boolean hosted, WaitingRoomCoordinator presence,
            PlayerConnectionCoordinator connections, MatchStartupCoordinator startup) {}
    record Configuration(WaitingConfigurationCoordinator coordinator,
            net.methanium.veiled.server.runtime.MatchMapSourceAccess maps,
            net.methanium.veiled.map.authoring.MapAdministrationService editors) {}
    record Roster(net.methanium.veiled.game.content.ContentCatalog content,
            net.methanium.veiled.config.model.WaitingRosterConfigurationEditor editor,
            net.methanium.veiled.config.presets.MatchPresetRepository presets) {}
    private final Room room;
    private final Configuration configuration;
    private final Roster roster;
    private final Map<Operation, Outcome> outcomes = new LinkedHashMap<>();
    private record Pending(String digest, java.util.concurrent.CompletableFuture<SetupApplyResultPayload> completion) {}
    private final Map<Operation, Pending> inFlight = new HashMap<>();
    private record StartOutcome(net.methanium.veiled.network.payload.match.StartMatchPayload command, SetupApplyResultPayload result) {}
    private final Map<Operation, StartOutcome> starts = new LinkedHashMap<>();
    private final Map<UUID, Long> windows = new HashMap<>();
    private final Map<UUID, Integer> requests = new HashMap<>();

    SetupApplicationService(Room room, Configuration configuration, Roster roster) {
        this.room = room; this.configuration = configuration; this.roster = roster;
    }
    public SetupApplyResultPayload start(ServerPlayer actor, net.methanium.veiled.network.payload.match.StartMatchPayload command) {
        var key = new Operation(actor.getUUID(), command.operationId());
        if (!command.roomEpoch().equals(this.room.epoch().get()) || !SetupAuthority.mayEdit(this.room.server(), actor, true))
            return new SetupApplyResultPayload(this.room.epoch().get(), command.operationId(), Status.FORBIDDEN,
                this.configuration.coordinator().waitingConfigRevision(), "error.veiled.setup.unavailable");
        var previous = starts.get(key);
        if (previous != null) return previous.command().equals(command) ? previous.result()
            : new SetupApplyResultPayload(this.room.epoch().get(), command.operationId(), Status.INVALID,
                this.configuration.coordinator().waitingConfigRevision(), "error.veiled.setup.operation_reused");
        Status status = Status.APPLIED; String error = "";
        List<String> arguments=List.of();
        try {
            var room = this.room.presence().view(actor);
            if (this.room.hosted() && (command.expectedConfigRevision()!=room.configRevision()
                    || !room.readyToken().equals(command.reviewedContext())
                    || command.reviewedRosterRevision() != room.roster().revision())) {
                throw VeiledOperationException.translated("error.veiled.setup.review_start");
            }
            this.room.startup().startGame(actor.getUUID(), command.expectedSetupRevision());
        }
        catch (GameRuleException | VeiledOperationException failure) {
            status = this.room.waiting().getAsBoolean() ? Status.INVALID : Status.NOT_WAITING;
            var notice = failureNotice(failure, "error.veiled.match.start_blocked");
            error = notice.key();
            arguments = notice.arguments();
            if (failure instanceof GameRuleException rule && rule.code().equals("CONFIGURATION_STALE")) {
                status=Status.CONFLICT; error="error.veiled.setup.conflict";
            }
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Unexpected start failure for operation {}", command.operationId(), failure);
            status = Status.INVALID;
            error = "error.veiled.setup.unexpected";
        }
        var result = new SetupApplyResultPayload(this.room.epoch().get(), command.operationId(), status, this.configuration.coordinator().waitingConfigRevision(), error,arguments);
        starts.put(key, new StartOutcome(command, result));
        while (starts.size() > 64) starts.remove(starts.keySet().iterator().next());
        return result;
    }

    public java.util.concurrent.CompletableFuture<net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result> preview(
            ServerPlayer actor, net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Request request) {
        var command = request.command();
        if (!command.roomEpoch().equals(room.epoch().get())
                || !SetupAuthority.mayEdit(room.server(), actor, room.waiting().getAsBoolean())) {
            return java.util.concurrent.CompletableFuture.completedFuture(previewError(request, "error.veiled.setup.unavailable", List.of()));
        }
        if (!allowRequest(actor.getUUID())) {
            return java.util.concurrent.CompletableFuture.completedFuture(previewError(request, "error.veiled.setup.rate_limited", List.of()));
        }
        if (previewStale(command)) {
            return java.util.concurrent.CompletableFuture.completedFuture(previewError(request, "error.veiled.setup.conflict", List.of()));
        }
        try {
            var candidate = candidate(command.patch());
            var participants = room.connections().waitingParticipants();
            var job = configuration.coordinator().preparePublicRoster(candidate, participants,
                configuration.coordinator().nextRoleAssignments());
            return job.completion().handleAsync((analysis, failure) -> {
                job.close();
                if (previewStale(command) || !participants.equals(room.connections().waitingParticipants())
                        || job.key().pinRevision() != configuration.coordinator().nextRoleAssignments().revision()) {
                    return previewError(request, "error.veiled.setup.conflict", List.of());
                }
                if (!SetupAuthority.mayEdit(room.server(), actor, room.waiting().getAsBoolean())) {
                    return previewError(request, "error.veiled.setup.unavailable", List.of());
                }
                if (failure != null) {
                    return previewError(request, "error.veiled.setup.unexpected", List.of());
                }
                return projectPreview(request, candidate, participants.size(), analysis);
            }, room.server());
        } catch (GameRuleException | VeiledOperationException failure) {
            var notice = failureNotice(failure, "error.veiled.setup.invalid_patch");
            return java.util.concurrent.CompletableFuture.completedFuture(previewError(request, notice.key(), notice.arguments()));
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Unexpected preview failure for operation {}", command.operationId(), failure);
            return java.util.concurrent.CompletableFuture.completedFuture(previewError(request, "error.veiled.setup.unexpected", List.of()));
        }
    }

    private boolean previewStale(net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload command) {
        return !command.roomEpoch().equals(room.epoch().get())
            || command.expectedConfigRevision() != configuration.coordinator().waitingConfigRevision()
            || command.expectedEditorContextRevision() != room.presence().editorRevision()
            || command.patch().usesRosterContext() && command.expectedRosterRevision() != room.presence().rosterRevision();
    }

    private net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result previewError(
            net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Request request, String key, List<String> arguments) {
        return new net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result(room.epoch().get(),
            request.command().operationId(), request.editGeneration(), room.presence().rosterRevision(),
            null, null, null, null, List.of(), key, arguments);
    }

    private net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result projectPreview(
            net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Request request,
            WaitingConfig candidate, int count, net.methanium.veiled.server.setup.PublicRosterPreparation.Ready analysis) {
        var command = request.command();
        String error = "";
        List<String> arguments=List.of();
        net.methanium.veiled.network.view.setup.settings.GameSettingsView settings = null;
        net.methanium.veiled.network.view.setup.roster.RosterSetupView rosterView = null;
        net.methanium.veiled.network.view.reference.BookReferenceView book = null;
        net.methanium.veiled.network.view.reference.PublicMatchSettingsView publicSettings = null;
        var differences = new ArrayList<net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView>();
        try {
            rosterView = net.methanium.veiled.network.projection.setup.SetupRosterProjector.project(
                0, this.roster.content(), candidate.roster(), count, analysis.validation(), analysis.synergy());
            if (candidate.mapId() != null) {
                settings = this.configuration.coordinator().gameSettingsView(candidate, count);
                var effective = this.configuration.coordinator().resolveGameConfig(this.configuration.maps().requireMatchMap(candidate.mapId()), candidate.gameOverrides());
                publicSettings = net.methanium.veiled.network.projection.reference.PublicMatchSettingsProjector.project(
                    net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING, effective);
                var previous = this.configuration.coordinator().waitingConfig();
                if (previous.mapId() != null && this.configuration.maps().matchMap(previous.mapId()) != null) {
                    var before = this.configuration.coordinator().gameSettingsView(previous, count).settings().stream().collect(
                        java.util.stream.Collectors.toMap(net.methanium.veiled.network.view.setup.settings.GameSettingEntryView::id, java.util.function.Function.identity()));
                    for (var after : settings.settings()) {
                        var original = before.get(after.id());
                        if (original != null && (!original.effectiveValue().equals(after.effectiveValue()) || !Objects.equals(original.overrideValue(), after.overrideValue())))
                            differences.add(new net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView(after.id(), original.effectiveValue(), after.effectiveValue()));
                    }
                }
            }
            book = net.methanium.veiled.network.projection.reference.BookReferenceProjector.project(0, analysis.roster(), Set.of(),
                this.configuration.coordinator().candidatePublicRules(candidate, analysis.synergy()));
        } catch (GameRuleException | VeiledOperationException failure) {
            var notice = failureNotice(failure, "error.veiled.setup.invalid_patch");
            error = notice.key();
            arguments = notice.arguments();
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Unexpected preview failure for operation {}", command.operationId(), failure);
            error = "error.veiled.setup.unexpected";
        }
        return new net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result(this.room.epoch().get(), command.operationId(), request.editGeneration(),
            this.room.presence().rosterRevision(), settings, rosterView, book, publicSettings, differences, error,arguments);
    }

    private record FailureNotice(String key, List<String> arguments) {}
    private static FailureNotice failureNotice(RuntimeException failure, String fallback) {
        if (failure instanceof GameRuleException rule) {
            var view = net.methanium.veiled.network.ActionFailureProjector.project(rule);
            return new FailureNotice(view.messageKey(), view.arguments());
        }
        var operation = (VeiledOperationException) failure;
        if (!operation.details().isEmpty()) {
            var issue = operation.details().getFirst();
            return new FailureNotice(issue.translationKey(), issue.arguments());
        }
        return new FailureNotice(operation.translationKey().orElse(fallback), operation.translationArguments());
    }

    public java.util.concurrent.CompletableFuture<SetupApplyResultPayload> apply(ServerPlayer actor, ApplySetupPayload command) {
        if (!this.room.epoch().get().equals(command.roomEpoch())
                || !SetupAuthority.mayEdit(this.room.server(), actor, true))
            return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.FORBIDDEN, "error.veiled.setup.unavailable"));
        var operation = new Operation(actor.getUUID(), command.operationId());
        String digest = digest(command);
        var previous = outcomes.get(operation);
        if (previous != null) return java.util.concurrent.CompletableFuture.completedFuture(previous.digest().equals(digest) ? previous.result()
            : result(command, Status.INVALID, "error.veiled.setup.operation_reused"));
        var pending = inFlight.get(operation);
        if (pending != null) return pending.digest().equals(digest) ? pending.completion()
            : java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.INVALID, "error.veiled.setup.operation_reused"));
        if (!this.room.waiting().getAsBoolean()) return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.NOT_WAITING, "error.veiled.setup.unavailable"));
        var configuration = this.configuration.coordinator();
        if (configuration.uncertain()) {
            return java.util.concurrent.CompletableFuture.completedFuture(
                result(command, Status.INVALID, WaitingConfigurationCommit.STORAGE_UNCERTAIN));
        }
        var persisted = configuration.persistedOperation(command.operationId());
        if (persisted.isPresent()) {
            return java.util.concurrent.CompletableFuture.completedFuture(persisted.orElseThrow().operationDigest().equals(digest)
                ? result(command, Status.APPLIED, "")
                : result(command, Status.INVALID, "error.veiled.setup.operation_reused"));
        }
        if (!allowRequest(actor.getUUID()))
            return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.INVALID, "error.veiled.setup.rate_limited"));
        if (command.expectedConfigRevision() != this.configuration.coordinator().waitingConfigRevision()
                || command.expectedEditorContextRevision() != this.room.presence().editorRevision()
                || command.patch().usesRosterContext() && command.expectedRosterRevision() != this.room.presence().rosterRevision())
            return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.CONFLICT, "error.veiled.setup.conflict"));
        SetupApplyResultPayload result;
        try {
            WaitingConfig candidate = candidate(command.patch());
            var completion = new java.util.concurrent.CompletableFuture<SetupApplyResultPayload>();
            inFlight.put(operation, new Pending(digest, completion));
            this.configuration.coordinator().commitWaitingConfig(candidate, command.operationId(), digest).whenComplete((ignored, failure) -> {
                var cause = failure instanceof java.util.concurrent.CompletionException wrapped ? wrapped.getCause() : failure;
                if (cause instanceof net.methanium.veiled.server.hosting.map.HostedMapService.UnresolvedShutdownException) {
                    inFlight.remove(operation);
                    completion.completeExceptionally(cause);
                    return;
                }

                String storageError = cause instanceof VeiledOperationException translated
                    ? translated.translationKey().orElse("error.veiled.setup.storage_failed")
                    : "error.veiled.setup.storage_failed";
                if (configuration.uncertain()) {
                    inFlight.remove(operation);
                    completion.complete(result(command, Status.INVALID, WaitingConfigurationCommit.STORAGE_UNCERTAIN));
                    return;
                }
                var terminal = failure == null ? result(command, Status.APPLIED, "")
                    : result(command, Status.INVALID, storageError);
                outcomes.put(operation, new Outcome(digest, terminal));
                while (outcomes.size() > 256) outcomes.remove(outcomes.keySet().iterator().next());
                inFlight.remove(operation);
                completion.complete(terminal);
            });
            return completion;
        } catch (RuntimeException failure) {
            inFlight.remove(operation);
            net.methanium.veiled.Veiled.LOGGER.warn("Setup candidate rejected for {}", actor.getUUID(), failure);
            String key = failure instanceof VeiledOperationException translated ? translated.translationKey().orElse("error.veiled.setup.invalid_patch")
                : "error.veiled.setup.invalid_patch";
            result = new SetupApplyResultPayload(this.room.epoch().get(),command.operationId(),Status.INVALID,
                this.configuration.coordinator().waitingConfigRevision(),key,failure instanceof VeiledOperationException translated ? translated.translationArguments() : List.of());
        }
        // Transport/publication happens after this ledger entry. An acknowledgment failure cannot undo a commit.
        outcomes.put(operation, new Outcome(digest, result));
        while (outcomes.size() > 256) outcomes.remove(outcomes.keySet().iterator().next());
        return java.util.concurrent.CompletableFuture.completedFuture(result);
    }

    private boolean allowRequest(UUID actor) {
        long window = this.room.server().getTickCount() / 20;
        if (!Objects.equals(windows.put(actor, window), window)) requests.put(actor, 0);
        return requests.merge(actor, 1, Integer::sum) <= 40;
    }

    WaitingConfig candidate(SetupPatch patch) {
        this.room.connections().requireParticipationEvidence();
        var candidate = this.configuration.coordinator().waitingConfig();
        int count = this.room.connections().waitingParticipants().size();
        if (patch.matchPresetId() != null) {
            var preset = this.roster.presets().require(patch.matchPresetId());
            candidate = new WaitingConfig(preset.mapId() == null ? candidate.mapId() : preset.mapId(),
                this.roster.editor().applyPreset(preset.rosterPresetId(), count), preset.gameOverrides());
        }
        if (patch.rosterPresetId() != null) candidate = candidate.withRoster(this.roster.editor().applyPreset(patch.rosterPresetId(), count));
        if (patch.map() != null) candidate = new WaitingConfig(patch.map().id(), candidate.roster(),
            patch.map().clearOverrides() ? GameConfigOverrides.none() : candidate.gameOverrides());
        if (patch.counts() != null) candidate = candidate.withRoster(this.roster.editor().setCounts(candidate.roster(), patch.counts()));
        if (patch.rolePool() != null) candidate = candidate.withRoster(switch (patch.rolePool()) {
            case ENABLE_ALL -> this.roster.editor().enableAll(candidate.roster());
            case DISABLE_ALL -> this.roster.editor().disableAll(candidate.roster());
        });
        for (var role : patch.roles()) candidate = candidate.withRoster(this.roster.editor().setRoleEnabled(candidate.roster(), role.id(), role.enabled()));
        var overrides = patch.resetAllOverrides() ? GameConfigOverrides.none() : candidate.gameOverrides();
        for (var change : patch.settings()) {
            var definition = GameSettingCatalog.require(change.setting());
            overrides = change.clear() ? definition.clearOverride(overrides) : definition.setOverride(overrides, change.value());
        }
        candidate = candidate.withGameOverrides(overrides);
        if (candidate.mapId() != null && this.configuration.editors().hasActiveSessionFor(candidate.mapId()))
            throw VeiledOperationException.translated("error.veiled.map.finish_edit_before_overrides");
        this.configuration.coordinator().validateWaitingConfiguration(candidate);
        return candidate;
    }

    private SetupApplyResultPayload result(ApplySetupPayload command, Status status, String key) {
        return new SetupApplyResultPayload(this.room.epoch().get(), command.operationId(), status,
            this.configuration.coordinator().waitingConfigRevision(), key);
    }
    private String digest(ApplySetupPayload command) {
        var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), this.room.server().registryAccess());
        try {
            ApplySetupPayload.CODEC.encode(buffer, command);
            return net.methanium.veiled.network.codec.cartography.CartographyCodec.hash(io.netty.buffer.ByteBufUtil.getBytes(buffer));
        } finally { buffer.release(); }
    }
    void disconnected(UUID actor) { windows.remove(actor); requests.remove(actor); }
}
