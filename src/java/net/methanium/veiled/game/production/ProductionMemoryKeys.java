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
    public static final MemoryKey<UUID> BUTLER_MASTER = new MemoryKey<>("butler_master", UUID.class);
    public static final MemoryKey<Boolean> GOSSIP_PENDING = new MemoryKey<>("gossip_pending", Boolean.class);
    public static final MemoryKey<UUID> GOSSIP_VICTIM = new MemoryKey<>("gossip_victim", UUID.class);
    public static final MemoryKey<UUID> MOONCHILD_PENDING_TARGET = new MemoryKey<>("moonchild_pending_target", UUID.class);
    public static final MemoryKey<Boolean> PO_CHARGED = new MemoryKey<>("po_charged", Boolean.class);
    public static final MemoryKey<Boolean> VIRGIN_USED = new MemoryKey<>("virgin_used", Boolean.class);

}
