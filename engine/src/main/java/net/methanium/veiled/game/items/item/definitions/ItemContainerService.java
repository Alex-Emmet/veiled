package net.methanium.veiled.game.items.item.definitions;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.items.item.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Match-domain container capacities and accepted item categories. */
public final class ItemContainerService {
    public enum ItemCategory { FILM, LENS, FLASHBULB, PAPER, CAMERA }

    public record ContainerSlotDefinition(int index, ItemCategory category) {
        public ContainerSlotDefinition {
            if (index < 0 || category == null) throw new IllegalArgumentException("Invalid container slot");
        }
    }

    public record ContainerDefinition(ItemKind containerKind, List<ContainerSlotDefinition> slots) {
        public ContainerDefinition {
            if (containerKind == null) throw new IllegalArgumentException("Missing container kind");
            slots = List.copyOf(slots);
        }

        public ContainerSlotDefinition slot(int index) {
            return slots.stream().filter(slot -> slot.index() == index).findFirst().orElse(null);
        }
    }

    private static final Map<ItemKind, ContainerDefinition> DEFINITIONS = Map.of(
        ItemKind.CAMERA, new ContainerDefinition(ItemKind.CAMERA, List.of(
            new ContainerSlotDefinition(0, ItemCategory.LENS),
            new ContainerSlotDefinition(1, ItemCategory.FILM),
            new ContainerSlotDefinition(2, ItemCategory.FLASHBULB))),
        ItemKind.CAMERA_CASE, cameraCaseDefinition(),
        ItemKind.DOCUMENT_FOLDER, folderDefinition());

    public ContainerDefinition definition(ItemKind kind) { return DEFINITIONS.get(kind); }

    public boolean accepts(ItemKind containerKind, int slotIndex, ItemKind itemKind) {
        ContainerDefinition definition = definition(containerKind);
        ContainerSlotDefinition slot = definition == null ? null : definition.slot(slotIndex);
        return slot != null && accepts(slot.category(), itemKind);
    }

    public UUID itemAt(ItemService items, UUID containerId, int slotIndex) {
        for (UUID childId : items.itemsIn(containerId)) {
            MatchItem child = items.require(childId);
            if (child.location() instanceof ItemLocation.Contained contained && contained.slot() == slotIndex) {
                return childId;
            }
        }
        return null;
    }

    public List<UUID> contents(ItemService items, UUID containerId) {
        return List.copyOf(items.itemsIn(containerId));
    }

    public ContainerPage page(ItemService items, UUID containerId, int page, int pageSize) {
        MatchItem container = items.require(containerId);
        ContainerDefinition definition = definition(container.kind());
        if (definition == null || pageSize < 1) throw new IllegalArgumentException("Item is not a paginated container");
        int pageCount = Math.max(1, (definition.slots().size() + pageSize - 1) / pageSize);
        if (page < 0 || page >= pageCount) throw new IllegalArgumentException("Invalid container page");
        int start = page * pageSize;
        int end = Math.min(definition.slots().size(), start + pageSize);
        List<ContainerPage.SlotView> slots = new ArrayList<>(end - start);
        for (int offset = start; offset < end; offset++) {
            int slot = definition.slots().get(offset).index();
            UUID itemId = itemAt(items, containerId, slot);
            MatchItem item = itemId == null ? null : items.require(itemId);
            slots.add(new ContainerPage.SlotView(slot, itemId, item == null ? null : item.kind(),
                item == null ? -1 : item.revision()));
        }
        return new ContainerPage(containerId, page, pageCount, slots);
    }

    private static boolean accepts(ItemCategory category, ItemKind kind) {
        return switch (category) {
            case FILM -> kind == ItemKind.FILM_BW || kind == ItemKind.FILM_COLOR;
            case LENS -> kind == ItemKind.LENS;
            case FLASHBULB -> kind == ItemKind.FLASHBULB;
            case PAPER -> kind == ItemKind.TORN_PAGE || kind == ItemKind.LETTER || kind == ItemKind.CONTRACT
                || kind == ItemKind.LAST_WILL || kind == ItemKind.PHOTOGRAPH;
            case CAMERA -> kind == ItemKind.CAMERA;
        };
    }

    private static ContainerDefinition cameraCaseDefinition() {
        List<ContainerSlotDefinition> slots = new ArrayList<>(4);
        for (int index = 0; index < 4; index++) slots.add(new ContainerSlotDefinition(index, ItemCategory.CAMERA));
        return new ContainerDefinition(ItemKind.CAMERA_CASE, slots);
    }

    private static ContainerDefinition folderDefinition() {
        List<ContainerSlotDefinition> slots = new ArrayList<>(30);
        for (int index = 0; index < 30; index++) slots.add(new ContainerSlotDefinition(index, ItemCategory.PAPER));
        return new ContainerDefinition(ItemKind.DOCUMENT_FOLDER, slots);
    }
}
