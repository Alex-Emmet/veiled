package net.methanium.veiled.client.screen.recap;

import net.methanium.veiled.client.recap.RecapTooltipViewport.Rect;
import net.minecraft.client.gui.Font;
import net.minecraft.util.FormattedCharSequence;

public final class RecapLinkLayoutTestAccess {
    private final RecapLinkLayout layout = new RecapLinkLayout();

    public void line(Font font, FormattedCharSequence text, int x, int y, Rect clip, RecapTextRenderer renderer) {
        layout.line(font, text, x, y, clip, renderer);
    }

    public RecapLink at(double x, double y) { return layout.at(x, y); }
}
