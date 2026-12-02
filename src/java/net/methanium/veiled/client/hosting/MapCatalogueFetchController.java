package net.methanium.veiled.client.hosting;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.PublishedCatalogue;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.client.setup.ClientRoomState;

public final class MapCatalogueFetchController implements AutoCloseable {
    public enum Installation { REMOTE, INSTALLED_UNVERIFIED, INSTALLED_VALID, INSTALLED_DAMAGED }
    private record Catalogue(PublishedCatalogue.FamilyPage page, LocalInventory local, MapFamily selectedFamily,
                             String warning, Throwable remoteFailure) {}
    private record LocalInventory(List<MapRelease> releases, Map<String, Installation> installed, Map<String, MapFamilyKey> provenance) {}
    private final MapCatalogueModel model = new MapCatalogueModel();
    private final net.methanium.veiled.client.request.ReadRetryGate gate = new net.methanium.veiled.client.request.ReadRetryGate(net.methanium.veiled.client.request.ReadRecoveryTiming.DEFAULT.retryInterval(), net.methanium.veiled.client.request.ReadRecoveryTiming.DEFAULT.catalogueDeadline());
    private long generation, attemptId;
    private net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.CancellableSubmission<Catalogue> submissionHandle;
    private CompletableFuture<?> workerFinished = CompletableFuture.completedFuture(null);
    private net.methanium.veiled.hosting.transport.OwnedResources workResources;
    private LocalInventory localInventory;
    private List<MapFamily> acceptedFamilies = List.of();
    private String cursor, previousCursor, nextCursor;
    private int pageTurn;
    private long pageRevision;
    private Map<String,Installation> installed = Map.of();
    private String warning = "hosting.veiled.loading_maps";
    private String selectedId;
    private net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection selectedSelection;
    private boolean selectedFromCatalogue;
    private net.methanium.veiled.client.session.ClientRoomSession.Token owner;
    private UUID epoch;
    private boolean room, loading, closed, started, refreshLocalPending, notifyPending;
    private Runnable listener = () -> {};
    public MapCatalogueModel model() { return model; }
    public Map<String,Installation> installed() { return installed; }
    public String warning() { return warning; }
    public long pageRevision() { return pageRevision; }
    public boolean hasPreviousPage() { return !loading && pageTurn == 0 && cursor != null; }
    public boolean hasNextPage() { return !loading && pageTurn == 0 && nextCursor != null; }
    public void turnPage(boolean forward) {
        if (forward ? !hasNextPage() : !hasPreviousPage()) return;
        pageTurn = forward ? 1 : -1;
        gate.restart();
    }
    public String selectedId() { return selectedId; }
    public net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection selectedSelection() { return selectedSelection; }
    public boolean selectedFromCatalogue() { return selectedFromCatalogue; }
    public void select(String id, net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection selection, boolean remote) {
        model.retainChoice(id);
        selectedId = id; selectedSelection = selection; selectedFromCatalogue = remote;
    }
    public void start(boolean room, Runnable listener) {
        this.listener = listener;
        if (started) { notifyPending = true; return; }
        started = true; this.room = room;
        if (room) { owner = net.methanium.veiled.client.session.ClientRoomSession.token(); var view = ClientRoomState.view(); epoch = view == null ? null : view.roomEpoch(); }
        ClientCatalogueWorkflows.add(this); gate.restart();
    }
    void detach(Runnable listener) {
        if (this.listener == listener) this.listener = () -> {};
    }
    public boolean roomSelection() { return room; }
    boolean owns(net.methanium.veiled.client.session.ClientRoomSession.Token token, UUID roomEpoch) {
        return started && !closed && room && Objects.equals(owner, token) && Objects.equals(epoch, roomEpoch);
    }
    public void refreshLocal() {
        localInventory = null;
        if (loading) refreshLocalPending = true;
        else if (!gate.enabled()) gate.restart();
    }
    private void notifyListener() { listener.run(); }
    private void load() {
        if (loading || !gate.due() || !workerFinished.isDone()) return;
        loading = true;
        long attempt = gate.begin();
        attemptId = attempt;
        var resources = new net.methanium.veiled.hosting.transport.OwnedResources();
        workResources = resources;
        long request=++generation;
        var work=net.methanium.veiled.client.diagnostics.ClientDiagnostics.beginWork();
        LocalInventory cached = localInventory;
        int turn = pageTurn;
        String requested = turn > 0 ? nextCursor : turn < 0 ? previousCursor : cursor;
        String pinnedId = selectedId;
        var pinnedSelection = selectedSelection;
        var submission = PrivateHosting.content().submitCancellable(() -> {
            var local = cached == null ? localInventory() : cached;
            var page = new PublishedCatalogue.FamilyPage(List.of(), null, null);
            MapFamily pinned = null;
            String warning="hosting.veiled.choose_map";
            Throwable remoteFailure=null;
            if (PrivateHosting.configuration().catalogueBaseUri()!=null) {
                try (var catalogue = new PublishedCatalogue(PrivateHosting.configuration().catalogueBaseUri())) {
                    resources.own(catalogue);
                    var remote = catalogue.familyPage(requested, HostCompatibility.current(List.of("minecraft:overworld")));
                    var accepted=new ArrayList<MapFamily>();
                    for (var family : remote.rows()) {
                        var release = family.releases().getFirst().release();
                        try {
                            rememberProvenance(local, family, release);
                            accepted.add(family);
                            if (release.releaseId().equals(pinnedId) && release.selection().equals(pinnedSelection)) pinned = family;
                        } catch (java.io.IOException invalid) {
                            warning = "hosting.veiled.provenance_conflict";
                        }
                    }
                    if (pinned == null && pinnedId != null && pinnedSelection != null) {
                        var family = catalogue.familyForRelease(pinnedId);
                        if (family != null) {
                            var release = family.releases().getFirst().release();
                            if (release.selection().equals(pinnedSelection)) {
                                try {
                                    rememberProvenance(local, family, release);
                                    pinned = family;
                                } catch (java.io.IOException invalid) {
                                    warning = "hosting.veiled.provenance_conflict";
                                }
                            }
                        }
                    }
                    page = new PublishedCatalogue.FamilyPage(List.copyOf(accepted), remote.previousCursor(), remote.nextCursor());
                } catch (Exception failure) { warning="hosting.veiled.catalogue_offline"; remoteFailure=failure; }
            }
            return new Catalogue(page, local, pinned, warning, remoteFailure);
        }, resources::close);
        submissionHandle = submission;
        workerFinished = submission.workerFinished();
        submission.completion().whenComplete((catalogue,failure) -> {
            var cause=net.methanium.veiled.client.diagnostics.WorkOutcome.unwrap(failure);
            if(cause==null && catalogue!=null)cause=catalogue.remoteFailure();
            net.methanium.veiled.client.diagnostics.ClientDiagnostics.completeWork(net.methanium.veiled.debug.client.DiagnosticStage.MAP_CATALOGUE_LOOKUP,work,
                catalogue==null?0:catalogue.page().rows().size(),net.methanium.veiled.client.diagnostics.WorkOutcome.of(cause),
                net.methanium.veiled.debug.client.DiagnosticFailurePoint.MAP_CATALOGUE_LOOKUP,cause);
            net.minecraft.client.Minecraft.getInstance().execute(() -> {
            if (request!=generation || closed || !gate.owns(attempt)) return;
            if (!ownsFlow()) { close(); return; }
            submissionHandle = null;
            loading = false;
            workResources = null;
            boolean remoteFailed = failure != null || catalogue == null || catalogue.remoteFailure() != null;
            if (remoteFailed) gate.retry(attempt); else gate.stop();
            pageTurn = 0;
            if (failure != null || catalogue == null) { warning = acceptedFamilies.isEmpty() ? "hosting.veiled.catalogue.retrying" : "hosting.veiled.catalogue.cached_retrying"; notifyListener(); }
            else {
                localInventory = refreshLocalPending ? null : catalogue.local();
                if (!remoteFailed) {
                    if (turn != 0) pageRevision++;
                    cursor = requested;
                    previousCursor = catalogue.page().previousCursor();
                    nextCursor = catalogue.page().nextCursor();
                    acceptedFamilies = catalogue.page().rows();
                    if (Objects.equals(pinnedId, selectedId) && Objects.equals(pinnedSelection, selectedSelection)) {
                        model.choose(catalogue.selectedFamily());
                        if (catalogue.selectedFamily() != null && acceptedFamilies.stream().anyMatch(
                                family -> family.key().equals(catalogue.selectedFamily().key()))) {
                            selectedFromCatalogue = true;
                        }
                    }
                } else if (catalogue.remoteFailure() instanceof PublishedCatalogue.RevisionChanged) {
                    cursor = previousCursor = nextCursor = null;
                    acceptedFamilies = List.of();
                    pageRevision++;
                }
                model.update(acceptedFamilies, cursor == null ? catalogue.local().releases() : List.of(), catalogue.local().provenance());
                installed = catalogue.local().installed();
                warning = remoteFailed ? (acceptedFamilies.isEmpty() ? "hosting.veiled.catalogue.retrying" : "hosting.veiled.catalogue.cached_retrying") : catalogue.warning();
                notifyListener();
            }
            if (refreshLocalPending) { refreshLocalPending = false; if (!gate.enabled()) gate.restart(); }
            });
        });
    }

    private static LocalInventory localInventory() throws java.io.IOException {
        var releases = PrivateHosting.packages().installed();
        var states = new HashMap<String, Installation>();
        var provenance = new HashMap<String, MapFamilyKey>();
        for (var release : releases) {
            String digest = release.selection().archiveSha256();
            var expected = HostCompatibility.current(release.compatibility().requiredStemIds());
            var state = Installation.INSTALLED_UNVERIFIED;
            if (release.compatibility().canLoadOn(expected)) {
                try (var lease = PrivateHosting.packages().acquire(release.selection(), expected)) {
                    state = Installation.INSTALLED_VALID;
                } catch (java.io.IOException | RuntimeException damaged) {
                    state = Installation.INSTALLED_DAMAGED;
                }
            }
            states.put(digest, state);
            try {
                var pinned = PrivateHosting.packages().provenance(release);
                if (pinned != null) provenance.put(digest, pinned.family());
            } catch (java.io.IOException invalid) {
                net.methanium.veiled.Veiled.LOGGER.debug("Installed map provenance could not be loaded for {}", release.releaseId(), invalid);
            }
        }
        return new LocalInventory(releases, Map.copyOf(states), Map.copyOf(provenance));
    }

    private static void rememberProvenance(LocalInventory local, MapFamily family, MapRelease release) throws java.io.IOException {
        if (!local.installed().containsKey(release.selection().archiveSha256())) return;
        var installed = PrivateHosting.packages().installed(release.selection());
        if (!release.equals(installed)) throw new java.io.IOException("Installed release descriptor differs from catalogue provenance");
        PrivateHosting.packages().rememberProvenance(family, release);
    }

    private boolean ownsFlow() {
        if (closed) return false;
        if (!room) return net.minecraft.client.Minecraft.getInstance().player == null;
        var view = ClientRoomState.view();
        return view != null && view.capabilities().editSetup()
            && Objects.equals(owner, net.methanium.veiled.client.session.ClientRoomSession.token())
            && Objects.equals(epoch, view.roomEpoch());
    }
    void tick() {
        if (!ownsFlow()) { close(); return; }
        if (notifyPending) { notifyPending = false; notifyListener(); }
        if (gate.expired(attemptId)) {
            gate.retry(attemptId); generation++; loading = false;
            pageTurn = 0;
            var submission = submissionHandle; submissionHandle = null;
            if (submission != null) submission.cancel();
            warning = acceptedFamilies.isEmpty() ? "hosting.veiled.catalogue.retrying" : "hosting.veiled.catalogue.cached_retrying"; notifyListener();
        }
        if (gate.due()) load();
    }
    @Override public void close() {
        if (closed) return;
        closed = true; gate.stop(); generation++; loading = false;
        var submission = submissionHandle; submissionHandle = null;
        if (submission != null) submission.cancel();
        if (workResources != null) workResources.close();
        workResources = null; listener = () -> {};
        ClientCatalogueWorkflows.remove(this);
    }
}
