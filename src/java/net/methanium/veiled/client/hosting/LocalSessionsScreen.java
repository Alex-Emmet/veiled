package net.methanium.veiled.client.hosting;

import java.util.List;
import net.methanium.veiled.hosting.lan.LocalSession;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class LocalSessionsScreen extends Screen {
    private final Screen parent;
    private final List<LocalSession> sessions;
    private int page;
    private record Choice(LocalSession session,java.net.InetSocketAddress endpoint) {}
    private final java.util.Map<Button,LocalSession> joins=new java.util.HashMap<>();
    public LocalSessionsScreen(Screen parent,List<LocalSession> sessions) { super(Component.translatable("hosting.veiled.local_games")); this.parent=parent; this.sessions=List.copyOf(sessions); }
    @Override protected void init() {
        joins.clear();
        var rows=sessions.stream().flatMap(session -> session.endpoints().stream().map(endpoint -> new Choice(session,endpoint))).toList();
        int count=Math.max(1,(height-100)/24),start=page*count;
        for (int i=start; i<Math.min(rows.size(),start+count); i++) {
            var session=rows.get(i).session(); var endpoint=rows.get(i).endpoint();
            var button=addRenderableWidget(Button.builder(Component.literal(session.descriptor().hostDisplayName()+" / "+session.descriptor().mapDisplayName()+" / "+endpoint.getAddress().getHostAddress()),ignored ->
                PrivateHosting.join(this,null,session.descriptor(),endpoint,() -> minecraft.gui.screen()==this && System.nanoTime()-session.receivedAt()<6_000_000_000L))
                .bounds(Math.max(8,width/2-150),36+(i-start)*24,Math.min(300,width-16),20).build());
            button.active=System.nanoTime()-session.receivedAt()<6_000_000_000L;
            joins.put(button,session);
        }
        addRenderableWidget(Button.builder(Component.literal("<"),ignored -> { page=Math.max(0,page-1); rebuildWidgets(); }).bounds(width/2-80,height-50,30,20).build()).active=page>0;
        addRenderableWidget(Button.builder(Component.literal(">"),ignored -> { page++; rebuildWidgets(); }).bounds(width/2+50,height-50,30,20).build()).active=start+count<rows.size();
        addRenderableWidget(Button.builder(Component.translatable("gui.back"),ignored -> onClose()).bounds(width/2-45,height-50,90,20).build());
    }
    @Override public void tick() { joins.forEach((button,session) -> button.active=!PrivateHosting.busy() && System.nanoTime()-session.receivedAt()<6_000_000_000L); }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
