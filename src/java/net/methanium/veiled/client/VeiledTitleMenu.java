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
            if (!(client.gui.screen() instanceof TitleScreen)) closeDiscovery();
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { detach(); closeDiscovery(); });
    }
    private static void closeDiscovery() { if (discovery!=null) discovery.close(); }
    private static void detach() { if (active!=null) { draft=active.controller.raw(); active.controller.close(); active.localJoin.close(); active=null; } }
    private static String key(AbstractWidget widget) { return widget.getMessage().getContents() instanceof TranslatableContents text?text.getKey():""; }
    private static final class Binding {
        final TitleScreen screen;
        final TitleJoinController controller;
        EditBox code;
        Button join,host;
        final java.util.Map<net.methanium.veiled.hosting.protocol.lan.LanKey, Button> rows = new java.util.LinkedHashMap<>();
        final LocalJoinController localJoin;
        int scrollOffset, lanTop, lanBottom;
        MultiLineTextWidget statusText;
        Binding(TitleScreen screen,String draft) {
            this.screen=screen; controller=new TitleJoinController(screen,draft); localJoin=new LocalJoinController(screen,discovery);
            net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents.allowMouseScroll(screen).register((ignored, x, y, horizontal, vertical) -> {
                if (active != this || y < lanTop || y >= lanBottom || x < (screen.width - Math.min(200, screen.width - 16)) / 2
                        || x >= (screen.width + Math.min(200, screen.width - 16)) / 2 || vertical == 0) return true;
                int count = discovery.richTargets().size();
                int perPage = Math.max(1, Math.min(4, (screen.height - 160) / 24));
                int nextOffset = Math.max(0, Math.min(Math.max(0, count - perPage), scrollOffset + (vertical < 0 ? 1 : -1)));
                if (nextOffset == scrollOffset) return true;
                scrollOffset = nextOffset; refresh(); layout(); return false;
            });
        }
        void widgets() {
            var client=Minecraft.getInstance(); var widgets=Screens.getWidgets(screen);
            rows.clear();
            widgets.removeIf(widget -> widget instanceof FriendsButton || REMOVED.contains(key(widget)));
            code=new EditBox(client.font,0,0,1,20,Component.translatable("menu.veiled.code")); code.setMaxLength(64);
            code.setValue(controller.raw()); code.setResponder(controller::input);
            join=Button.builder(Component.translatable("menu.veiled.join"),ignored -> controller.join()).bounds(0,0,1,20).build();
            host=Button.builder(Component.translatable("menu.veiled.host"),ignored -> client.gui.setScreen(new net.methanium.veiled.client.hosting.HostingEntryScreen(screen))).bounds(0,0,1,20).build();
            statusText=new MultiLineTextWidget(0,0,Component.empty(),client.font).setMaxWidth(200).setMaxRows(2);
            widgets.add(code); widgets.add(join); widgets.add(host); widgets.add(statusText);
            controller.renderer(this::refresh); layout();
        }
        void refresh() {
            if (join==null) return;
            var state=controller.state(); boolean allowed=Minecraft.getInstance().allowsMultiplayer() && !PrivateHosting.busy();
            join.setMessage(Component.translatable(state==TitleJoinController.State.PUBLIC?"menu.veiled.join":"menu.veiled.join_friend"));
            join.active=allowed && (state==TitleJoinController.State.PUBLIC || state==TitleJoinController.State.FRIEND); host.active=allowed;
            String status=switch(state) {
                case CHECKING -> "menu.veiled.code_checking";
                case RETIRING -> "menu.veiled.code_retiring";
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
            if (state == TitleJoinController.State.LOOKUP_FAILED || state == TitleJoinController.State.NOT_FOUND
                    || state == TitleJoinController.State.NOT_READY || state == TitleJoinController.State.NOT_ACCEPTING)
                message = message.copy().append(" · ").append(Component.translatable("menu.veiled.code_checking_again"));
            boolean statusVisible = !message.getString().isEmpty();
            boolean layoutChanged = statusText.visible != statusVisible;
            statusText.visible = statusVisible;
            statusText.setMessage(message);
            code.setTooltip(Tooltip.create(message)); join.setTooltip(Tooltip.create(message));
            var targets = discovery.richTargets();
            var present = targets.stream().map(target -> target.listing().key()).collect(java.util.stream.Collectors.toSet());
            var widgets = Screens.getWidgets(screen);
            var iterator = rows.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                if (!present.contains(entry.getKey())) { widgets.remove(entry.getValue()); iterator.remove(); layoutChanged = true; }
            }
            for (var target : targets) {
                var listing = target.listing(); var key = listing.key();
                var button = rows.get(key);
                if (button == null) {
                    button = Button.builder(Component.empty(), ignored -> localJoin.join(key)).bounds(0,0,1,20).build();
                    rows.put(key, button); widgets.add(button); layoutChanged = true;
                }
                var map = listing.mapName().<Component>map(Component::literal).orElseGet(() -> Component.translatable("hosting.veiled.local.no_map"));
                button.setMessage(Component.translatable("menu.veiled.local_game", listing.hostName(), listing.population().connected(), listing.population().capacity(), map));
                button.setTooltip(Tooltip.create(Component.translatable(switch (listing.arrivalHint()) {
                    case WAITING_ROOM -> "hosting.veiled.local.arrival.waiting_room";
                    case PRIVATE_MATCH -> "hosting.veiled.local.arrival.private_match";
                    case PUBLIC_LOBBY -> "hosting.veiled.local.arrival.public_lobby";
                    case SERVER_WAITING -> "hosting.veiled.local.arrival.server_waiting";
                })));
                button.active = allowed;
            }
            int perPage = Math.max(1, Math.min(4, (screen.height - 160) / 24));
            scrollOffset = Math.max(0, Math.min(scrollOffset, Math.max(0, targets.size() - perPage)));
            int index = 0;
            for (var target : targets) {
                var button = rows.get(target.listing().key());
                boolean visible = index >= scrollOffset && index < scrollOffset + perPage;
                if (button.visible != visible) layoutChanged = true;
                button.visible = visible; index++;
            }
            if (layoutChanged) layout();
        }
        void place(AbstractWidget widget,int x,int y,int width) { widget.setPosition(x,y); widget.setWidth(Math.max(1,width)); }
        void layout() {
            int width=screen.width,margin=8,gap=6;
            int side=Math.max(84,Minecraft.getInstance().font.width(host.getMessage())+16);
            int center=Math.min(200,width-2*(margin+gap+side));
            int visibleRows=(int)this.rows.values().stream().filter(button -> button.visible).count();
            int rowCount=(center>=100?2:4) + visibleRows + (statusText.visible?1:0);
            int row=Math.min(24,Math.max(20,screen.height/Math.max(1,rowCount)));
            int y=Math.max(0,Math.min(screen.height/4+48,screen.height-(rowCount-1)*row-24));
            int w=Math.min(200,width-2*margin),x=(width-w)/2;
            if (center>=100) {
                x=(width-center)/2; w=center;
                place(code,x-gap-side,y,side); place(join,x,y,center); place(host,x+center+gap,y,side); y+=row;
            } else {
                place(code,x,y,w); y+=row; place(join,x,y,w); y+=row; place(host,x,y,w); y+=row;
            }
            lanTop = y;
            for (var target : discovery.richTargets()) {
                var button = this.rows.get(target.listing().key());
                if (button != null && button.visible) { place(button,x,y,w); y+=row; }
            }
            lanBottom = y;
            int statusWidth=Math.max(1,Math.min(200,width-16));
            statusText.setX((width-statusWidth)/2); statusText.setY(y); statusText.setMaxWidth(statusWidth);
            if (statusText.visible) y+=row;
            w=Math.min(200,width-2*(margin+24)); int left=(width-w)/2,half=(w-4)/2;
            for (var widget : Screens.getWidgets(screen)) switch(key(widget)) {
                case "menu.options" -> place(widget,left,y,half);
                case "menu.quit" -> place(widget,left+half+4,y,half);
                case "options.language" -> widget.setPosition(left-24,y);
            }
        }
    }
}
