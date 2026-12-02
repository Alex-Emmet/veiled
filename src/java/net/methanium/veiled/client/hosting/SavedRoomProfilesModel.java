package net.methanium.veiled.client.hosting;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.RoomProfileRepository;

final class SavedRoomProfilesModel {
    record Saved(RoomProfileRepository.Profile profile, String release, InstalledMapSelection selection,
                 String mapName, String incompatibility) {
        Saved renamed(RoomProfileRepository.Profile renamed) {
            return new Saved(renamed, release, selection, mapName, incompatibility);
        }
    }
    record Loaded(List<Saved> profiles, boolean partial) {}
    private final RoomProfileRepository repository;

    SavedRoomProfilesModel(UUID account) {
        repository = new RoomProfileRepository(PrivateHosting.storageRoot().resolve("profiles").resolve(account.toString()));
    }
    Loaded load() throws Exception {
        var result = new ArrayList<Saved>();
        boolean partial = false;
        var installed = PrivateHosting.packages().installed();
        for (var profile : repository.list()) {
            try {
                var state = new HostedRoomStateStore(repository.path(profile).resolve("room.json")).load();
                var exact = installed.stream().filter(value -> value.selection().equals(state.selection())
                    && value.releaseId().equals(state.releaseId())).findFirst().orElse(null);
                String incompatibility = null;
                if (exact != null) {
                    var required = exact.compatibility();
                    var current = HostCompatibility.current(required.requiredStemIds());
                    if (!required.canLoadOn(current)) incompatibility = required.mismatches(current).getFirst().category();
                }
                result.add(new Saved(profile, state.releaseId(), state.selection(),
                    exact == null ? null : exact.displayName(), incompatibility));
            } catch (Exception failure) {
                partial = true;
                result.add(new Saved(profile, null, null, null, null));
            }
        }
        return new Loaded(List.copyOf(result), partial);
    }
    RoomProfileRepository.Profile rename(UUID id, String value) throws Exception { return repository.rename(id, value); }
}
