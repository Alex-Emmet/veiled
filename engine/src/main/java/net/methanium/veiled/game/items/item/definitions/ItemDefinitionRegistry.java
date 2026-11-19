package net.methanium.veiled.game.items.item.definitions;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.items.item.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

/** Stable match item definitions, separate from their Minecraft item representation. */
public final class ItemDefinitionRegistry {
    public enum Interaction { POPUP, CAMERA, DOCUMENT, SEAL, PLACE, TOOL, INVESTIGATE, REFERENCE }

    public record ItemDefinition(String id, ItemKind kind, int initialUses, Set<Interaction> interactions,
            ItemContainerService.ContainerDefinition container, boolean droppable, String shopProductId,
            int minimumFocalLengthMm, int maximumFocalLengthMm,
            net.methanium.veiled.game.items.item.popup.PopupDefinition popup, ItemUsageScope scope) {
        public ItemDefinition(String id, ItemKind kind, int initialUses, Set<Interaction> interactions,
                ItemContainerService.ContainerDefinition container, boolean droppable, String shopProductId,
                int minimumFocalLengthMm, int maximumFocalLengthMm,
                net.methanium.veiled.game.items.item.popup.PopupDefinition popup) {
            this(id, kind, initialUses, interactions, container, droppable, shopProductId,
                minimumFocalLengthMm, maximumFocalLengthMm, popup, ItemUsageScope.MATCH_ITEM);
        }
        public ItemDefinition {
            java.util.Objects.requireNonNull(scope);
            if (id == null || id.isBlank() || kind == null || initialUses < 0) {
                throw new IllegalArgumentException("Invalid item definition");
            }
            interactions = Set.copyOf(interactions);
            if (kind == ItemKind.LENS && (minimumFocalLengthMm < 1
                    || maximumFocalLengthMm < minimumFocalLengthMm)) {
                throw new IllegalArgumentException("Invalid lens focal range");
            }
        }
    }

    private final Map<ItemKind, List<ItemDefinition>> byKind;
    private final Map<String, ItemDefinition> byId;

    public ItemDefinitionRegistry() {
        ItemContainerService containers = new ItemContainerService();
        Map<ItemKind, List<ItemDefinition>> kinds = new java.util.EnumMap<>(ItemKind.class);
        Map<String, ItemDefinition> ids = new HashMap<>();
        add(kinds, ids, "notebook", ItemKind.NOTEBOOK, 0, Set.of(Interaction.DOCUMENT, Interaction.POPUP), containers, true, true);
        add(kinds, ids, "torn_page", ItemKind.TORN_PAGE, 0, Set.of(Interaction.SEAL, Interaction.POPUP), containers, true, false);
        add(kinds, ids, "seal", ItemKind.SEAL, 0, Set.of(Interaction.POPUP), containers, true, true);
        add(kinds, ids, "letter", ItemKind.LETTER, 0, Set.of(Interaction.DOCUMENT, Interaction.POPUP), containers, true, false);
        add(kinds, ids, "contract", ItemKind.CONTRACT, 0, Set.of(Interaction.DOCUMENT, Interaction.POPUP), containers, true, false);
        add(kinds, ids, "last_will", ItemKind.LAST_WILL, 0, Set.of(Interaction.DOCUMENT, Interaction.POPUP), containers, true, false);
        add(kinds, ids, "document_folder", ItemKind.DOCUMENT_FOLDER, 0, Set.of(Interaction.POPUP), containers, true, true);
        add(kinds, ids, "camera", ItemKind.CAMERA, 0, Set.of(Interaction.CAMERA, Interaction.POPUP), containers, true, true);
        add(kinds, ids, "camera_case", ItemKind.CAMERA_CASE, 0, Set.of(Interaction.POPUP), containers, true, true);
        add(kinds, ids, "film_bw", ItemKind.FILM_BW, 20, Set.of(Interaction.POPUP), containers, true, true);
        add(kinds, ids, "film_color", ItemKind.FILM_COLOR, 20, Set.of(Interaction.POPUP), containers, true, true);
        addLens(kinds, ids, containers, "lens_standard", 28, 50, false);
        addLens(kinds, ids, containers, "lens_telephoto", 50, 100, true);
        addLens(kinds, ids, containers, "lens_long", 100, 200, true);
        add(kinds, ids, "flashbulb", ItemKind.FLASHBULB, 0, Set.of(Interaction.POPUP), containers, true, true);
        add(kinds, ids, "cassette", ItemKind.CASSETTE, 0, Set.of(), containers, true, false);
        add(kinds, ids, "photograph", ItemKind.PHOTOGRAPH, 0, Set.of(Interaction.DOCUMENT), containers, true, false);
        add(kinds, ids, "crowbar", ItemKind.CROWBAR, 5, Set.of(Interaction.TOOL), containers, true, true);
        add(kinds, ids, "lockpick", ItemKind.LOCKPICK, 10, Set.of(Interaction.TOOL), containers, true, true);
        add(kinds, ids, "fingerprint_powder", ItemKind.FINGERPRINT_POWDER, 1, Set.of(Interaction.INVESTIGATE), containers, true, true);
        add(kinds, ids, "lantern", ItemKind.LANTERN, 0, Set.of(Interaction.PLACE, Interaction.POPUP), containers, true, true);
        register(kinds, ids, new ItemDefinition("veiled:grimoire", ItemKind.GRIMOIRE, 0,
            Set.of(Interaction.REFERENCE), null, false, null, 0, 0, null, ItemUsageScope.OBSERVER_REFERENCE));
        Map<ItemKind, List<ItemDefinition>> immutableKinds = new java.util.EnumMap<>(ItemKind.class);
        kinds.forEach((kind, definitions) -> immutableKinds.put(kind, List.copyOf(definitions)));
        byKind = Map.copyOf(immutableKinds);
        byId = Map.copyOf(ids);
    }

    public ItemDefinition require(ItemKind kind) {
        List<ItemDefinition> definitions = byKind.get(kind);
        if (definitions == null || definitions.isEmpty()) throw new IllegalArgumentException("No item definition for " + kind);
        return definitions.getFirst();
    }

    public ItemDefinition require(String id) {
        ItemDefinition definition = byId.get(id);
        if (definition == null) throw new IllegalArgumentException("Unknown item definition: " + id);
        return definition;
    }

    public List<ItemDefinition> all() { return List.copyOf(byId.values()); }

    private static void add(Map<ItemKind, List<ItemDefinition>> byKind, Map<String, ItemDefinition> byId,
            String id, ItemKind kind, int uses,
            Set<Interaction> interactions, ItemContainerService containers, boolean droppable, boolean shopProduct) {
        register(byKind, byId, new ItemDefinition("veiled:" + id, kind, uses, interactions,
            containers.definition(kind), droppable, shopProduct ? id : null, 0, 0, popup("veiled:" + id, kind)));
    }

    private static void addLens(Map<ItemKind, List<ItemDefinition>> byKind, Map<String, ItemDefinition> byId,
            ItemContainerService containers, String id, int min, int max, boolean shopProduct) {
        if (min < 1 || max < min) throw new IllegalArgumentException("Invalid lens focal range");
        register(byKind, byId, new ItemDefinition("veiled:" + id, ItemKind.LENS, 0,
            Set.of(Interaction.POPUP), containers.definition(ItemKind.LENS), true,
            shopProduct ? id.substring("lens_".length()) : null, min, max,
            popup("veiled:" + id, ItemKind.LENS)));
    }

    private static void register(Map<ItemKind, List<ItemDefinition>> byKind,
            Map<String, ItemDefinition> byId, ItemDefinition definition) {
        if (byId.putIfAbsent(definition.id(), definition) != null) {
            throw new IllegalArgumentException("Duplicate item definition: " + definition.id());
        }
        byKind.computeIfAbsent(definition.kind(), ignored -> new ArrayList<>()).add(definition);
    }

    private static net.methanium.veiled.game.items.item.popup.PopupDefinition popup(String id, ItemKind kind) {
        return switch (kind) {
            case NOTEBOOK -> actionPopup(id, "open_notebook");
            case CAMERA -> new net.methanium.veiled.game.items.item.popup.PopupDefinition(id, List.of(
                new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Storage(0, ItemContainerService.ItemCategory.LENS),
                new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Storage(1, ItemContainerService.ItemCategory.FILM),
                new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Storage(2, ItemContainerService.ItemCategory.FLASHBULB)));
            case CAMERA_CASE -> new net.methanium.veiled.game.items.item.popup.PopupDefinition(id,
                java.util.stream.IntStream.range(0, 4).mapToObj(index ->
                    (net.methanium.veiled.game.items.item.popup.PopupCellDefinition)
                        new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Storage(
                            index, ItemContainerService.ItemCategory.CAMERA)).toList());
            case DOCUMENT_FOLDER -> new net.methanium.veiled.game.items.item.popup.PopupDefinition(id,
                java.util.stream.IntStream.range(0, 6).mapToObj(index ->
                    (net.methanium.veiled.game.items.item.popup.PopupCellDefinition)
                        new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Storage(
                            index, ItemContainerService.ItemCategory.PAPER)).toList());
            case TORN_PAGE -> new net.methanium.veiled.game.items.item.popup.PopupDefinition(id, List.of(
                new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Action("make_letter"),
                new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Action("make_contract"),
                new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Action("make_will")));
            case LETTER -> actionPopup(id, "send_letter");
            case CONTRACT -> actionPopup(id, "sign_contract");
            case LAST_WILL -> actionPopup(id, "register_will");
            case FINGERPRINT_POWDER -> actionPopup(id, "inspect_item");
            default -> null;
        };
    }

    private static net.methanium.veiled.game.items.item.popup.PopupDefinition actionPopup(String id, String actionId) {
        return new net.methanium.veiled.game.items.item.popup.PopupDefinition(id,
            List.of(new net.methanium.veiled.game.items.item.popup.PopupCellDefinition.Action(actionId)));
    }
}
