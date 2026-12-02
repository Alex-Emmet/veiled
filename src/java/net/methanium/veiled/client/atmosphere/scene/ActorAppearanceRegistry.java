package net.methanium.veiled.client.atmosphere.scene;

import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.world.entity.Entity;

final class ActorAppearanceRegistry {
    private static final int CAPACITY = 4096;

    private final IdentityHashMap<Entity, Entry> actors = new IdentityHashMap<>();
    private long nextKey = 1;
    private boolean exhausted;

    void clear() {
        actors.clear();
        nextKey = 1;
        exhausted = false;
    }

    void pruneRemoved() {
        actors.keySet().removeIf(Entity::isRemoved);
    }

    void write(Entity entity, List<?> appearance, int[] rows, int offset) {
        var entry = actors.get(entity);
        if (entry == null) {
            if (actors.size() >= CAPACITY) return;
            if (nextKey > 0xffff_ffffL) {
                exhausted = true;
                return;
            }
            entry = new Entry((int) nextKey++);
            actors.put(entity, entry);
        }
        rows[offset] = entry.key;

        if (appearance == null) {
            entry.appearance = null;
            return;
        }
        if (!appearance.equals(entry.appearance)) {
            if (entry.revision == -1) {
                exhausted = true;
                return;
            }
            entry.revision++;
            entry.appearance = List.copyOf(appearance);
        }
        rows[offset + 1] = entry.revision;
    }

    boolean exhausted() { return exhausted; }

    private static final class Entry {
        final int key;
        List<?> appearance;
        int revision;

        Entry(int key) {
            this.key = key;
        }
    }
}
