package net.methanium.veiled.game.content.core.roles.policies;

import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.game.content.core.CoreSelectedRoles;
import net.methanium.veiled.game.content.core.roles.definition.AcquisitionRoleCatalog;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Identity;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionDescriptor.Kind;
import net.methanium.veiled.game.content.role.transition.policy.AcquisitionPolicy;
import net.methanium.veiled.game.content.role.transition.RoleAcquisitionService.AcquisitionRejected;
import net.methanium.veiled.game.content.core.abilities.event.NominationExecutionAbilities;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.content.core.roles.state.HitmanContract;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.ObservationRequest;

public final class CoreAcquisitionPolicies {
    private static final Set<Kind> STANDARD = Set.of(Kind.ADMINISTRATIVE, Kind.NATURAL);
    // Explicitly reviewed ordinary acquisitions. A missing hook alone is not proof of support.
    private static final Set<String> ORDINARY = Set.of("monk", "ravenkeeper", "virgin", "slayer", "soldier", "mayor",
        "gambler", "oracle", "empath", "undertaker", "town_crier", "flowergirl", "dreamer", "coroner", "seamstress",
        "chambermaid", "nightwatchman", "exorcist", "professor", "advocate", "farmer", "butler", "recluse", "saint",
        "moonchild", "tinkerer", "zealot", "klutz", "poisoner", "spy", "scarlet_woman", "baron", "assassin",
        "witch", "harridan", "agitator", "mastermind", "hostess", "taster", "innkeeper", "mourner", "beloved",
        "bodyguard", "pardoner", "fearmonger", "goblin", "martyr", "demagogue", "provocateur", "turncoat", "heretic");
    private static final Set<String> INSTIGATORS = Set.of("imp", "shabaloth", "po", "greater_imp", "fang_gu", "adder",
        "general", "devourer", "scythe", "plaguebearer", "hydra", "hitman", "hunter");
    private static final Set<String> ADDITIONAL = Set.of("washerwoman", "librarian", "investigator", "chef", "bellkeeper",
        "fortune_teller", "grandmother", "clockmaker", "juggler", "sage", "steward", "knight", "noble", "shugenja",
        "snitch", "godfather", "lookout", "healer", "suicide_bomber", "trap_maker", "floh");
    private static final Set<String> START_EFFECTS = Set.of("washerwoman_info", "librarian_info", "investigator_info",
        "chef_info", "fortune_teller_setup", "grandmother_setup", "clockmaker_info", "godfather_info", "steward_info",
        "knight_info", "noble_info", "shugenja_info", "snitch_safe_claims", "twin_pair", "goon_slot", "hostage_identity");

    private CoreAcquisitionPolicies() {}

    public static Map<String, AcquisitionDescriptor> declarations() {
        var roles = new HashMap<String, AcquisitionDescriptor>();
        var ordinary = new AcquisitionDescriptor(STANDARD, Identity.ACTUAL, ORDINARY_POLICY);
        for (var ids : List.of(ORDINARY, INSTIGATORS, ADDITIONAL, CoreSelectedRoles.ROLE_IDS, AcquisitionRoleCatalog.IDS)) {
            for (String id : ids) roles.put(id, ordinary);
        }
        roles.put("drunk", new AcquisitionDescriptor(STANDARD, Identity.DRUNK, ORDINARY_POLICY));
        roles.put("mummer", new AcquisitionDescriptor(STANDARD, Identity.MUMMER, ORDINARY_POLICY));
        roles.put("lunatic", new AcquisitionDescriptor(Set.of(Kind.ADMINISTRATIVE, Kind.NATURAL, Kind.APPARENT),
            Identity.LUNATIC, ORDINARY_POLICY));
        roles.put("prosecutor", new AcquisitionDescriptor(STANDARD, Identity.ACTUAL, PROSECUTOR));
        roles.put("hitman", new AcquisitionDescriptor(STANDARD, Identity.ACTUAL, HITMAN));
        roles.put("hydra", new AcquisitionDescriptor(STANDARD, Identity.ACTUAL, HYDRA));
        roles.put("hunter", new AcquisitionDescriptor(STANDARD, Identity.ACTUAL, HUNTER));
        roles.put("plaguebearer", new AcquisitionDescriptor(STANDARD, Identity.ACTUAL, PLAGUEBEARER));
        return Map.copyOf(roles);
    }

    public static boolean preparesStartEffect(String abilityId) {
        return START_EFFECTS.contains(abilityId);
    }

    private static final AcquisitionPolicy<Boolean> ORDINARY_POLICY = context -> Boolean.TRUE;
    private static final AcquisitionPolicy<Boolean> PLAGUEBEARER = context -> {
        context.prepareIdentityMemory(CoreMemoryKeys.PLAGUE_START_ROUND, context.firstAvailableNight());
        return Boolean.TRUE;
    };

    private record Prosecutor(UUID owner, UUID observed, UUID target) {}
    private static final AcquisitionPolicy<Prosecutor> PROSECUTOR = new AcquisitionPolicy<>() {
        public Prosecutor prepare(Prepare context) {
            UUID observed = context.memory(CoreMemoryKeys.PROSECUTOR_TARGET).orElse(null);
            if (observed != null) return new Prosecutor(context.owner(), observed, observed);
            var eligible = context.prosecutorTargets();
            if (eligible.isEmpty()) throw new AcquisitionRejected("PROSECUTOR_TARGET_UNAVAILABLE");
            return new Prosecutor(context.owner(), null, context.random().choose(eligible));
        }

        public boolean current(Read context, Prosecutor state) {
            return Objects.equals(context.memory(CoreMemoryKeys.PROSECUTOR_TARGET).orElse(null), state.observed())
                && (state.observed() != null || context.eligibleProsecutorTarget(state.owner(), state.target()));
        }

        public void install(Commit context, Prosecutor state) {
            if (state.observed() == null) context.setMemory(CoreMemoryKeys.PROSECUTOR_TARGET, state.target());
        }

        public List<ObservationRequest> observations(Prosecutor state) {
            return List.of(NominationExecutionAbilities.prosecutorObservation(state.owner(), state.target()));
        }
    };

    private record Hitman(HitmanContract observed, HitmanContract prepared) {}
    private static final AcquisitionPolicy<Hitman> HITMAN = new AcquisitionPolicy<>() {
        public Hitman prepare(Prepare context) {
            var observed = context.memory(CoreMemoryKeys.HITMAN_CONTRACT).orElse(null);
            if (observed != null || !context.administrative()) return new Hitman(observed, null);
            if (context.publicHitmanContract()) throw new AcquisitionRejected("PUBLIC_CONTRACT_UNAVAILABLE");
            var eligible = context.hitmanTargetRoles();
            int count = context.hitmanContractSize();
            if (count < 1 || count > eligible.size()) throw new AcquisitionRejected("HITMAN_CONTRACT_UNAVAILABLE");
            var prepared = new HitmanContract(context.random().shuffled(eligible).stream().limit(count).toList(), Set.of());
            return new Hitman(null, prepared);
        }

        public boolean current(Read context, Hitman state) {
            return context.memory(CoreMemoryKeys.HITMAN_CONTRACT).orElse(null) == state.observed();
        }

        public void install(Commit context, Hitman state) {
            if (state.prepared() != null) context.setMemory(CoreMemoryKeys.HITMAN_CONTRACT, state.prepared());
        }
    };

    private record Hydra(UUID owner, UUID observed) {}
    private static final AcquisitionPolicy<Hydra> HYDRA = new AcquisitionPolicy<>() {
        public Hydra prepare(Prepare context) {
            UUID observed = context.memory(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER).orElse(null);
            if (observed != null && !observed.equals(context.owner()) && observed.equals(context.livingHydraHolder())) {
                throw new AcquisitionRejected("HYDRA_HOLDER_EXISTS");
            }
            return new Hydra(context.owner(), observed);
        }

        public boolean current(Read context, Hydra state) {
            return Objects.equals(context.memory(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER).orElse(null), state.observed())
                && (state.observed() == null || state.observed().equals(state.owner()) || context.livingHydraHolder() == null);
        }

        public void install(Commit context, Hydra state) {
            context.setMemory(CoreMemoryKeys.HYDRA_ACTIVE_HOLDER, state.owner());
        }
    };

    private static final AcquisitionPolicy<Integer> HUNTER = new AcquisitionPolicy<>() {
        public Integer prepare(Prepare context) {
            return context.memory(CoreMemoryKeys.HUNTER_TROPHIES).orElse(null);
        }

        public boolean current(Read context, Integer observed) {
            return Objects.equals(context.memory(CoreMemoryKeys.HUNTER_TROPHIES).orElse(null), observed);
        }

        public void install(Commit context, Integer observed) {
            if (observed == null) context.setMemory(CoreMemoryKeys.HUNTER_TROPHIES, 0);
        }
    };
}
