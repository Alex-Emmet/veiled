package net.methanium.veiled.game.content.role.roster.calibration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleSamplingIdentity;

final class ExactRosterSearch {
    private static final class Frame {
        final int group;
        final int remaining;
        final boolean addedRole;
        int next;
        boolean entered;
        boolean continued;

        Frame(int group, int next, int remaining, boolean addedRole) {
            this.group = group;
            this.next = next;
            this.remaining = remaining;
            this.addedRole = addedRole;
        }
    }

    private final List<List<RoleDefinition>> pools;
    private final int[] slots;
    private final Set<String> requiredFamilies;
    private final Consumer<List<RoleDefinition>> visit;
    private final List<RoleDefinition> selected;
    private final Deque<Frame> stack = new ArrayDeque<>();

    ExactRosterSearch(List<List<RoleDefinition>> pools, int[] slots, Set<String> requiredFamilies,
            List<RoleDefinition> initial, Consumer<List<RoleDefinition>> visit) {
        this.pools = pools;
        this.slots = slots;
        this.requiredFamilies = requiredFamilies;
        this.visit = visit;
        selected = new ArrayList<>(initial);
        enterGroup(0);
    }

    boolean advance(int allowance) {
        for (int work = 0; work < allowance && !stack.isEmpty(); work++) step();
        return stack.isEmpty();
    }

    private void step() {
        var frame = stack.getFirst();
        if (!frame.entered) {
            frame.entered = true;
            if (!canMeetRequiredFamilies(frame.group, frame.next)) {
                pop();
                return;
            }
        }

        if (frame.group == pools.size()) {
            visit.accept(selected);
            pop();
            return;
        }

        var pool = pools.get(frame.group);
        if (frame.remaining == 0) {
            if (frame.continued) {
                pop();
            } else {
                frame.continued = true;
                enterGroup(frame.group + 1);
            }
            return;
        }

        if (frame.next > pool.size() - frame.remaining) {
            pop();
            return;
        }

        selected.add(pool.get(frame.next++));
        stack.addFirst(new Frame(frame.group, frame.next, frame.remaining - 1, true));
    }

    private void enterGroup(int group) {
        stack.addFirst(new Frame(group, 0, group == pools.size() ? 0 : slots[group], false));
    }

    private void pop() {
        if (stack.removeFirst().addedRole) selected.removeLast();
    }

    private boolean canMeetRequiredFamilies(int group, int next) {
        if (requiredFamilies.isEmpty()) return true;
        var present = selected.stream().map(role -> RoleSamplingIdentity.of(role.id())).collect(Collectors.toSet());
        for (String family : requiredFamilies) {
            if (present.contains(family)) continue;
            boolean available = false;
            for (int index = group; index < pools.size() && !available; index++) {
                var pool = pools.get(index);
                int start = index == group ? next : 0;
                available = pool.subList(start, pool.size()).stream()
                    .anyMatch(role -> RoleSamplingIdentity.of(role.id()).equals(family));
            }
            if (!available) return false;
        }
        return true;
    }
}
