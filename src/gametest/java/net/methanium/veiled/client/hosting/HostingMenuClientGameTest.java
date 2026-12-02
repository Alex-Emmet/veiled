package net.methanium.veiled.client.hosting;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;

import net.methanium.veiled.client.cartography.*;

import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.methanium.veiled.client.cartography.ClientCartographyState;
import net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.methanium.veiled.hosting.protocol.session.JoinCode;
import net.minecraft.client.gui.narration.NarrationTrigger;
import net.minecraft.client.gui.narration.ScreenNarrationCollector;
import net.minecraft.locale.Language;

@SuppressWarnings("UnstableApiUsage")
public final class HostingMenuClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var original=context.computeOnClient(client -> client.gui.screen());
        var title=context.computeOnClient(client -> new TitleScreen());
        try {
            context.runOnClient(client -> {
                if (client.player!=null) throw new AssertionError("The hosting menu test requires the title screen");
                checkInvitePanel(client.font);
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
                var entry = new HostingEntryScreen(title);
                client.gui.setScreen(entry);
                var newRoom = Screens.getWidgets(entry).stream().filter(widget -> widget instanceof Button
                    && widget.getMessage().getContents() instanceof TranslatableContents text
                    && text.getKey().equals("hosting.veiled.new_room")).findFirst().orElseThrow();
                ((Button) newRoom).onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
                if (!(client.gui.screen() instanceof HostLaunchReviewScreen review)) throw new AssertionError("New room did not open launch review");
                for (int policy = 0; policy < 3; policy++) {
                    for (var size : List.of(new int[]{854,480}, new int[]{640,360}, new int[]{426,240})) {
                        review.resize(size[0], size[1]);
                        for (var widget : Screens.getWidgets(review)) if (widget.visible && (widget.getY() < 0
                                || widget.getY() + widget.getHeight() > review.height || widget.getX() < 0
                                || widget.getX() + widget.getWidth() > review.width))
                            throw new AssertionError("Launch review control outside viewport: " + widget.getMessage().getString());
                    }
                    var picker = Screens.getWidgets(review).stream().filter(widget -> widget instanceof Button
                        && widget.getMessage().getContents() instanceof TranslatableContents text
                        && text.getKey().startsWith("hosting.veiled.policy.")).map(Button.class::cast).findFirst().orElseThrow();
                    picker.onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
                }
                var catalogue = new HostCatalogueScreen(review);
                client.gui.setScreen(catalogue);
                for (var size : List.of(new int[]{854,480}, new int[]{640,360}, new int[]{426,240})) {
                    catalogue.resize(size[0], size[1]);
                    Screens.getWidgets(catalogue).stream().filter(widget -> widget.getMessage().getContents() instanceof TranslatableContents text
                        && text.getKey().equals("hosting.veiled.repair")).findFirst().orElseThrow();
                }
                catalogue.onClose();
                if (client.gui.screen() != review) throw new AssertionError("Catalogue did not return to launch review");
                review.onClose();
                if (client.gui.screen() != entry) throw new AssertionError("Launch review did not return to hosting entry");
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

    private static HostController.InviteView invite(HostController.CodeState state, String code, boolean warning) {
        return new HostController.InviteView(code == null ? null : new JoinCode(code), state, true, true, warning, warning);
    }

    private static void checkInvitePanel(net.minecraft.client.gui.Font font) {
        var previous = Language.getInstance();
        try {
            for (var locale : List.of("en_us", "de_de")) {
                var translations = new java.util.HashMap<String, String>();
                try (var stream = HostingMenuClientGameTest.class.getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
                    Language.loadFromJson(java.util.Objects.requireNonNull(stream), translations::put);
                } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
                Language.inject(new Language() {
                    @Override public String getOrDefault(String key, String fallback) { return translations.getOrDefault(key, previous.getOrDefault(key, fallback)); }
                    @Override public boolean has(String key) { return translations.containsKey(key) || previous.has(key); }
                    @Override public boolean isDefaultRightToLeft() { return false; }
                    @Override public net.minecraft.util.FormattedCharSequence getVisualOrder(net.minecraft.network.chat.FormattedText text) { return previous.getVisualOrder(text); }
                });
                checkInviteLocale(font);
            }
        } finally { Language.inject(previous); }
    }

    private static void checkInviteLocale(net.minecraft.client.gui.Font font) {
        var snapshot = new AtomicReference<>(invite(HostController.CodeState.CONFIRMED, "H7K2", false));
        var owner = new AtomicBoolean(true);
        var clipboard = new ArrayList<String>();
        var panel = new HostInvitePanel(snapshot::get, owner::get, clipboard::add, () -> null);
        var widgets = new ArrayList<Button>();
        int expanded = panel.measure(font, 320, 400);
        if (expanded != HostInvitePanel.COMPACT_HEIGHT) throw new AssertionError("Invitation changed its fixed height with extra space");
        panel.init(font, 10, 15, widgets::add);
        assertInviteBounds(widgets, 10, 15, 320, expanded);
        int compact = panel.measure(font, 320, HostInvitePanel.COMPACT_HEIGHT);
        if (compact != HostInvitePanel.COMPACT_HEIGHT) throw new AssertionError("Expected compact invitation");
        widgets.clear();
        panel.init(font, 10, 15, widgets::add);
        assertInviteBounds(widgets, 10, 15, 320, compact);
        var details = (HostInvitePanel.PanelButton) widgets.get(0);
        var copy = widgets.get(1);
        if (!details.getMessage().getString().contains("H7K2") || !copy.active) throw new AssertionError("Confirmed code missing");
        if (details.showsDetails()) throw new AssertionError("Details started pinned");
        details.onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
        if (!details.showsDetails()) throw new AssertionError("Details did not pin");
        details.onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
        if (details.showsDetails()) throw new AssertionError("Details did not unpin");
        details.setFocused(true);
        if (!details.showsDetails()) throw new AssertionError("Focus did not expose details");
        details.setFocused(false);
        var narration = new ScreenNarrationCollector();
        narration.update(details::updateNarration, NarrationTrigger.KEYBOARD);
        if (!narration.collectNarrationText(true).contains("H7K2")) throw new AssertionError("Narration omitted full code");

        snapshot.set(invite(HostController.CodeState.CONFIRMED, "9ABC", false));
        copy.onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
        if (!clipboard.equals(List.of("9ABC"))) throw new AssertionError("Copy did not use current snapshot");
        owner.set(false);
        copy.onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
        if (clipboard.size() != 1) throw new AssertionError("Copy ignored lost authority");
        panel.tick(font);
        if (copy.active || details.active) throw new AssertionError("Authority loss did not disable controls");
        owner.set(true);
        for (var state : List.of(HostController.CodeState.UNAVAILABLE, HostController.CodeState.UPDATING,
                HostController.CodeState.UNCONFIRMED, HostController.CodeState.LAN_ONLY, HostController.CodeState.PREPARING)) {
            snapshot.set(invite(state, null, false));
            copy.onPress(new net.minecraft.client.input.KeyEvent(32, 0, 0));
            if (clipboard.size() != 1) throw new AssertionError("Copied unavailable code: " + state);
            if (panel.tick(font) || copy.active || !details.active) throw new AssertionError("State change did not update compact controls: " + state);
            narration.update(details::updateNarration, NarrationTrigger.KEYBOARD);
            if (!narration.collectNarrationText(true).contains(details.description().getString())) throw new AssertionError("Narration omitted details: " + state);
        }
        snapshot.set(invite(HostController.CodeState.CONFIRMED, "H7K2", true));
        panel.tick(font);
        if (!copy.active || !details.description().getString().contains(net.minecraft.network.chat.Component.translatable("hosting.veiled.invite.map_update_failed").getString()))
            throw new AssertionError("Map warning disabled or omitted confirmed code");

        int minimum = 12 + 2 * (12 + font.width("…"));
        widgets.clear();
        panel.measure(font, minimum, HostInvitePanel.COMPACT_HEIGHT);
        panel.init(font, 0, 0, widgets::add);
        details = (HostInvitePanel.PanelButton) widgets.get(0);
        var label = details.getMessage().getString();
        if (!label.equals("…") && !label.contains("H7K2")) throw new AssertionError("Narrow label shortened the code: " + label);
        if (!details.description().getString().contains("H7K2")) throw new AssertionError("Narrow details omitted code");
        assertInviteBounds(widgets, 0, 0, minimum, HostInvitePanel.COMPACT_HEIGHT);

        boolean rawCodeSeen = false;
        for (int width = minimum; width <= 320; width++) {
            widgets.clear();
            panel.measure(font, width, HostInvitePanel.COMPACT_HEIGHT);
            panel.init(font, 0, 0, widgets::add);
            label = widgets.get(0).getMessage().getString();
            if (label.equals("H7K2")) rawCodeSeen = true;
            if (!label.equals("…") && !label.contains("H7K2")) throw new AssertionError("Partial code at width " + width);
        }
        if (!rawCodeSeen) throw new AssertionError("No raw-code fallback at narrow widths");

        snapshot.set(invite(HostController.CodeState.CONFIRMED, "H7K2", false));
        int shortHeight = panel.measure(font, 140, 1000);
        snapshot.set(invite(HostController.CodeState.UNCONFIRMED, null, true));
        int longHeight = panel.measure(font, 140, 1000);
        if (longHeight != shortHeight) throw new AssertionError("Status changed invitation height");
        widgets.clear();
        panel.init(font, 0, 0, widgets::add);
        var before = widgets.stream().map(w -> List.of(w.getX(), w.getY(), w.getWidth(), w.getHeight())).toList();
        snapshot.set(invite(HostController.CodeState.CONFIRMED, "H7K2", false));
        if (panel.tick(font)) throw new AssertionError("Status requested a structural rebuild");
        var after = widgets.stream().map(w -> List.of(w.getX(), w.getY(), w.getWidth(), w.getHeight())).toList();
        if (!before.equals(after)) throw new AssertionError("Status moved invitation controls");
    }

    private static void assertInviteBounds(List<Button> widgets, int x, int y, int width, int height) {
        if (widgets.size() != 2) throw new AssertionError("Expected two invitation controls");
        for (var button : widgets) {
            if (button.getX() < x || button.getY() < y || button.getX() + button.getWidth() > x + width || button.getY() + button.getHeight() > y + height)
                throw new AssertionError("Invitation control outside reserved bounds");
        }
        if (widgets.get(0).getX() + widgets.get(0).getWidth() > widgets.get(1).getX()) throw new AssertionError("Invitation controls overlap");
    }
    private static EditBox code(TitleScreen screen) { return Screens.getWidgets(screen).stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow(); }
    private static void requirePrivateDisabled(TitleScreen screen) {
        var join=Screens.getWidgets(screen).stream().filter(widget -> widget.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals("menu.veiled.join_friend")).findFirst().orElseThrow();
        if (join.active) throw new AssertionError("A nonempty invalid code enabled a connection action");
    }
}
