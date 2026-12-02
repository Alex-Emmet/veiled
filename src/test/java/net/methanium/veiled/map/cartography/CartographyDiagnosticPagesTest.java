package net.methanium.veiled.map.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import net.methanium.veiled.map.cartography.editing.CartographyDiagnosticPages;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import org.junit.jupiter.api.Test;

class CartographyDiagnosticPagesTest {
    @Test void diagnosticsKeepPageIssuesPastTheSummaryWindow() throws Exception {
        var projection = new MapProjection(0, 0, 0, 0, 1, 1);
        var pages = IntStream.range(0, 150)
            .mapToObj(index -> new MapPage("page" + index, "Page " + index, 32, 32,
                projection, MapDrawing.empty(), List.of(), List.of()))
            .toList();
        var book = new CartographyDefinition("page0", false, CartographyDefinition.PageFallback.BASE_PAGE, pages);
        try (var diagnostics = new CartographyDiagnosticPages()) {
            assertEquals(Set.of("page149"), diagnostics.invalid(book, List.of("page149"), () -> {}));
            assertEquals(Set.of("page148"), diagnostics.invalid(book, List.of("page0", "page148"),
                () -> fail("The existing diagnostic index was rebuilt")));
        }
    }
}
