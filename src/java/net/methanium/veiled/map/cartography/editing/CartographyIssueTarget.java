package net.methanium.veiled.map.cartography.editing;

import net.methanium.veiled.map.cartography.model.*;

import java.util.regex.Pattern;

/** Resolve positional validation paths on the server before the document changes. */
public record CartographyIssueTarget(String pageId, String objectId, String section) {
    private static final Pattern PAGE = Pattern.compile("cartography\\.pages\\[(\\d+)\\](.*)");
    private static final Pattern OBJECT = Pattern.compile("\\.(drawing\\.elements|hotspots|worldRegions)\\[(\\d+)\\].*");

    public static CartographyIssueTarget resolve(CartographyDefinition book, String path) {
        if (book == null || !path.startsWith("cartography")) return null;
        var match = PAGE.matcher(path);
        if (!match.matches()) return new CartographyIssueTarget(book.basePageId(), "", "settings");
        int index = Integer.parseInt(match.group(1));
        if (index >= book.pages().size()) return new CartographyIssueTarget(book.basePageId(), "", "settings");
        var page = book.pages().get(index); String suffix = match.group(2);
        var object = OBJECT.matcher(suffix);
        String id = "", section = suffix.contains("projection") ? "projection" : suffix.contains("worldRegions") ? "worldRegions" : "page";
        if (object.matches()) {
            section = object.group(1); int position = Integer.parseInt(object.group(2));
            id = switch (section) {
                case "drawing.elements" -> position < page.drawing().elements().size() ? page.drawing().elements().get(position).id() : "";
                case "hotspots" -> position < page.hotspots().size() ? page.hotspots().get(position).id() : "";
                case "worldRegions" -> position < page.worldRegions().size() ? page.worldRegions().get(position).id() : "";
                default -> "";
            };
        }
        return new CartographyIssueTarget(page.id(), id, section);
    }
}
