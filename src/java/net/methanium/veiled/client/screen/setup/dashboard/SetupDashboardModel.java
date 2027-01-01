package net.methanium.veiled.client.screen.setup.dashboard;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.screen.setup.settings.GameSettingDraft;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupOperations;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.network.payload.setup.roster.RolePoolOperation;
import net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPatch;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupArchetypeView;
import net.methanium.veiled.network.view.setup.roster.RoleSetupEntryView;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.methanium.veiled.network.view.setup.settings.GameSettingsView;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class SetupDashboardModel {
    private static SetupDashboardModel instance;
    private final UUID epoch;
    private final GameSettingDraft settings = new GameSettingDraft(this::edited, this::editable);
    private boolean revoked;
    private SetupSnapshotPayload base;
    private long rosterRevision = -1;
    private SetupPatch.MapSelection map;
    private String matchPreset, rosterPreset;
    private net.methanium.veiled.game.content.role.roster.model.RosterCounts counts;
    private RolePoolOperation pool;
    private final Map<String, Boolean> roles = new LinkedHashMap<>();
    private boolean resetAll;
    private record Checkpoint(SetupSnapshotPayload base, long rosterRevision, SetupPatch.MapSelection map,
            String matchPreset, String rosterPreset, net.methanium.veiled.game.content.role.roster.model.RosterCounts counts,
            RolePoolOperation pool, Map<String, Boolean> roles, boolean resetAll, GameSettingDraft.Snapshot settings) {}
    private Checkpoint presetUndo;
    private boolean stagingPreset;
    private final net.methanium.veiled.client.request.ReadRetryGate previewRetry =
        new net.methanium.veiled.client.request.ReadRetryGate(java.time.Duration.ofSeconds(1), java.time.Duration.ofSeconds(3));
    private long generation, sentGeneration = -1, previewAt, previewAttempt;
    private int previewAttempts;
    private UUID previewRequest;
    private SetupPreviewProtocol.Result preview;
    private Component error;
    private net.methanium.veiled.network.payload.match.StartMatchPayload pendingStart;
    private static final long APPLY_DELAY = 200_000_000L, APPLY_RETRY = 750_000_000L, ACKNOWLEDGEMENT_RETRY = 3_000_000_000L;
    private static final int MAX_CONFLICTS = 5;
    private final java.util.Set<String> held = new java.util.HashSet<>();
    private boolean withoutHeld;
    private long heldGeneration;
    private long applyAt, acknowledgeAt;
    private int conflicts;
    private SetupPatch beforePreset;
    private Runnable settle;
    private SetupDashboardModel(UUID epoch) { this.epoch = epoch; }
    public static SetupDashboardModel get() {
        var room = ClientRoomState.view(); UUID epoch = room == null ? null : room.roomEpoch();
        if (instance == null || !Objects.equals(instance.epoch, epoch)) instance = new SetupDashboardModel(epoch);
        return instance;
    }
    public static void clear() {
        if (instance != null) { instance.revoked = true; instance.pendingStart = null; instance.previewRequest = null; instance.resetEdits(); instance.preview = null; }
        instance = null;
    }
    private boolean authorized() {
        var room = ClientRoomState.view();
        return !revoked && room != null && room.capabilities().editSetup() && Objects.equals(epoch, room.roomEpoch());
    }
    /** A private lobby saves each edit as it is made. Dedicated setup keeps an explicit Apply. */
    public boolean immediate() {
        var room = ClientRoomState.view();
        return authorized() && room.mode() == net.methanium.veiled.network.view.setup.room.WaitingMode.PRIVATE_ROOM;
    }
    private boolean editable() {
        return immediate() ? !startPending() && ClientSetupSnapshotState.available() != null : authorized() && !busy();
    }
    /** Edits that can only be saved together with another change. */
    public java.util.Set<String> held() { return java.util.Set.copyOf(held); }
    public boolean saving() { return dirty() && !onlyHeld(); }
    private boolean onlyHeld() {
        return map == null && matchPreset == null && rosterPreset == null && counts == null && pool == null && roles.isEmpty()
            && !resetAll && heldGeneration == generation && !held.isEmpty() && held.containsAll(settings.changedIds());
    }
    public static void tick() {
        if (instance == null) return;
        if (instance.immediate()) instance.applyImmediately();
        else instance.previewIfDue();
    }

    private void applyImmediately() {
        long now = System.nanoTime();
        if (settle != null && !ClientSetupOperations.pending()) {
            settle.run();
            settle = null;
            refreshScreen();
        }
        if (ClientSetupOperations.awaitingAcknowledgment()) {
            if (now - acknowledgeAt >= 0) {
                acknowledgeAt = now + ACKNOWLEDGEMENT_RETRY;
                ClientSetupOperations.retry();
            }
            return;
        }
        if (!saving() || busy() || now - applyAt < 0 || !ClientSetupSnapshotState.revisionsCurrent()) return;

        var snapshot = ClientSetupSnapshotState.current();
        long sent = generation;
        boolean partial = withoutHeld;
        var attempted = java.util.Set.copyOf(settings.changedIds());
        acknowledgeAt = now + ACKNOWLEDGEMENT_RETRY;
        base = snapshot;
        ClientSetupOperations.apply(patch(partial ? held : java.util.Set.of()), snapshot, snapshot.configRevision(),
            result -> applied(result, sent, partial, attempted));
    }

    private void applied(SetupApplyResultPayload result, long sent, boolean partial, java.util.Set<String> attempted) {
        applyAt = System.nanoTime() + APPLY_RETRY;
        withoutHeld = false;
        switch (result.status()) {
            case APPLIED -> {
                conflicts = 0;
                applyAt = 0;
                // Keep showing the edit until the snapshot that contains it arrives.
                settle = () -> {
                    if (sent != generation) return;
                    if (partial) keepHeld();
                    else {
                        resetEdits();
                        error = null;
                    }
                };
            }
            case CONFLICT -> {
                if (++conflicts > MAX_CONFLICTS) rejectEdits(result);
            }
            case INVALID -> {
                if (java.util.Set.of("error.veiled.setup.rate_limited", "error.veiled.setup.saving").contains(result.errorKey())) break;
                var fresh = new java.util.HashSet<>(attempted);
                fresh.removeAll(held);
                if (!partial && !held.isEmpty() && (!fresh.isEmpty() || !onlySettings())) {
                    withoutHeld = true;
                    applyAt = 0;
                } else if (attempted.isEmpty()) {
                    rejectEdits(result);
                } else {
                    held.addAll(attempted);
                    heldGeneration = sent;
                    if (!onlySettings()) {
                        withoutHeld = !partial;
                        if (partial) dropAllButSettings();
                        applyAt = 0;
                    }
                    error = Component.translatable(result.errorKey(), result.errorArguments().toArray());
                }
            }
            default -> rejectEdits(result);
        }
        refreshScreen();
    }

    private boolean onlySettings() {
        return map == null && matchPreset == null && rosterPreset == null && counts == null && pool == null && roles.isEmpty() && !resetAll;
    }
    private void dropAllButSettings() {
        map = null; matchPreset = null; rosterPreset = null; counts = null; pool = null; roles.clear(); resetAll = false;
    }
    private void keepHeld() {
        dropAllButSettings();
        settings.retain(held);
        heldGeneration = generation;
    }
    private void rejectEdits(SetupApplyResultPayload result) {
        conflicts = 0;
        resetEdits();
        error = Component.translatable(result.errorKey(), result.errorArguments().toArray());
    }
    public void discardSetting(String id) {
        settings.retain(settings.changedIds().stream().filter(changed -> !changed.equals(id)).collect(java.util.stream.Collectors.toSet()));
        held.clear();
        error = null;
        generation++;
        applyAt = 0;
    }
    public boolean busy() { return pendingStart != null || ClientSetupOperations.pending() || net.methanium.veiled.client.hosting.ClientHostedMapSelection.get().busy(); }
    public boolean startPending() { return pendingStart != null; }
    public void start(RoomView reviewed) {
        var room = ClientRoomState.view();
        if (!authorized() || room == null || !room.capabilities().startMatch()) return;
        if (pendingStart != null) { ClientPlayNetworking.send(pendingStart); return; }
        var snapshot = ClientSetupSnapshotState.available();
        if (dirty() || busy() || snapshot == null || !ClientSetupSnapshotState.revisionsCurrent() || !snapshot.matchSetup().ready()) return;
        pendingStart = new net.methanium.veiled.network.payload.match.StartMatchPayload(epoch, UUID.randomUUID(), snapshot.revision(),
            reviewed == null ? snapshot.configRevision() : reviewed.configRevision(), reviewed == null ? null : reviewed.readyToken(),
            reviewed == null ? -1 : reviewed.roster().revision());
        ClientPlayNetworking.send(pendingStart); generation++;
    }
    public static void startResult(SetupApplyResultPayload result) {
        if (instance == null || instance.pendingStart == null || !instance.pendingStart.roomEpoch().equals(result.roomEpoch())
                || !instance.pendingStart.operationId().equals(result.operationId())) return;
        instance.pendingStart = null;
        if (result.status() != SetupApplyResultPayload.Status.APPLIED) instance.error = Component.translatable(result.errorKey(),result.errorArguments().toArray());
        instance.generation++; refreshScreen();
    }
    public long revision() { return generation; }
    public GameSettingDraft settingsDraft() { return settings; }

    public boolean dirty() { return map != null || matchPreset != null || rosterPreset != null || counts != null || pool != null || !roles.isEmpty() || resetAll || !settings.empty(); }
    public Component changedAreas() {
        var areas = new java.util.ArrayList<Component>();
        if (matchPreset != null) areas.add(Component.translatable("screen.veiled.dashboard.presets"));
        if (map != null) areas.add(Component.translatable("screen.veiled.dashboard.map"));
        if (rosterPreset != null || counts != null || pool != null || !roles.isEmpty())
            areas.add(Component.translatable("screen.veiled.dashboard.roles"));
        if (resetAll || !settings.empty()) areas.add(Component.translatable("screen.veiled.dashboard.rules"));
        var text = Component.empty();
        for (var area : areas) {
            if (!text.getString().isEmpty()) text.append(", ");
            text.append(area);
        }
        return text;
    }
    public Component error() { return error; }
    public SetupPreviewProtocol.Result preview() { return preview != null && preview.editGeneration() == generation ? preview : null; }
    public GameSettingsView settingsView() {
        var projected = preview();
        return projected != null && projected.settings() != null ? projected.settings()
            : ClientSetupSnapshotState.settings();
    }
    public RosterSetupView rosterView() {
        var projected = preview();
        return projected != null && projected.roster() != null ? projected.roster() : ClientSetupSnapshotState.roster();
    }
    public Component editBlockedReason() {
        if (!authorized()) {
            return Component.translatable("error.veiled.setup.unavailable");
        }
        if (immediate()) return editable() ? null : Component.translatable("screen.veiled.setup.loading");
        if (busy()) {
            return Component.translatable(ClientSetupOperations.phase() == ClientSetupOperations.Phase.WAITING_FOR_SNAPSHOT
                ? "screen.veiled.setup.synchronizing" : "screen.veiled.setup.operation_pending");
        }
        if (ClientSetupSnapshotState.available() == null
                || !dirty() && !ClientSetupSnapshotState.revisionsCurrent()) {
            return Component.translatable("screen.veiled.setup.loading");
        }
        return null;
    }

    public boolean enabled(RoleSetupEntryView entry) {
        if (roles.containsKey(entry.role().id())) return roles.get(entry.role().id());
        if (pool != null) return pool == RolePoolOperation.ENABLE_ALL;
        return entry.enabled();
    }
    public int count(net.methanium.veiled.game.content.role.definition.RoleArchetype archetype) {
        if (counts != null) return counts.get(archetype);
        var view = rosterView();
        return view == null ? 0 : view.archetypes().stream().filter(a -> a.archetype().equals(archetype.name())).mapToInt(RoleSetupArchetypeView::configuredCount).findFirst().orElse(0);
    }
    public String mapId() {
        if (map != null) return map.id();
        var projected = preview();
        if (projected != null && projected.settings() != null) return projected.settings().mapId();
        var snapshot = ClientSetupSnapshotState.current(); return snapshot == null ? null : snapshot.matchSetup().selectedMapId();
    }
    public void stage(SetupPatch patch) {
        if (immediate() ? !editable() : !authorized() || busy()) return;
        if (immediate()) {
            stagingPreset = patch.matchPresetId() != null || patch.rosterPresetId() != null;
            // A second click before the first was saved keeps the setup from before both.
            if (stagingPreset && (beforePreset == null || !dirty())) beforePreset = currentSetup();
        } else if (patch.matchPresetId() != null) {
            presetUndo = new Checkpoint(base, rosterRevision, map, matchPreset, rosterPreset, counts, pool,
                Map.copyOf(roles), resetAll, settings.snapshot());
            stagingPreset = true;
        }
        if (patch.matchPresetId() != null) { resetEdits(); matchPreset = patch.matchPresetId(); }
        if (patch.rosterPresetId() != null) { rosterPreset = patch.rosterPresetId(); counts = null; pool = null; roles.clear(); }
        if (patch.map() != null) { map = patch.map(); if (map.clearOverrides()) settings.clear(); }
        if (patch.counts() != null) counts = patch.counts();
        if (patch.rolePool() != null) { pool = patch.rolePool(); roles.clear(); }
        for (var role : patch.roles()) roles.put(role.id(), role.enabled());
        if (patch.resetAllOverrides()) { resetAll = true; settings.clear(); }
        for (var change : patch.settings()) { if (change.clear()) settings.reset(change.setting()); else settings.edit(change.setting(), change.value()); }
        edited(); stagingPreset = false; refreshScreen();
    }
    private void edited() {
        if (!stagingPreset) { presetUndo = null; beforePreset = null; }
        if (base == null) base = ClientSetupSnapshotState.current();
        if (base != null && rosterRevision < 0) rosterRevision = base.rosterRevision();
        generation++; previewAt = System.nanoTime() + 250_000_000L; preview = null;
        applyAt = System.nanoTime() + APPLY_DELAY;
        if (held.isEmpty()) error = null;
    }

    /** The saved setup as one change, so that a preset can be undone after it was applied. */
    private SetupPatch currentSetup() {
        var roster = ClientSetupSnapshotState.roster();
        var saved = ClientSetupSnapshotState.settings();
        if (roster == null || saved == null || dirty()) return null;
        return new SetupPatch(null, null, null, new net.methanium.veiled.game.content.role.roster.model.RosterCounts(
                count(net.methanium.veiled.game.content.role.definition.RoleArchetype.VILLAGER),
                count(net.methanium.veiled.game.content.role.definition.RoleArchetype.BURDENER),
                count(net.methanium.veiled.game.content.role.definition.RoleArchetype.ACCOMPLICE),
                count(net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR),
                count(net.methanium.veiled.game.content.role.definition.RoleArchetype.NEUTRAL)), null,
            roster.roles().stream().map(role -> new SetupPatch.RoleChange(role.role().id(), role.enabled())).toList(), true,
            saved.settings().stream().filter(net.methanium.veiled.network.view.setup.settings.GameSettingEntryView::overridden)
                .map(entry -> new net.methanium.veiled.network.payload.setup.settings.ApplyGameSettingOverridesPayload.Change(
                    entry.id(), false, entry.inputValue())).toList());
    }
    public static void observe(SetupSnapshotPayload snapshot) {
        if (instance == null || !Objects.equals(instance.epoch, snapshot.roomEpoch()) || instance.immediate()) return;
        if (instance.dirty() && snapshot.rosterRevision() != instance.rosterRevision) {
            instance.presetUndo = null;
            instance.rosterRevision = snapshot.rosterRevision();
            instance.generation++; instance.preview = null;
            instance.previewAt = System.nanoTime() + 250_000_000L;
        }
        if (instance.dirty() && instance.base != null && (snapshot.configRevision() != instance.base.configRevision()
                || snapshot.editorContextRevision() != instance.base.editorContextRevision())) {
            instance.presetUndo = null;
            instance.error = Component.translatable("error.veiled.setup.conflict");
            instance.generation++; instance.preview = null;
        }
    }
    private SetupPatch patch() { return patch(java.util.Set.of()); }
    private SetupPatch patch(java.util.Set<String> excluded) {
        return new SetupPatch(map, matchPreset, rosterPreset, counts, pool,
            roles.entrySet().stream().map(e -> new SetupPatch.RoleChange(e.getKey(), e.getValue())).toList(), resetAll,
            settings.changes().stream().filter(change -> !excluded.contains(change.setting())).toList());
    }
    private void previewIfDue() {
        if (!authorized() || !dirty() || busy() || base == null || System.nanoTime() - previewAt < 0 || !settings.valid()) return;
        var current = ClientSetupSnapshotState.current();
        if (current == null || current.configRevision() != base.configRevision()
                || current.editorContextRevision() != base.editorContextRevision()) return;
        if (sentGeneration != generation) {
            sentGeneration = generation;
            previewAttempts = 0;
            previewRetry.restart();
        } else if (previewRetry.expired(previewAttempt)) {
            retryPreview("error.veiled.setup.unexpected");
        }
        if (!previewRetry.due()) return;
        previewAttempt = previewRetry.begin();
        previewAttempts++;
        previewRequest = UUID.randomUUID();
        try {
            ClientPlayNetworking.send(new SetupPreviewProtocol.Request(new ApplySetupPayload(epoch, previewRequest,
                base.configRevision(), base.editorContextRevision(), current.rosterRevision(), patch()), generation));
        } catch (RuntimeException failure) {
            retryPreview("error.veiled.setup.unexpected");
        }
    }

    private void retryPreview(String errorKey) {
        previewRequest = null;
        error = Component.translatable(errorKey);
        if (previewAttempts >= 4) previewRetry.stop();
        else previewRetry.retry(previewAttempt);
        refreshScreen();
    }

    public static void receive(SetupPreviewProtocol.Result result) {
        if (instance == null || !Objects.equals(instance.epoch, result.epoch()) || !Objects.equals(instance.previewRequest, result.requestId())
                || instance.generation != result.editGeneration() || !instance.previewRetry.owns(instance.previewAttempt)) return;
        var room = ClientRoomState.view();
        if ("error.veiled.setup.rate_limited".equals(result.errorKey())
                || "error.veiled.setup.unexpected".equals(result.errorKey())) {
            instance.retryPreview(result.errorKey());
            return;
        }
        if (result.errorKey().isEmpty() && (room == null || room.rosterRevision() != result.rosterRevision())) {
            instance.retryPreview("error.veiled.setup.unexpected");
            return;
        }
        instance.previewRetry.stop();
        instance.previewRequest = null;
        instance.preview = result;
        instance.error = result.errorKey().isEmpty() ? null : Component.translatable(result.errorKey(), result.errorArguments().toArray());
        refreshScreen();
    }
    public Component startBlock(SetupSnapshotPayload snapshot) {
        if (busy()) return Component.translatable("screen.veiled.setup.operation_pending");
        if (dirty()) return Component.translatable("screen.veiled.dashboard.apply_before_start");
        if (snapshot == null || !ClientSetupSnapshotState.revisionsCurrent())
            return Component.translatable("screen.veiled.setup.loading");
        if (!snapshot.matchSetup().ready()) return snapshot.matchSetup().issues().stream()
            .filter(issue -> issue.severity() == net.methanium.veiled.map.validation.IssueSeverity.ERROR)
            .findFirst().map(MatchSetupIssueText::message).orElse(Component.translatable("error.veiled.match.start_blocked"));
        return null;
    }

    public boolean canApply() { return authorized() && dirty() && !busy() && settings.valid() && error == null && preview() != null && base != null; }
    public void apply() {
        if (!canApply()) return;
        presetUndo = null;
        var current = ClientSetupSnapshotState.current();
        if (current == null || current.rosterRevision() != preview().rosterRevision()) return;
        ClientSetupOperations.apply(patch(), current, base.configRevision(), result -> {
            if (result.status() == SetupApplyResultPayload.Status.APPLIED) {
                resetEdits(); base = null; preview = null; error = null; generation++; refreshScreen();
            }
            else { error = Component.translatable(result.errorKey(),result.errorArguments().toArray()); refreshScreen(); }
        });
        refreshScreen();
    }
    public void discard() {
        if (busy()) return;
        presetUndo = null;
        resetEdits(); base = null; preview = null; error = null; generation++; refreshScreen();
    }
    private void resetEdits() { map = null; matchPreset = null; rosterPreset = null; counts = null; pool = null; roles.clear(); resetAll = false; settings.clear(); held.clear(); withoutHeld = false; rosterRevision = -1; }
    public boolean canUndoPreset() {
        return immediate() ? beforePreset != null && !busy() && !saving() : presetUndo != null && authorized() && !busy();
    }
    public void undoPreset() {
        if (!canUndoPreset()) return;
        if (immediate()) {
            var restored = beforePreset;
            beforePreset = null;
            resetEdits();
            stage(restored);
            return;
        }
        var saved = presetUndo; presetUndo = null;
        base = saved.base(); rosterRevision = saved.rosterRevision(); map = saved.map();
        matchPreset = saved.matchPreset(); rosterPreset = saved.rosterPreset(); counts = saved.counts();
        pool = saved.pool(); roles.clear(); roles.putAll(saved.roles()); resetAll = saved.resetAll();
        settings.restore(saved.settings());
        generation++; sentGeneration = -1; previewRequest = null; preview = null; error = null;
        previewAt = System.nanoTime() + 250_000_000L;
        refreshScreen();
    }
    private static void refreshScreen() {
        var client = Minecraft.getInstance();
        var active = client.gui.screen();
        if (active instanceof net.methanium.veiled.client.screen.LiveVeiledScreen) {
            net.methanium.veiled.client.session.ClientUiRefresh.request(client,
                java.util.Set.of(net.methanium.veiled.client.session.UiDomain.SETUP));
        } else if (active instanceof MatchSetupViewConsumer consumer) {
            consumer.refreshFromMatchSetup();
        }
    }
}
