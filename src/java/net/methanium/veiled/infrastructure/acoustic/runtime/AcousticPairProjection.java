package net.methanium.veiled.infrastructure.acoustic.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.spatial.acoustic.AcousticVoiceMix;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.acoustic.search.AcousticFieldKey;
import net.methanium.veiled.infrastructure.acoustic.search.IndexedAcousticDistanceField;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

record AcousticPairProjection(Set<UUID> participants, Set<UUID> audience, List<Branch> source,
        List<Branch> target, Map<AcousticFieldKey, IndexedAcousticDistanceField> fields, Terminal terminal) {
    private static final int SPEAKERS_PER_PAGE = 32;
    private static final int PAIR_BYTES = 160;
    private static final int ROW_BYTES = 256;

    record Terminal(int clearCost, int outerCost, double farAlpha, double progress) {}
    record Endpoint(AcousticLocation location, AcousticRoomId room) {}
    record Branch(AcousticListeningProfile profile, int budget, boolean sameRoom,
            Map<UUID, Endpoint> endpoints, Set<UUID> listeners, Map<UUID, AcousticFieldKey> keys) {
        Branch {
            endpoints = Map.copyOf(endpoints);
            listeners = Set.copyOf(listeners);
            keys = Map.copyOf(keys);
        }
    }

    AcousticPairProjection {
        participants = Set.copyOf(participants);
        audience = Set.copyOf(audience);
        source = List.copyOf(source);
        target = List.copyOf(target);
        // The capture holds immutable fields until projection stops, even if the cache evicts them.
        fields = Map.copyOf(fields);
    }

    AcousticPairProjection withFields(Map<AcousticFieldKey, IndexedAcousticDistanceField> available) {
        return new AcousticPairProjection(participants, audience, source, target, available, terminal);
    }

    AcousticVoiceSnapshot retain(AcousticVoiceSnapshot previous,
            java.util.function.Predicate<IndexedAcousticDistanceField> valid) {
        var audible = new HashMap<UUID, Set<UUID>>();
        var mixes = new HashMap<UUID, Map<UUID, AcousticVoiceMix>>();
        var pending = new HashSet<>(previous.pendingProfiles());
        previous.audible().forEach((speaker, listeners) -> {
            var retained = new HashSet<UUID>();
            for (var listener : listeners) {
                var profile = participants.contains(listener)
                    ? AcousticListeningProfile.PARTICIPANT : AcousticListeningProfile.OBSERVER;
                if (valid(source, speaker, listener, valid)
                        && (terminal == null || terminal.progress() == 0 || valid(target, speaker, listener, valid))) {
                    retained.add(listener);
                } else pending.add(new AcousticSourceProfile(speaker, profile));
            }
            if (retained.isEmpty()) return;
            audible.put(speaker, retained);
            var row = new HashMap<UUID, AcousticVoiceMix>();
            previous.mixes().getOrDefault(speaker, Map.of()).forEach((listener, mix) -> {
                if (retained.contains(listener)) row.put(listener, mix);
            });
            if (!row.isEmpty()) mixes.put(speaker, row);
        });
        return new AcousticVoiceSnapshot(previous.participants(), audible, pending, mixes, previous.terminalDistance());
    }

    private boolean valid(List<Branch> branches, UUID speaker, UUID listener,
            java.util.function.Predicate<IndexedAcousticDistanceField> valid) {
        for (var branch : branches) {
            if (!branch.listeners().contains(listener)) continue;
            var key = branch.keys().get(speaker);
            var field = key == null ? null : fields.get(key);
            return field != null && valid.test(field);
        }
        return false;
    }

    boolean ready() {
        return ready(source) && (terminal == null || terminal.progress() == 0 || ready(target));
    }

    private boolean ready(List<Branch> branches) {
        return branches.stream().flatMap(branch -> branch.keys().values().stream()).allMatch(fields::containsKey);
    }

    static Map<UUID, Endpoint> captureEndpoints(AcousticTopology topology, Map<UUID, AcousticLocation> locations, boolean sameRoom) {
        var endpoints = new HashMap<UUID, Endpoint>();
        locations.forEach((id, location) -> endpoints.put(id,
            new Endpoint(location, sameRoom ? topology.roomAt(location.pos()) : null)));
        return endpoints;
    }

    private record Page(Map<UUID, Set<UUID>> audible, Map<UUID, Map<UUID, AcousticVoiceMix>> mixes, long bytes) {}

    AcousticVoiceSnapshot project(long allowance, BooleanSupplier cancelled) {
        var pending = new HashSet<AcousticSourceProfile>();
        collectPending(source, pending);
        if (terminal != null && terminal.progress() > 0) collectPending(target, pending);

        long remaining = allowance - 256L - 64L * (participants.size() + (long) pending.size());
        if (remaining < 0) return null;
        var speakers = audience.stream().sorted().toList();
        var audible = new HashMap<UUID, Set<UUID>>();
        var mixes = new HashMap<UUID, Map<UUID, AcousticVoiceMix>>();
        for (int start = 0; start < speakers.size(); start += SPEAKERS_PER_PAGE) {
            int end = Math.min(speakers.size(), start + SPEAKERS_PER_PAGE);
            var page = projectPage(speakers.subList(start, end), speakers, pending, remaining, cancelled);
            if (page == null) return null;
            remaining -= page.bytes();
            audible.putAll(page.audible());
            mixes.putAll(page.mixes());
        }
        return new AcousticVoiceSnapshot(participants, audible, pending, mixes, terminal == null ? 0 : terminal.outerCost());
    }

    private Page projectPage(List<UUID> speakers, List<UUID> audience, Set<AcousticSourceProfile> pending,
            long allowance, BooleanSupplier cancelled) {
        var audible = new HashMap<UUID, Set<UUID>>();
        var mixes = new HashMap<UUID, Map<UUID, AcousticVoiceMix>>();
        long bytes = 0;
        for (var speaker : speakers) {
            if (cancelled.getAsBoolean()) return null;
            var listeners = new HashSet<UUID>();
            var speakerMixes = new HashMap<UUID, AcousticVoiceMix>();
            boolean participantPending = pending.contains(new AcousticSourceProfile(speaker, AcousticListeningProfile.PARTICIPANT));
            boolean observerPending = pending.contains(new AcousticSourceProfile(speaker, AcousticListeningProfile.OBSERVER));
            for (var listener : audience) {
                if (speaker.equals(listener)) continue;
                boolean participant = participants.contains(listener);
                if (participant ? participantPending : observerPending) continue;
                int sourceCost = cost(source, speaker, listener, terminal == null);
                if (terminal == null && sourceCost < 0) continue;
                AcousticVoiceMix mix = null;
                if (terminal != null) {
                    int targetCost = cost(target, speaker, listener, false);
                    if (sourceCost < 0 && targetCost < 0) continue;
                    int limit = participant ? AcousticListeningProfile.PARTICIPANT.maxCost() : AcousticListeningProfile.OBSERVER.maxCost();
                    mix = new AcousticVoiceMix(sourceCost, limit, targetCost, terminal.clearCost(),
                        terminal.outerCost(), terminal.farAlpha(), terminal.progress());
                    if (mix.gain() <= 0) continue;
                }
                bytes += listeners.isEmpty() ? ROW_BYTES + PAIR_BYTES : PAIR_BYTES;
                if (bytes > allowance) return null;
                listeners.add(listener);
                if (mix != null) speakerMixes.put(listener, mix);
            }
            if (!listeners.isEmpty()) audible.put(speaker, listeners);
            if (!speakerMixes.isEmpty()) mixes.put(speaker, speakerMixes);
        }
        return new Page(audible, mixes, bytes);
    }

    private void collectPending(List<Branch> branches, Set<AcousticSourceProfile> pending) {
        for (var branch : branches) {
            branch.keys().forEach((speaker, key) -> {
                if (!fields.containsKey(key)) pending.add(new AcousticSourceProfile(speaker, branch.profile()));
            });
        }
    }

    private int cost(List<Branch> branches, UUID speaker, UUID listener, boolean includeLimit) {
        for (var branch : branches) {
            if (!branch.listeners().contains(listener)) continue;
            var key = branch.keys().get(speaker);
            if (key == null) return -1;
            var from = branch.endpoints().get(speaker);
            var to = branch.endpoints().get(listener);
            var field = fields.get(key);
            if (to == null || field == null || from.location().medium() != to.location().medium()) return -1;
            if (branch.sameRoom() && (from.room() == null || !from.room().equals(to.room()))) return -1;
            int cost = field.costAt(to.location().pos());
            return cost < branch.budget() || includeLimit && cost == branch.budget() ? cost : -1;
        }
        return -1;
    }
}
