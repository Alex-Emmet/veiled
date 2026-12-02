package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class LetterStackLayoutTest {
    @Test
    void allStackSizesExposeFourLinesAndKeepTheFrontPaperWithinTheArea() {
        var area = new UiRect(328, 8, 632, 352);
        for (int count = 1; count <= 4; count++) {
            List<LetterModel> models = IntStream.range(0, count)
                .mapToObj(index -> new LetterModel("letter" + index, LetterKind.AUXILIARY, List.of())).toList();
            var placements = LetterStackLayout.place(measurements(models, area), area, 9);
            int preview = LetterStackLayout.previewHeight(9);
            assertEquals(16 + 4 + 3 * 9 + 4, preview);
            for (int index = 0; index + 1 < count; index++) {
                var placed = placements.get(index);
                assertEquals(placed.bounds().top() + preview, placements.get(index + 1).bounds().top());
            }
            assertEquals(area.bottom(), placements.getLast().bounds().bottom());
            assertEquals(area.right(), placements.getLast().bounds().right());
        }
    }

    @Test
    void smallGuiSizesKeepEveryPaperRenderableAndTheFrontTextScrollable() {
        var models = IntStream.range(0, 4)
            .mapToObj(index -> new LetterModel("letter" + index, LetterKind.AUXILIARY, List.of())).toList();
        for (int height : List.of(240, 180, 100)) {
            var area = RoleBookLayout.calculate(320, height).letterArea();
            var placements = LetterStackLayout.place(measurements(models, area), area, 9);
            for (var placed : placements) {
                assertTrue(placed.bounds().height() >= 2 * LetterStackLayout.TEXT_INSET + 9);
                assertTrue(placed.bounds().width() > 2 * LetterStackLayout.TEXT_INSET);
                assertTrue(placed.bounds().bottom() <= area.bottom());
            }
            assertEquals(area.bottom(), placements.getLast().bounds().bottom());
        }
        var minimum = new UiRect(0, 0, 144, 2 * LetterStackLayout.TEXT_INSET + 9 + 3);
        assertEquals(minimum.height() - 3, LetterStackLayout.place(measurements(models, minimum), minimum, 9).getLast().bounds().height());
        assertThrows(IllegalArgumentException.class, () -> LetterStackLayout.limits(models.size(), new UiRect(0, 0, 144, 32), 9));
    }

    private static List<LetterMeasurement> measurements(List<LetterModel> models, UiRect area) {
        var limits = LetterStackLayout.limits(models.size(), area, 9);
        return models.stream().map(model -> new LetterMeasurement(model, LetterSizeMode.OVERFLOW,
            limits.maxWidth(), limits.maxHeight(), new LetterTextLayout.Layout(List.of(), 4))).toList();
    }
}
