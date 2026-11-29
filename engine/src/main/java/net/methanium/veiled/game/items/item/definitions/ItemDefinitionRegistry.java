package net.methanium.veiled.game.items.item.definitions;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.items.item.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.game.items.item.popup.PopupCellDefinition;
import net.methanium.veiled.game.items.item.popup.PopupDefinition;
import net.methanium.veiled.game.items.item.popup.PopupPresentation;

/** Stable match item definitions, separate from their Minecraft item representation. */
public final class ItemDefinitionRegistry {
    public enum Interaction { POPUP, CAMERA, DOCUMENT, SEAL, PLACE, TOOL, INVESTIGATE, REFERENCE }

    // How remaining uses appear on the Minecraft stack; independent of creation defaults.
    public enum UsePresentation { NONE, STACK_COUNT, DAMAGE }

    public record ItemDefinition(String id, ItemKind kind, int initialUses, UsePresentation usePresentation,
            Set<Interaction> interactions, ItemContainerService.ContainerDefinition container, boolean droppable,
            String shopProductId, int minimumFocalLengthMm, int maximumFocalLengthMm, PopupDefinition popup,
            ItemUsageScope scope) {
        public ItemDefinition {
            java.util.Objects.requireNonNull(usePresentation);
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

    private static final class Standard {
        private static final ItemDefinitionRegistry INSTANCE = new ItemDefinitionRegistry();
    }

    private final Map<ItemKind, List<ItemDefinition>> byKind;
    private final Map<String, ItemDefinition> byId;
    private final List<ItemDefinition> orderedDefinitions;

    public static ItemDefinitionRegistry standard() { return Standard.INSTANCE; }

    private ItemDefinitionRegistry() {
        ItemContainerService containers = new ItemContainerService();
        Map<ItemKind, List<ItemDefinition>> kinds = new java.util.EnumMap<>(ItemKind.class);
        Map<String, ItemDefinition> ids = new LinkedHashMap<>();
        // Declaration order is the Minecraft item registration order.
        register(kinds, ids, new ItemDefinition("veiled:grimoire", ItemKind.GRIMOIRE, 0, UsePresentation.NONE,
            Set.of(Interaction.REFERENCE), null, false, null, 0, 0, null, ItemUsageScope.OBSERVER_REFERENCE));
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
        add(kinds, ids, "instant_developer", ItemKind.INSTANT_DEVELOPER, 1, Set.of(), containers, true, true);
        add(kinds, ids, "door_wedge", ItemKind.DOOR_WEDGE, 0, Set.of(Interaction.PLACE), containers, true, true);
        add(kinds, ids, "public_bug", ItemKind.PUBLIC_BUG, 0, Set.of(Interaction.PLACE), containers, true, true);
        add(kinds, ids, "private_bug", ItemKind.PRIVATE_BUG, 0, Set.of(Interaction.PLACE), containers, true, true);
        add(kinds, ids, "wavewatcher", ItemKind.WAVEWATCHER, 0, Set.of(), containers, true, true);
        add(kinds, ids, "tape_recorder", ItemKind.TAPE_RECORDER, 0, Set.of(Interaction.PLACE), containers, true, true);
        orderedDefinitions = List.copyOf(ids.values());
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

    public List<ItemDefinition> all() { return orderedDefinitions; }

    private static void add(Map<ItemKind, List<ItemDefinition>> byKind, Map<String, ItemDefinition> byId,
            String id, ItemKind kind, int uses,
            Set<Interaction> interactions, ItemContainerService containers, boolean droppable, boolean shopProduct) {
        var container = containers.definition(kind);
        register(byKind, byId, new ItemDefinition("veiled:" + id, kind, uses, usePresentation(kind), interactions,
            container, droppable, shopProduct ? id : null, 0, 0, popup("veiled:" + id, kind, container),
            ItemUsageScope.MATCH_ITEM));
    }

    private static void addLens(Map<ItemKind, List<ItemDefinition>> byKind, Map<String, ItemDefinition> byId,
            ItemContainerService containers, String id, int min, int max, boolean shopProduct) {
        if (min < 1 || max < min) throw new IllegalArgumentException("Invalid lens focal range");
        var container = containers.definition(ItemKind.LENS);
        register(byKind, byId, new ItemDefinition("veiled:" + id, ItemKind.LENS, 0, usePresentation(ItemKind.LENS),
            Set.of(Interaction.POPUP), container, true, shopProduct ? id.substring("lens_".length()) : null, min, max,
            popup("veiled:" + id, ItemKind.LENS, container), ItemUsageScope.MATCH_ITEM));
    }

    private static UsePresentation usePresentation(ItemKind kind) {
        return switch (kind) {
            case FILM_BW, FILM_COLOR -> UsePresentation.STACK_COUNT;
            case CROWBAR, LOCKPICK -> UsePresentation.DAMAGE;
            default -> UsePresentation.NONE;
        };
    }

    private static void register(Map<ItemKind, List<ItemDefinition>> byKind,
            Map<String, ItemDefinition> byId, ItemDefinition definition) {
        if (byId.putIfAbsent(definition.id(), definition) != null) {
            throw new IllegalArgumentException("Duplicate item definition: " + definition.id());
        }
        byKind.computeIfAbsent(definition.kind(), ignored -> new ArrayList<>()).add(definition);
    }

    private static PopupDefinition popup(String id, ItemKind kind, ItemContainerService.ContainerDefinition container) {
        return switch (kind) {
            case NOTEBOOK -> actionPopup(id, "open_notebook");
            case CAMERA, CAMERA_CASE, DOCUMENT_FOLDER -> storagePopup(id, container);
            case TORN_PAGE -> actionPopup(id, "read_document", "make_letter", "make_contract", "make_will");
            case LETTER -> actionPopup(id, "read_document", "send_letter");
            case CONTRACT -> actionPopup(id, "read_document", "sign_contract");
            case LAST_WILL -> actionPopup(id, "read_document", "register_will");
            case FINGERPRINT_POWDER -> actionPopup(id, "inspect_item");
            default -> null;
        };
    }

    // Describes the first visible page; the container definition still owns every slot.
    private static PopupDefinition storagePopup(String id, ItemContainerService.ContainerDefinition container) {
        return new PopupDefinition(id, container.slots().stream()
            .limit(PopupPresentation.STORAGE_PAGE_SIZE)
            .<PopupCellDefinition>map(slot -> new PopupCellDefinition.Storage(slot.index(), slot.category()))
            .toList());
    }

    private static PopupDefinition actionPopup(String id, String... actionIds) {
        return new PopupDefinition(id, java.util.Arrays.stream(actionIds)
            .<PopupCellDefinition>map(PopupCellDefinition.Action::new).toList());
    }
}
