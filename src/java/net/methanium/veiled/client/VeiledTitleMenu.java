package net.methanium.veiled.client;

import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.client.screen.v1.*;
import net.methanium.veiled.client.hosting.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

public final class VeiledTitleMenu {
    private static final Set<String> REMOVED=Set.of("menu.singleplayer","menu.multiplayer","menu.online","menu.playdemo","menu.resetdemo","options.accessibility");
    private static Binding active;
    private static LocalSessionDiscovery discovery;
    private static String draft="";
    private VeiledTitleMenu() {}
    public static void register() {
        ScreenEvents.AFTER_INIT.register((client,screen,width,height) -> {
            if (!(screen instanceof TitleScreen title)) return;
            if (discovery==null) discovery=new LocalSessionDiscovery();
            else discovery.start();
            if (active==null || active.screen!=title) { detach(); active=new Binding(title,draft); }
            active.widgets();
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (discovery != null && client.gui.screen() instanceof TitleScreen) discovery.tick();
            if (active!=null) {
                if (client.gui.screen()!=active.screen) detach(); else active.controller.tick();
            }
            if (!(client.gui.screen() instanceof TitleScreen) && !(client.gui.screen() instanceof LocalSessionsScreen)) closeDiscovery();
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { detach(); closeDiscovery(); });
    }
    private static void closeDiscovery() { if (discovery!=null) discovery.close(); }
    private static void detach() { if (active!=null) { draft=active.controller.raw(); active.controller.close(); active=null; } }
    private static String key(AbstractWidget widget) { return widget.getMessage().getContents() instanceof TranslatableContents text?text.getKey():""; }
    private static final class Binding {
        final TitleScreen screen;
        final TitleJoinController controller;
        EditBox code;
        Button join,host,local,retry,discoveryRetry;
        MultiLineTextWidget statusText, discoveryStatus;
        Binding(TitleScreen screen,String draft) { this.screen=screen; controller=new TitleJoinController(screen,draft,discovery); }
        void widgets() {
            var client=Minecraft.getInstance(); var widgets=Screens.getWidgets(screen);
            widgets.removeIf(widget -> widget instanceof FriendsButton || REMOVED.contains(key(widget)));
            code=new EditBox(client.font,0,0,1,20,Component.translatable("menu.veiled.code")); code.setMaxLength(64);
            code.setValue(controller.raw()); code.setResponder(controller::input);
            join=Button.builder(Component.translatable("menu.veiled.join"),ignored -> controller.join()).bounds(0,0,1,20).build();
            host=Button.builder(Component.translatable("menu.veiled.host"),ignored -> client.gui.setScreen(new net.methanium.veiled.client.hosting.HostingEntryScreen(screen))).bounds(0,0,1,20).build();
            local=Button.builder(Component.translatable("menu.veiled.join_local"),ignored -> controller.local()).bounds(0,0,1,20).build();
            retry=Button.builder(Component.translatable("menu.veiled.code_retry"),ignored -> controller.retryLookup()).bounds(0,0,1,20).build();
            discoveryRetry=Button.builder(Component.translatable("hosting.veiled.local.retry"),ignored -> discovery.refresh()).bounds(0,0,1,20).build();
            statusText=new MultiLineTextWidget(0,0,Component.empty(),client.font).setMaxWidth(200).setMaxRows(2);
            discoveryStatus=new MultiLineTextWidget(0,0,Component.empty(),client.font).setMaxWidth(200).setMaxRows(1);
            widgets.add(code); widgets.add(join); widgets.add(host); widgets.add(local); widgets.add(statusText); widgets.add(discoveryStatus); widgets.add(retry); widgets.add(discoveryRetry);
            controller.renderer(this::refresh); layout();
        }
        void refresh() {
            if (join==null) return;
            var state=controller.state(); boolean allowed=Minecraft.getInstance().allowsMultiplayer() && !PrivateHosting.busy();
            join.setMessage(Component.translatable(state==TitleJoinController.State.PUBLIC?"menu.veiled.join":"menu.veiled.join_friend"));
            join.active=allowed && (state==TitleJoinController.State.PUBLIC || state==TitleJoinController.State.FRIEND); host.active=allowed;
            String status=switch(state) {
                case CHECKING -> "menu.veiled.code_checking";
                case JOINING -> "menu.veiled.code_joining";
                case INVALID -> "menu.veiled.code_invalid_characters";
                case INCOMPLETE -> "menu.veiled.code_incomplete";
                case LOOKUP_FAILED -> "menu.veiled.code_lookup_failed";
                case NOT_FOUND -> "menu.veiled.code_not_found";
                case INCOMPATIBLE -> "menu.veiled.code_incompatible";
                case NOT_READY -> "menu.veiled.code_not_ready";
                case NOT_ACCEPTING -> "menu.veiled.code_not_accepting";
                default -> "menu.veiled.code";
            };
            Component message = state == TitleJoinController.State.FRIEND
                ? controller.resolvedRoom().map(room -> Component.translatable("menu.veiled.code_found", Component.literal(room.hostDisplayName()), Component.literal(room.mapDisplayName())))
                    .orElse(Component.empty())
                : state == TitleJoinController.State.PUBLIC ? Component.empty()
                : state == TitleJoinController.State.INCOMPLETE
                    ? Component.translatable(status, net.methanium.veiled.hosting.protocol.session.JoinCode.LENGTH)
                    : Component.translatable(status);
            boolean statusVisible = !message.getString().isEmpty();
            boolean layoutChanged = statusText.visible != statusVisible;
            statusText.visible = statusVisible;
            statusText.setMessage(message);
            code.setTooltip(Tooltip.create(message)); join.setTooltip(Tooltip.create(message));
            retry.visible = state == TitleJoinController.State.LOOKUP_FAILED;
            retry.active = allowed;
            local.active=allowed;
            boolean localVisible=discovery.hasJoinableSession();
            String discoveryMessage = discovery.failed() ? "hosting.veiled.local.failed"
                : discovery.partial() ? "hosting.veiled.local.partial"
                : localVisible ? null : discovery.searching() ? "hosting.veiled.local.searching" : "hosting.veiled.local.empty";
            var discoveryText = discoveryMessage == null ? Component.empty() : Component.translatable(discoveryMessage);
            if (discovery.partial() && !discovery.failedInterfaces().isEmpty())
                discoveryText = discoveryText.copy().append(" (" + discovery.failedInterfaces() + ")");
            boolean discoveryVisible = localVisible && discoveryMessage != null;
            layoutChanged |= discoveryStatus.visible != discoveryVisible;
            discoveryStatus.visible = discoveryVisible;
            discoveryStatus.setMessage(discoveryText);
            discoveryRetry.visible = localVisible && (discovery.failed() || discovery.partial());
            discoveryRetry.active = discoveryRetry.visible;
            if (local.visible != localVisible) {
                if (!localVisible && screen.getFocused() == local) screen.setFocused(join);
                local.visible=localVisible; layoutChanged = true;
            }
            if (layoutChanged) layout();
        }
        void place(AbstractWidget widget,int x,int y,int width) { widget.setPosition(x,y); widget.setWidth(Math.max(1,width)); }
        void layout() {
            int width=screen.width,margin=8,gap=6;
            int side=Math.max(84,Minecraft.getInstance().font.width(host.getMessage())+16);
            int center=Math.min(200,width-2*(margin+gap+side));
            int rows=(center>=100?2:4) + (local.visible?1:0)
                + (statusText.visible?1:0) + (discoveryStatus.visible?1:0);
            int row=Math.min(24,Math.max(20,screen.height/rows));
            int y=Math.max(0,Math.min(screen.height/4+48,screen.height-(rows-1)*row-24));
            if (center>=100) {
                int x=(width-center)/2; place(code,x-gap-side,y,side); place(join,x,y,center); place(host,x+center+gap,y,side); y+=row;
                place(local,x,y,center);
            } else {
                int w=Math.min(200,width-2*margin),x=(width-w)/2;
                place(code,x,y,w); y+=row; place(join,x,y,w); y+=row; place(host,x,y,w); y+=row; place(local,x,y,w);
            }
            if (local.visible) y+=row;
            int statusWidth=Math.max(1,Math.min(200,width-16));
            statusText.setX((width-statusWidth)/2); statusText.setY(y); statusText.setMaxWidth(Math.max(1,statusWidth-64));
            place(retry,(width-statusWidth)/2+statusWidth-60,y,60);
            if (statusText.visible) y+=row;
            discoveryStatus.setX((width-statusWidth)/2); discoveryStatus.setY(y); discoveryStatus.setMaxWidth(Math.max(1,statusWidth-64));
            place(discoveryRetry,(width-statusWidth)/2+statusWidth-60,y,60);
            if (discoveryStatus.visible) y+=row;
            int w=Math.min(200,width-2*(margin+24)),left=(width-w)/2,half=(w-4)/2;
            for (var widget : Screens.getWidgets(screen)) switch(key(widget)) {
                case "menu.options" -> place(widget,left,y,half);
                case "menu.quit" -> place(widget,left+half+4,y,half);
                case "options.language" -> widget.setPosition(left-24,y);
            }
        }
    }
}
