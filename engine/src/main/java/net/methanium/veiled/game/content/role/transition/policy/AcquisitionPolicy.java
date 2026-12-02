package net.methanium.veiled.game.content.role.transition.policy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.memory.MemoryKey;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;
import net.methanium.veiled.game.session.random.GameRandom;

public interface AcquisitionPolicy<S> {
    interface Read {
        <T> Optional<T> memory(MemoryKey<T> key);
        boolean eligibleProsecutorTarget(UUID owner, UUID target);
        UUID livingHydraHolder();
    }

    interface Prepare extends Read {
        UUID owner();
        boolean administrative();
        GameRandom random();
        List<UUID> prosecutorTargets();
        List<String> hitmanTargetRoles();
        boolean publicHitmanContract();
        int hitmanContractSize();
        int firstAvailableNight();
        <T> void prepareIdentityMemory(MemoryKey<T> key, T value);
    }

    interface Commit {
        <T> void setMemory(MemoryKey<T> key, T value);
    }

    interface Prepared {
        boolean current(Read context);
        void install(Commit context);
        List<ObservationRequest> observations();
    }

    S prepare(Prepare context);
    default boolean current(Read context, S state) { return true; }
    default void install(Commit context, S state) {}
    default List<ObservationRequest> observations(S state) { return List.of(); }

    default Prepared bind(Prepare context) {
        S state = prepare(context);
        return new Prepared() {
            public boolean current(Read read) { return AcquisitionPolicy.this.current(read, state); }
            public void install(Commit commit) { AcquisitionPolicy.this.install(commit, state); }
            public List<ObservationRequest> observations() { return AcquisitionPolicy.this.observations(state); }
        };
    }
}
