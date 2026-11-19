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
    private final GameManager manager;
    private final Map<Operation, Outcome> outcomes = new LinkedHashMap<>();
    private record Pending(String digest, java.util.concurrent.CompletableFuture<SetupApplyResultPayload> completion) {}
    private final Map<Operation, Pending> inFlight = new HashMap<>();
    private record StartOutcome(net.methanium.veiled.network.payload.match.StartMatchPayload command, SetupApplyResultPayload result) {}
    private final Map<Operation, StartOutcome> starts = new LinkedHashMap<>();
    private final Map<UUID, Long> windows = new HashMap<>();
    private final Map<UUID, Integer> requests = new HashMap<>();

    SetupApplicationService(GameManager manager) { this.manager = manager; }
    public SetupApplyResultPayload start(ServerPlayer actor, net.methanium.veiled.network.payload.match.StartMatchPayload command) {
        var key = new Operation(actor.getUUID(), command.operationId());
        if (!command.roomEpoch().equals(manager.roomEpoch()) || !SetupAuthority.mayEdit(manager.server, actor, true))
            return new SetupApplyResultPayload(manager.roomEpoch(), command.operationId(), Status.FORBIDDEN,
                manager.configuration.waitingConfigRevision(), "error.veiled.setup.unavailable");
        var previous = starts.get(key);
        if (previous != null) return previous.command().equals(command) ? previous.result()
            : new SetupApplyResultPayload(manager.roomEpoch(), command.operationId(), Status.INVALID,
                manager.configuration.waitingConfigRevision(), "error.veiled.setup.operation_reused");
        Status status = Status.APPLIED; String error = "";
        List<String> arguments=List.of();
        try {
            if (manager.installedSources()) {
                var room=manager.roomPresence.view(actor);
                var unready=room.players().stream().filter(player -> player.included() && player.online() && !player.ready())
                    .map(net.methanium.veiled.network.view.setup.room.RoomPlayerView::playerId).collect(java.util.stream.Collectors.toSet());
                var offline=room.players().stream().filter(player -> player.included() && !player.online())
                    .map(net.methanium.veiled.network.view.setup.room.RoomPlayerView::playerId).collect(java.util.stream.Collectors.toSet());
                if (command.expectedConfigRevision()!=room.configRevision() || !room.readyToken().equals(command.reviewedContext())
                        || !unready.equals(command.acknowledgedUnreadyPlayers()) || !offline.equals(command.acknowledgedOfflineReservations()))
                    throw VeiledOperationException.translated("error.veiled.setup.review_start");
            }
            manager.startup().startGame(actor.getUUID(), command.expectedSetupRevision());
        }
        catch (GameRuleException | VeiledOperationException failure) {
            status = manager.isWaitingOperational() ? Status.INVALID : Status.NOT_WAITING;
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
        var result = new SetupApplyResultPayload(manager.roomEpoch(), command.operationId(), status, manager.configuration.waitingConfigRevision(), error,arguments);
        starts.put(key, new StartOutcome(command, result));
        while (starts.size() > 64) starts.remove(starts.keySet().iterator().next());
        return result;
    }

    public net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result preview(ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Request request) {
        var command = request.command();
        String error = "";
        List<String> arguments=List.of();
        net.methanium.veiled.network.view.setup.settings.GameSettingsView settings = null;
        net.methanium.veiled.network.view.setup.roster.RosterSetupView rosterView = null;
        net.methanium.veiled.network.view.reference.BookReferenceView book = null;
        net.methanium.veiled.network.view.reference.PublicMatchSettingsView publicSettings = null;
        var differences = new ArrayList<net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView>();
        if (!manager.roomEpoch().equals(command.roomEpoch()) || !SetupAuthority.mayEdit(manager.server, actor, manager.isWaitingOperational()))
            error = "error.veiled.setup.unavailable";
        else if (!allowRequest(actor.getUUID())) error = "error.veiled.setup.rate_limited";
        else if (command.expectedConfigRevision() != manager.configuration.waitingConfigRevision()
                || command.expectedEditorContextRevision() != manager.roomPresence.editorRevision()
                || command.patch().usesRosterContext() && command.expectedRosterRevision() != manager.roomPresence.rosterRevision())
            error = "error.veiled.setup.conflict";
        else try {
            var candidate = candidate(command.patch());
            int count = manager.connections.waitingParticipants().size();
            var configuration = candidate.roster().configuration();
            var validation = manager.rosterConfigurationValidator.validate(configuration, count);
            var selected = configuration.possibleRoleIds();
            var roles = manager.content.allRoles().stream().filter(role -> !role.id().equals("goon_burdener"))
                .map(role -> {
                    var variants = role.id().equals("goon") ? net.methanium.veiled.game.content.role.definition.RoleFamilies.GOON : Set.of(role.id());
                    return new net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView(net.methanium.veiled.network.projection.gameplay.RoleViewProjector.project(role),
                        variants.stream().anyMatch(selected::contains), variants.stream().allMatch(validation.impossibleRoles()::contains),
                        variants.stream().anyMatch(validation.guaranteedRoles()::contains));
                }).toList();
            var archetypes = Arrays.stream(net.methanium.veiled.game.content.role.definition.RoleArchetype.values()).map(a ->
                new net.methanium.veiled.network.view.setup.roster.RoleSetupArchetypeView(a.name(), configuration.publicCounts().get(a),
                    (int) roles.stream().filter(r -> r.enabled() && r.role().archetype().equals(a.name())).count())).toList();
            var presets = manager.content.presets().values().stream().map(p -> new net.methanium.veiled.network.view.setup.roster.RosterPresetOptionView(
                p.id(), p.supports(count), p.countsByPlayerCount().keySet().stream().sorted().toList())).toList();
            rosterView = new net.methanium.veiled.network.view.setup.roster.RosterSetupView(0, candidate.roster().sourcePresetId(), count, presets, archetypes, roles,
                validation.issues().stream().map(net.methanium.veiled.network.projection.setup.RosterIssueProjector::project).toList());
            var rules = List.<net.methanium.veiled.network.view.reference.PublicRoleRuleView>of();
            if (candidate.mapId() != null) {
                settings = manager.configuration.gameSettingsView(candidate, count);
                var effective = manager.configuration.resolveGameConfig(manager.matchMapSources().requireMatchMap(candidate.mapId()), candidate.gameOverrides());
                var parameters = net.methanium.veiled.game.session.state.MatchParameters.resolveRoleRules(effective, configuration);
                rules = net.methanium.veiled.network.projection.reference.PublicRuleProjector.project(net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(parameters));
                publicSettings = net.methanium.veiled.network.projection.reference.PublicMatchSettingsProjector.project(
                    net.methanium.veiled.network.payload.documents.BookReferencePayload.WAITING, effective);
                if (manager.configuration().waitingConfig().mapId() != null) {
                    var before = manager.configuration.gameSettingsView().settings().stream().collect(
                        java.util.stream.Collectors.toMap(net.methanium.veiled.network.view.setup.settings.GameSettingEntryView::id, java.util.function.Function.identity()));
                    for (var after : settings.settings()) {
                        var original = before.get(after.id());
                        if (original != null && (!original.effectiveValue().equals(after.effectiveValue()) || !Objects.equals(original.overrideValue(), after.overrideValue())))
                            differences.add(new net.methanium.veiled.network.view.setup.settings.MatchPresetSettingDifferenceView(after.id(), original.effectiveValue(), after.effectiveValue()));
                    }
                }
            }
            book = net.methanium.veiled.network.projection.reference.BookReferenceProjector.project(0, manager.content, configuration, Set.of(), rules, manager.rosterAnalysis);
        } catch (GameRuleException | VeiledOperationException failure) {
            var notice = failureNotice(failure, "error.veiled.setup.invalid_patch");
            error = notice.key();
            arguments = notice.arguments();
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Unexpected preview failure for operation {}", command.operationId(), failure);
            error = "error.veiled.setup.unexpected";
        }
        return new net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol.Result(manager.roomEpoch(), command.operationId(), request.editGeneration(),
            manager.roomPresence.rosterRevision(), settings, rosterView, book, publicSettings, differences, error,arguments);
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
        if (!manager.roomEpoch().equals(command.roomEpoch())
                || !SetupAuthority.mayEdit(manager.server, actor, true))
            return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.FORBIDDEN, "error.veiled.setup.unavailable"));
        var operation = new Operation(actor.getUUID(), command.operationId());
        String digest = digest(command);
        var previous = outcomes.get(operation);
        if (previous != null) return java.util.concurrent.CompletableFuture.completedFuture(previous.digest().equals(digest) ? previous.result()
            : result(command, Status.INVALID, "error.veiled.setup.operation_reused"));
        var pending = inFlight.get(operation);
        if (pending != null) return pending.digest().equals(digest) ? pending.completion()
            : java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.INVALID, "error.veiled.setup.operation_reused"));
        if (!manager.isWaitingOperational()) return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.NOT_WAITING, "error.veiled.setup.unavailable"));
        if (!allowRequest(actor.getUUID()))
            return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.INVALID, "error.veiled.setup.rate_limited"));
        if (command.expectedConfigRevision() != manager.configuration.waitingConfigRevision()
                || command.expectedEditorContextRevision() != manager.roomPresence.editorRevision()
                || command.patch().usesRosterContext() && command.expectedRosterRevision() != manager.roomPresence.rosterRevision())
            return java.util.concurrent.CompletableFuture.completedFuture(result(command, Status.CONFLICT, "error.veiled.setup.conflict"));
        SetupApplyResultPayload result;
        try {
            WaitingConfig candidate = candidate(command.patch());
            var completion = new java.util.concurrent.CompletableFuture<SetupApplyResultPayload>();
            inFlight.put(operation, new Pending(digest, completion));
            manager.configuration.commitWaitingConfig(candidate, command.operationId(), digest).whenComplete((ignored, failure) -> {
                var terminal = failure == null ? result(command, Status.APPLIED, "")
                    : result(command, Status.INVALID, "error.veiled.setup.storage_failed");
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
            result = new SetupApplyResultPayload(manager.roomEpoch(),command.operationId(),Status.INVALID,
                manager.configuration.waitingConfigRevision(),key,failure instanceof VeiledOperationException translated ? translated.translationArguments() : List.of());
        }
        // Transport/publication happens after this ledger entry. An acknowledgment failure cannot undo a commit.
        outcomes.put(operation, new Outcome(digest, result));
        while (outcomes.size() > 256) outcomes.remove(outcomes.keySet().iterator().next());
        return java.util.concurrent.CompletableFuture.completedFuture(result);
    }

    private boolean allowRequest(UUID actor) {
        long window = manager.server.getTickCount() / 20;
        if (!Objects.equals(windows.put(actor, window), window)) requests.put(actor, 0);
        return requests.merge(actor, 1, Integer::sum) <= 40;
    }

    WaitingConfig candidate(SetupPatch patch) {
        var candidate = manager.configuration().waitingConfig();
        int count = manager.connections.waitingParticipants().size();
        if (patch.matchPresetId() != null) {
            var preset = manager.matchPresets.require(patch.matchPresetId());
            candidate = new WaitingConfig(preset.mapId() == null ? candidate.mapId() : preset.mapId(),
                manager.rosterEditor.applyPreset(preset.rosterPresetId(), count), preset.gameOverrides());
        }
        if (patch.rosterPresetId() != null) candidate = candidate.withRoster(manager.rosterEditor.applyPreset(patch.rosterPresetId(), count));
        if (patch.map() != null) candidate = new WaitingConfig(patch.map().id(), candidate.roster(),
            patch.map().clearOverrides() ? GameConfigOverrides.none() : candidate.gameOverrides());
        if (patch.counts() != null) candidate = candidate.withRoster(manager.rosterEditor.setCounts(candidate.roster(), patch.counts()));
        if (patch.rolePool() != null) candidate = candidate.withRoster(switch (patch.rolePool()) {
            case ENABLE_ALL -> manager.rosterEditor.enableAll(candidate.roster());
            case DISABLE_ALL -> manager.rosterEditor.disableAll(candidate.roster());
        });
        for (var role : patch.roles()) candidate = candidate.withRoster(manager.rosterEditor.setRoleEnabled(candidate.roster(), role.id(), role.enabled()));
        var overrides = patch.resetAllOverrides() ? GameConfigOverrides.none() : candidate.gameOverrides();
        for (var change : patch.settings()) {
            var definition = GameSettingCatalog.require(change.setting());
            overrides = change.clear() ? definition.clearOverride(overrides) : definition.setOverride(overrides, change.value());
        }
        candidate = candidate.withGameOverrides(overrides);
        if (candidate.mapId() != null && manager.mapAdmin.hasActiveSessionFor(candidate.mapId()))
            throw VeiledOperationException.translated("error.veiled.map.finish_edit_before_overrides");
        manager.configuration.validateWaitingConfiguration(candidate);
        return candidate;
    }

    private SetupApplyResultPayload result(ApplySetupPayload command, Status status, String key) {
        return new SetupApplyResultPayload(manager.roomEpoch(), command.operationId(), status,
            manager.configuration.waitingConfigRevision(), key);
    }
    private String digest(ApplySetupPayload command) {
        var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), manager.server.registryAccess());
        try {
            ApplySetupPayload.CODEC.encode(buffer, command);
            return net.methanium.veiled.network.codec.cartography.CartographyCodec.hash(io.netty.buffer.ByteBufUtil.getBytes(buffer));
        } finally { buffer.release(); }
    }
    void disconnected(UUID actor) { windows.remove(actor); requests.remove(actor); }
}
