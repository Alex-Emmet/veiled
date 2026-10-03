package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Vector2d;

record LetterPose(float offsetY, float rotation) {
    void apply(GuiGraphicsExtractor graphics, UiRect paper) {
        float centerX = (paper.left() + paper.right()) / 2.0f;
        float centerY = (paper.top() + paper.bottom()) / 2.0f;
        graphics.pose().translate(0.0f, offsetY);
        graphics.pose().translate(centerX, centerY);
        graphics.pose().rotate(rotation);
        graphics.pose().translate(-centerX, -centerY);
    }

    Vector2d toLocal(UiRect paper, double x, double y) {
        y -= offsetY;
        double centerX = (paper.left() + paper.right()) / 2.0;
        double centerY = (paper.top() + paper.bottom()) / 2.0;
        double cos = Math.cos(rotation);
        double sin = Math.sin(rotation);
        double dx = x - centerX;
        double dy = y - centerY;
        return new Vector2d(centerX + cos * dx + sin * dy, centerY - sin * dx + cos * dy);
    }
}
