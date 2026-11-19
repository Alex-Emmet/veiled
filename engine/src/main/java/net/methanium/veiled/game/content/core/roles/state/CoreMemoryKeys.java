package net.methanium.veiled.game.content.core.roles.state;

import net.methanium.veiled.game.mechanics.death.life.*;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.knowledge.memory.MemoryKey;

public final class CoreMemoryKeys {
    private CoreMemoryKeys() {}

    public static final MemoryKey<UUID> HYDRA_ACTIVE_HOLDER = new MemoryKey<>("hydra_active_holder", UUID.class);
    public static final MemoryKey<net.methanium.veiled.game.mechanics.action.night.CollectiveNightActionService.LockedHydraDecision> HYDRA_LOCKED_DECISION =
        new MemoryKey<>("hydra_locked_decision", net.methanium.veiled.game.mechanics.action.night.CollectiveNightActionService.LockedHydraDecision.class);

    public static final MemoryKey<UUID> FORTUNE_RED_HERRING = new MemoryKey<>("fortune_red_herring", UUID.class);
    public static final MemoryKey<UUID> GRANDMOTHER_LINKED_PLAYER = new MemoryKey<>("grandmother_linked_player", UUID.class);
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static final MemoryKey<net.methanium.veiled.game.content.core.abilities.information.JugglerInformation.Submission> JUGGLER_SUBMISSION =
        new MemoryKey<>("juggler_submission", net.methanium.veiled.game.content.core.abilities.information.JugglerInformation.Submission.class);
    public static final MemoryKey<Boolean> JUGGLER_RESULT_RESOLVED = new MemoryKey<>("juggler_result_resolved", Boolean.class);
    public static final MemoryKey<UUID> BUTLER_MASTER = new MemoryKey<>("butler_master", UUID.class);
    public static final MemoryKey<Integer> BUTLER_MASTER_DAY = new MemoryKey<>("butler_master_day", Integer.class);
    public static final MemoryKey<Integer> PO_CHARGE_ROUND = new MemoryKey<>("po_charge_round", Integer.class);
    public static final MemoryKey<Boolean> VIRGIN_USED = new MemoryKey<>("virgin_used", Boolean.class);
    public static final MemoryKey<Integer> MASTERMIND_ACTIVATION_ROUND = new MemoryKey<>("mastermind_activation_round", Integer.class);
    public static final MemoryKey<Boolean> MASTERMIND_EXECUTION_OCCURRED = new MemoryKey<>("mastermind_execution_occurred", Boolean.class);
    public static final MemoryKey<Long> MASTERMIND_TRIGGER_EXECUTION = new MemoryKey<>("mastermind_trigger_execution", Long.class);
    public static final MemoryKey<Boolean> FANG_GU_LINEAGE_SPENT = new MemoryKey<>("fang_gu_lineage_spent", Boolean.class);
    public static final MemoryKey<HitmanContract> HITMAN_CONTRACT = new MemoryKey<>("hitman_contract", HitmanContract.class);
    public static final MemoryKey<Integer> HUNTER_TROPHIES = new MemoryKey<>("hunter_trophies", Integer.class);
    public static final MemoryKey<Integer> PLAGUE_START_ROUND = new MemoryKey<>("plague_start_round", Integer.class);
    public static final MemoryKey<java.util.UUID> PROSECUTOR_TARGET = new MemoryKey<>("prosecutor_target", java.util.UUID.class);
    public static final MemoryKey<ScytheRoute> SCYTHE_ROUTE = new MemoryKey<>("scythe_route", ScytheRoute.class);
    public static final MemoryKey<net.methanium.veiled.game.mechanics.death.life.LifeBoundary> TURNCOAT_OWNER_LIFE =
        new MemoryKey<>("turncoat_owner_life", net.methanium.veiled.game.mechanics.death.life.LifeBoundary.class);
    public static final MemoryKey<Integer> TURNCOAT_TRIGGER_ROUND = new MemoryKey<>("turncoat_trigger_round", Integer.class);
    public static final MemoryKey<java.util.UUID> TURNCOAT_TARGET = new MemoryKey<>("turncoat_target", java.util.UUID.class);
    public static final MemoryKey<Boolean> TURNCOAT_TARGET_QUALIFIED = new MemoryKey<>("turncoat_target_qualified", Boolean.class);
    public static final MemoryKey<Long> TURNCOAT_SELECTED_TICK = new MemoryKey<>("turncoat_selected_tick", Long.class);
    public static final MemoryKey<Boolean> SAINT_EXECUTION_QUALIFIED = new MemoryKey<>("saint_execution_qualified", Boolean.class);
    public static final MemoryKey<Boolean> MARTYR_EXECUTION_QUALIFIED = new MemoryKey<>("martyr_execution_qualified", Boolean.class);
    public static final MemoryKey<Boolean> TURNCOAT_EXECUTION_QUALIFIED = new MemoryKey<>("turncoat_execution_qualified", Boolean.class);
    public static final MemoryKey<DemagogueProgress> DEMAGOGUE_PROGRESS = new MemoryKey<>("demagogue_progress", DemagogueProgress.class);

}
