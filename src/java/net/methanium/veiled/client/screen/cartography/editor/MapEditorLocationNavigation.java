package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import java.util.function.Consumer;

import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class MapEditorLocationNavigation {
    static int build(MapEditorView view, MapEditorScreen.Choice selected, int x, int y,
            Consumer<AbstractWidget> add, Runnable spatial, Runnable marker, Runnable overview,
            Consumer<EditorTarget> cartography) {
        add.accept(Button.builder(Component.translatable("screen.veiled.spatial.editor"), ignored -> spatial.run())
            .bounds(x, y, 300, 20).build());
        y += 26;
        add.accept(Button.builder(Component.translatable("screen.veiled.map_editor.select_marker"), ignored -> marker.run())
            .bounds(x, y, 145, 20).build());
        add.accept(Button.builder(Component.translatable("screen.veiled.map_editor.overview"), ignored -> overview.run())
            .bounds(x + 155, y, 145, 20).build());
        y += 26;
        if (view.cartography().configured() && selected.region() != null) {
            add.accept(Button.builder(Component.translatable("screen.veiled.map_editor.show_in_cartography"), ignored ->
                cartography.accept(selected.target())).bounds(x, y, 300, 20).build());
            y += 26;
        }
        return y;
    }
}
