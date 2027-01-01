package net.methanium.veiled.client.hosting;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.cartography.*;

import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.methanium.veiled.client.cartography.ClientCartographyState;
import net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
import net.methanium.veiled.client.screen.setup.room.RoomTestAccess;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.contents.TranslatableContents;

@SuppressWarnings("UnstableApiUsage")
public final class HostingMenuClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var original=context.computeOnClient(client -> client.gui.screen());
        var title=context.computeOnClient(client -> new TitleScreen());
        try {
            context.runOnClient(client -> {
                if (client.player!=null) throw new AssertionError("The hosting menu test requires the title screen");
                client.gui.setScreen(title);
                var code=code(title); code.setValue("U123"); requirePrivateDisabled(title);
                title.resize(320,110);
                if (!code(title).getValue().equals("U123")) throw new AssertionError("Resizing lost the draft code");
                requirePrivateDisabled(title);
                code(title).setValue("ABCD"); code(title).setValue("U123");
                for (var widget : Screens.getWidgets(title)) {
                    if (widget.visible && (widget.getY()<0 || widget.getY()+widget.getHeight()>title.height || widget.getX()<0 || widget.getX()+widget.getWidth()>title.width)) {
                        throw new AssertionError("Title control outside the narrow viewport: "+widget.getMessage().getString());
                    }
                }
            });
            context.waitTicks(20);
            context.runOnClient(client -> {
                requirePrivateDisabled(title);
                var host = Screens.getWidgets(title).stream().filter(widget -> widget.getMessage().getContents() instanceof TranslatableContents text
                    && text.getKey().equals("menu.veiled.host")).map(Button.class::cast).findFirst().orElseThrow();
                host.onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
                if (!(client.gui.screen() instanceof HostOpeningScreen)) throw new AssertionError("Host game did not open the lobby");
            });
            // Without a saved lobby the book asks for a map first.
            context.waitFor(client -> RoomTestAccess.has(client.gui.screen(), "lobby.veiled.opening.back") && !RoomTestAccess.has(client.gui.screen(), "lobby.veiled.tab.invite"));
            context.runOnClient(client -> {
                var opening = client.gui.screen();
                for (var size : List.of(new int[]{854,480}, new int[]{640,360}, new int[]{426,240}, new int[]{320,240})) {
                    opening.resize(size[0], size[1]);
                    RoomTestAccess.assertBounds(opening);
                }
                opening.onClose();
                if (client.gui.screen() != title) throw new AssertionError("Leaving the map choice did not return to the title screen");
                client.gui.setScreen(title);
                code(title).setValue("");
                var page=new MapPage("base","Preview",64,64,new MapProjection(0,0,0,0,1,1),new MapDrawing(PixelLayer.empty(),List.of()),List.of(),List.of());
                var document=new CartographyDefinition("base",false,CartographyDefinition.PageFallback.BASE_PAGE,List.of(page));
                client.gui.setScreen(MapViewerScreen.catalogue(document,"a".repeat(64),title));
            });
            context.waitTicks(5);
            context.runOnClient(client -> {
                if (client.player!=null || !(client.gui.screen() instanceof net.methanium.veiled.client.screen.cartography.viewer.CartographyPanel)) throw new AssertionError("A catalogue preview closed without a player");
                if (ClientCartographyState.book()!=null) throw new AssertionError("A catalogue preview modified gameplay cartography");
                client.gui.screen().onClose();
                if (client.gui.screen()!=title) throw new AssertionError("Preview did not return to its parent");
            });
        } finally { context.runOnClient(client -> client.gui.setScreen(original)); }
    }

    private static EditBox code(TitleScreen screen) { return Screens.getWidgets(screen).stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow(); }
    private static void requirePrivateDisabled(TitleScreen screen) {
        var join=Screens.getWidgets(screen).stream().filter(widget -> widget.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals("menu.veiled.join_friend")).findFirst().orElseThrow();
        if (join.active) throw new AssertionError("A nonempty invalid code enabled a connection action");
    }
}
