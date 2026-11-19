package net.methanium.veiled.client.hosting;

import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.util.function.Consumer;
import net.methanium.veiled.hosting.catalogue.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class MapVersionsScreen extends Screen {
    private final Screen parent;
    private final MapFamily family;
    private final Consumer<MapRelease> selected;
    private int page;
    MapVersionsScreen(Screen parent,MapFamily family,Consumer<MapRelease> selected) {
        super(Component.translatable("hosting.veiled.versions"));this.parent=parent;this.family=family;this.selected=selected;
    }
    @Override protected void init() {
        int rows=Math.max(1,(height-64)/24),w=Math.min(360,width-16),x=(width-w)/2;
        for(int i=page*rows;i<Math.min(family.releases().size(),(page+1)*rows);i++) {
            var version=family.releases().get(i);
            addRenderableWidget(Button.builder(Component.literal(version.versionLabel()+" · "+version.release().archiveBytes()/1024+" KiB"),b -> {
                selected.accept(version.release());onClose();
            }).bounds(x,16+(i-page*rows)*24,w,20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("<"),b -> {page--;rebuildWidgets();}).bounds(x,height-28,40,20).build()).active=page>0;
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),b -> onClose()).bounds(x+44,height-28,w-88,20).build());
        addRenderableWidget(Button.builder(Component.literal(">"),b -> {page++;rebuildWidgets();}).bounds(x+w-40,height-28,40,20).build()).active=(page+1)*rows<family.releases().size();
    }
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    @Override public boolean isPauseScreen(){return false;}
}
