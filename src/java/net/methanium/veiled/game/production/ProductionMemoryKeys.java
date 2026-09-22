package net.methanium.veiled.game.production;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.memory.MemoryKey;

public final class ProductionMemoryKeys {
    private ProductionMemoryKeys() {}

    public static final MemoryKey<UUID> FORTUNE_RED_HERRING = new MemoryKey<>("fortune_red_herring", UUID.class);
    public static final MemoryKey<UUID> GRANDMOTHER_LINKED_PLAYER = new MemoryKey<>("grandmother_linked_player", UUID.class);
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static final MemoryKey<List> JUGGLER_GUESSES = new MemoryKey<>("juggler_guesses", List.class);
    public static final MemoryKey<Boolean> JUGGLER_RESULT_RESOLVED = new MemoryKey<>("juggler_result_resolved", Boolean.class);
    public static final MemoryKey<Boolean> JUGGLER_RESULT_UNRELIABLE = new MemoryKey<>("juggler_result_unreliable", Boolean.class);
    public static final MemoryKey<UUID> BUTLER_MASTER = new MemoryKey<>("butler_master", UUID.class);
    public static final MemoryKey<UUID> MOONCHILD_PENDING_TARGET = new MemoryKey<>("moonchild_pending_target", UUID.class);
    public static final MemoryKey<Boolean> PO_CHARGED = new MemoryKey<>("po_charged", Boolean.class);
    public static final MemoryKey<Integer> PO_CHARGE_ROUND = new MemoryKey<>("po_charge_round", Integer.class);
    public static final MemoryKey<Boolean> VIRGIN_USED = new MemoryKey<>("virgin_used", Boolean.class);

}
