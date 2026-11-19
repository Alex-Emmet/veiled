package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.minecraft.network.chat.Component;

public final class MapEditorIssueText {
    private MapEditorIssueText() {}

    public static Component message(MapEditorIssueView issue) {
        var text = Component.translatable("validation.veiled." + issue.code(), issue.arguments().toArray());
        if (issue.location() != null) text.append("\n").append(Component.translatable("hud.veiled.notification.location",
            issue.location().x(), issue.location().y(), issue.location().z()));
        return text;
    }
}
