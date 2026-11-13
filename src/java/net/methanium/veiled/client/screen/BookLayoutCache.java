package net.methanium.veiled.client.screen;

import java.util.*;
import net.methanium.veiled.network.view.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

final class BookLayoutCache {
    private record RoleKey(PublicReferenceDocument document, RoleBookSection chapter, UiRect bounds) {}
    private record DetailKey(PublicReferenceDocument document, RoleBookSection.Entry entry, UiRect bounds) {}
    private record MeasureKey(LetterModel model, int width, int height) {}
    private record ReaderKey(LetterModel model, int width) {}
    private final Map<RoleKey, List<List<RoleBookSection.Entry>>> roles = new LinkedHashMap<>();
    private final Map<DetailKey, RoleBookDetailRenderer.Pages> details = new LinkedHashMap<>();
    private final Map<MeasureKey, LetterMeasurement> letters = new LinkedHashMap<>();
    private final Map<ReaderKey, LetterTextLayout.Layout> readers = new LinkedHashMap<>();
    private String language;
    private long resources = -1;
    private PublicReferenceDocument document;

    private void validate() {
        String currentLanguage = Minecraft.getInstance().options.languageCode;
        long generation = net.methanium.veiled.client.recap.ClientMatchRecapStore.resourceGeneration();
        if (!Objects.equals(language, currentLanguage) || resources != generation) {
            clear(); language = currentLanguage; resources = generation;
        }
    }
    void document(PublicReferenceDocument incoming) {
        validate();
        if (!Objects.equals(document, incoming)) { clear(); document = incoming; }
    }
    List<List<RoleBookSection.Entry>> roles(PublicReferenceDocument document, RoleBookSection chapter, UiRect bounds, Font font) {
        document(document);
        var key = new RoleKey(document, chapter, bounds);
        var value = roles.computeIfAbsent(key, ignored -> RoleBookRoleList.paginate(document.content().book(), chapter.entries(document.content().book()), bounds, font));
        trim(roles, 32);
        return value;
    }
    RoleBookDetailRenderer.Pages details(PublicReferenceDocument document, RoleBookSection.Entry entry, UiRect bounds, Font font) {
        document(document);
        var key = new DetailKey(document, entry, bounds);
        var value = details.computeIfAbsent(key, ignored -> new RoleBookDetailRenderer().paginate(font, entry, bounds));
        trim(details, 64);
        return value;
    }
    LetterMeasurement measure(LetterModel model, Font font, int width, int height) {
        validate();
        var key = new MeasureKey(model, width, height);
        var value = letters.computeIfAbsent(key, ignored -> LetterSizing.measure(model, font, width, height));
        trim(letters, 128);
        return value;
    }
    LetterTextLayout.Layout reader(LetterModel model, Font font, int width) {
        validate();
        var key = new ReaderKey(model, width);
        var value = readers.computeIfAbsent(key, ignored -> LetterTextLayout.layout(model.paragraphs(), font, width));
        trim(readers, 64);
        return value;
    }
    void retainLetters(List<LetterModel> models) {
        letters.keySet().removeIf(key -> !models.contains(key.model()));
        readers.keySet().removeIf(key -> !models.contains(key.model()));
    }
    private static void trim(Map<?, ?> cache, int maximum) {
        while (cache.size() > maximum) cache.remove(cache.keySet().iterator().next());
    }
    void clear() { roles.clear(); details.clear(); letters.clear(); readers.clear(); document = null; }
}
