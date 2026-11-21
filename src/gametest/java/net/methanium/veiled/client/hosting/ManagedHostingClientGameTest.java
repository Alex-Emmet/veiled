package net.methanium.veiled.client.hosting;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.payload.setup.map.SelectHostedMapPayload;
import net.methanium.veiled.network.payload.setup.map.SelectionLedgerPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.methanium.veiled.client.InventorySweepBarrierClient;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen;
import net.methanium.veiled.client.screen.setup.settings.SetupGameSettingsScreen;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.session.SharingMode;
import net.methanium.veiled.server.ManagedInventorySweepProbe;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class ManagedHostingClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        var fixture = new ManagedHostingFixture();
        net.methanium.veiled.hosting.catalogue.release.MapRelease release;
        try (var world = context.worldBuilder().create()) {
            var publication = new AtomicReference<CompletableFuture<Void>>();
            world.getServer().runOnServer(server -> publication.set(fixture.publish(server)));
            try {
                context.waitFor(client -> publication.get().isDone());
                publication.get().join();
            } finally { world.getServer().runOnServer(server -> fixture.close()); }
            try {
                release = fixture.install();
                new InstalledPackageRepairChecks(release).run();
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }

        try {
            context.runOnClient(client -> checkReleaseDetails(client, release));
            context.runOnClient(client -> PrivateHosting.startHost(release, SharingMode.LAN_ONLY, AdmissionPolicy.CODE_ONLY, client.gui.screen()));
            context.waitFor(client -> PrivateHosting.host() != null && (PrivateHosting.host().state() == HostController.State.RUNNING
                || PrivateHosting.host().state() == HostController.State.FAILED));
            var controller = context.computeOnClient(client -> PrivateHosting.host());
            if (controller.state() != HostController.State.RUNNING) throw new AssertionError("Managed host failed: " + controller.error());
            if (!controller.lanReady()) throw new AssertionError("Managed host did not publish to LAN");
            context.waitFor(client -> ClientRoomState.view() != null
                && ClientRoomState.view().capabilities().editSetup() && ClientRoomState.view().capabilities().manageSharing());
            var server = controller.server();
            await(context, CompletableFuture.runAsync(() -> {
                var manager = ServerRuntime.get(server);
                var owner = server.getPlayerList().getPlayer(controller.context().owner());
                if (owner == null) throw new AssertionError("Managed owner did not join");
                if (!manager.installedSources() || !manager.privateWaitingRestricted(owner))
                    throw new AssertionError("Managed host did not use installed sources and private waiting restrictions");
                if (owner.containerMenu != owner.inventoryMenu || !net.methanium.veiled.server.runtime.InventoryPolicy.isEmpty(owner)
                        || !owner.inventoryMenu.getCarried().isEmpty()) throw new AssertionError("Owner inventory was not compliant");
                ManagedInventorySweepProbe.start(manager, owner);
            }, server));

            context.runOnClient(client -> {
                RoomNavigation.openRoot();
                net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(RoomNavigation.root(), "screen.veiled.dashboard.rules");
                if (client.gui.screen() != RoomNavigation.root()) throw new AssertionError("Rules replaced the persistent shell");
            });
            context.waitFor(client -> ClientSetupSnapshotState.available() != null);
            context.runOnClient(client -> checkHostLayouts(client));
            context.runOnClient(client -> checkAdmissionDrawer(client));
            context.runOnClient(client -> RoomNavigation.openRoot());
            context.takeScreenshot("managed-room-invite");
            var settings = context.computeOnClient(client -> {
                var dashboard = new SetupDashboardScreen();
                client.gui.setScreen(dashboard);
                click(dashboard, "screen.veiled.dashboard.rules");
                if (client.gui.screen() != dashboard || Screens.getWidgets(dashboard).stream()
                        .noneMatch(widget -> widget instanceof net.minecraft.client.gui.components.EditBox && widget.visible))
                    throw new AssertionError("Rules did not mount in the setup dashboard");
                return dashboard;
            });
            long direct = await(context, CompletableFuture.supplyAsync(ManagedInventorySweepProbe::enforceDirectly, server));
            context.waitFor(client -> InventorySweepBarrierClient.delivered() >= direct);
            context.runOnClient(client -> {
                if (client.gui.screen() != settings) throw new AssertionError("Direct inventory sweep replaced settings");
            });
            long scheduled = await(context, CompletableFuture.supplyAsync(ManagedInventorySweepProbe::armScheduled, server));
            context.waitFor(client -> InventorySweepBarrierClient.delivered() >= scheduled);
            context.runOnClient(client -> {
                if (client.gui.screen() != settings) throw new AssertionError("Scheduled inventory sweep replaced settings");
            });
            long repeated = await(context, CompletableFuture.supplyAsync(ManagedInventorySweepProbe::armScheduled, server));
            context.waitFor(client -> InventorySweepBarrierClient.delivered() >= repeated);
            context.runOnClient(client -> {
                if (client.gui.screen() != settings) throw new AssertionError("Repeated inventory sweep replaced settings");
            });
            await(context, CompletableFuture.runAsync(() -> {
                if (ManagedInventorySweepProbe.closes() != 0) throw new AssertionError("Inventory sweeps closed a menu");
            }, server));
            long external = await(context, CompletableFuture.supplyAsync(() -> {
                var owner=server.getPlayerList().getPlayer(controller.context().owner());
                var storage=new net.minecraft.world.SimpleContainer(27);
                storage.setItem(0,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND));
                var menu=net.minecraft.world.inventory.ChestMenu.threeRows(1,owner.getInventory(),storage);
                owner.containerMenu=menu;
                owner.connection.send(new net.minecraft.network.protocol.game.ClientboundOpenScreenPacket(1,menu.getType(),Component.literal("Sweep fixture")));
                long sequence=ManagedInventorySweepProbe.enforceDirectly();
                if(owner.containerMenu!=owner.inventoryMenu || storage.getItem(0).isEmpty())
                    throw new AssertionError("External-menu cleanup did not preserve foreign storage");
                if(ManagedInventorySweepProbe.closes()!=1)throw new AssertionError("External menu did not close exactly once");
                return sequence;
            },server));
            context.waitFor(client -> InventorySweepBarrierClient.delivered() >= external);
            context.runOnClient(client -> {
                if(client.gui.screen()!=RoomNavigation.root())throw new AssertionError("External close did not return to the room");
            });
            long settled=await(context,CompletableFuture.supplyAsync(ManagedInventorySweepProbe::armScheduled,server));
            context.waitFor(client -> InventorySweepBarrierClient.delivered()>=settled);
            await(context,CompletableFuture.runAsync(() -> {
                if(ManagedInventorySweepProbe.closes()!=1)throw new AssertionError("Settled external menu closed again");
            },server));
            context.waitFor(client -> ClientSetupSnapshotState.revisionsCurrent());
            context.runOnClient(client -> checkMapSelection(client, release));
            new ManagedMapSelectionChecks(context, server, controller.context().owner(), release).run();
        } finally {
            var controller = context.computeOnClient(client -> PrivateHosting.host());
            if (controller != null && controller.server() != null)
                await(context, CompletableFuture.runAsync(ManagedInventorySweepProbe::stop, controller.server()));
            context.runOnClient(client -> { if (PrivateHosting.host() != null) PrivateHosting.host().close(); });
            context.waitFor(client -> client.getSingleplayerServer() == null && client.player == null);
            context.runOnClient(client -> client.gui.setScreen(new net.minecraft.client.gui.screens.TitleScreen()));
            try { PrivateHosting.packages().remove(release.selection().archiveSha256()); }
            catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }
    }
    private static void checkReleaseDetails(net.minecraft.client.Minecraft client,
            net.methanium.veiled.hosting.catalogue.release.MapRelease release) {
        var parent = client.gui.screen();
        var details = new MapReleaseDetails(parent, release);
        try {
            client.gui.setScreen(details);
            click(details, "hosting.veiled.copy_full_identifier");
            if (!release.selection().archiveSha256().equals(client.keyboardHandler.getClipboard()))
                throw new AssertionError("Release details copied a different archive hash");
        } finally {
            details.onClose();
        }
    }

    private static void checkMapSelection(net.minecraft.client.Minecraft client, net.methanium.veiled.hosting.catalogue.release.MapRelease release) {
        var room = ClientRoomState.view();
        var snapshot = ClientSetupSnapshotState.current();
        var packets = new ArrayDeque<CustomPacketPayload>();
        var clock = new AtomicLong();
        var selection = new ClientHostedMapSelection(packets::add, clock::get);
        var projectedRoom = new net.methanium.veiled.network.view.setup.room.RoomView(room.roomEpoch(), room.roomRevision() + 1, room.mode(), room.stage(),
            room.surface(), room.capabilities(), room.configRevision() + 1, room.editorContextRevision(), room.rosterRevision(),
            room.publicRulesRevision(), room.players(), room.startStatus(), room.matchId(), room.resultMatchId(), room.waitingCycle(), room.selectionRevision());
        var projectedSnapshot = new net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload(snapshot.roomEpoch(), snapshot.configRevision() + 1,
            snapshot.editorContextRevision(), snapshot.rosterRevision(), snapshot.requestId(), snapshot.revision() + 1,
            snapshot.matchSetup(), snapshot.rosterSetup(), snapshot.gameSettings(), snapshot.matchPresets(), snapshot.matchPresetLoadFailed());
        Runnable restore = () -> {
            selection.clear();
            setStatic(ClientRoomState.class, "view", room);
            setStatic(ClientSetupSnapshotState.class, "current", snapshot);
        };

        try {
            var model = net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.get();
            model.stage(new net.methanium.veiled.network.payload.setup.snapshot.SetupPatch(
                new net.methanium.veiled.network.payload.setup.snapshot.SetupPatch.MapSelection(release.selection().mapId(), false),
                null, null, null, null, java.util.List.of(), false, java.util.List.of()));
            if (!model.dirty() || selection.submit(release, false))
                throw new AssertionError("Dirty draft did not block map submission");
            net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel.clear();
            setStatic(ClientSetupSnapshotState.class, "current", null);
            if (selection.submit(release, false)) throw new AssertionError("Missing snapshot did not block submission");
            setStatic(ClientSetupSnapshotState.class, "current", snapshot);
            if (!selection.submit(release, false)) throw new AssertionError("Map submission rejected");
            var request = discoverSelection(selection, packets);
            var applied = new SetupApplyResultPayload(room.roomEpoch(), request.stamp().operation(),
                SetupApplyResultPayload.Status.APPLIED, room.configRevision() + 1, "");
            var terminal = new SelectHostedMapPayload.Result(room.roomEpoch(), request.stamp(),
                SelectHostedMapPayload.Result.Kind.TERMINAL, applied, "");
            var parent = client.gui.screen();
            var browser = new HostCatalogueScreen(parent, true);
            client.gui.setScreen(browser);
            browser.onClose();
            clock.addAndGet(5_000_000_000L);
            selection.retry();
            if (packets.remove() != request || !selection.awaitingResult())
                throw new AssertionError("Closing or retrying replaced the submitted operation");
            selection.receive(terminal);
            if (!selection.busy()) throw new AssertionError("Receipt completed before projections");
            setStatic(ClientRoomState.class, "view", projectedRoom);
            if (!selection.busy()) throw new AssertionError("Room projection alone completed selection");
            setStatic(ClientSetupSnapshotState.class, "current", projectedSnapshot);
            if (selection.busy()) throw new AssertionError("Matching projections did not complete selection");

            restore.run();
            if (!selection.submit(release, false)) throw new AssertionError("Second map submission rejected");
            var second = discoverSelection(selection, packets);
            var secondResult = new SetupApplyResultPayload(room.roomEpoch(), second.stamp().operation(),
                applied.status(), applied.configRevision(), "");
            var secondTerminal = new SelectHostedMapPayload.Result(room.roomEpoch(), second.stamp(),
                terminal.kind(), secondResult, "");
            setStatic(ClientRoomState.class, "view", projectedRoom);
            setStatic(ClientSetupSnapshotState.class, "current", projectedSnapshot);
            if (!selection.busy()) throw new AssertionError("Projections completed before receipt");
            selection.receive(terminal);
            if (!selection.busy()) throw new AssertionError("Delayed receipt completed a different operation");
            selection.receive(secondTerminal);
            if (selection.busy()) throw new AssertionError("Receipt did not complete projected selection");

            restore.run();
            if (!selection.submit(release, false)) throw new AssertionError("Third map submission rejected");
            discoverSelection(selection, packets);
            setField(ClientHostedMapSelection.class, selection, "owner", new ClientRoomSession.Token(-1));
            selection.receive(terminal);
            if (selection.intent() != null) throw new AssertionError("Stale connection retained operation");

            if (!selection.submit(release, false)) throw new AssertionError("Fourth map submission rejected");
            discoverSelection(selection, packets);
            var revoked = new net.methanium.veiled.network.view.setup.room.RoomView(room.roomEpoch(), room.roomRevision() + 1, room.mode(), room.stage(),
                room.surface(), new net.methanium.veiled.network.view.setup.room.SetupCapabilities(true, false, false, false), room.configRevision(),
                room.editorContextRevision(), room.rosterRevision(), room.publicRulesRevision(), room.players(), room.startStatus(),
                room.matchId(), room.resultMatchId(), room.waitingCycle(), room.selectionRevision());
            setStatic(ClientRoomState.class, "view", revoked);
            selection.receive(terminal);
            if (selection.intent() != null || selection.submit(release, false))
                throw new AssertionError("Revoked capability retained or submitted operation");

            setStatic(ClientRoomState.class, "view", room);
            if (!selection.submit(release, false)) throw new AssertionError("Recovery map submission rejected");
            var stale = discoverSelection(selection, packets);
            selection.receive(new SelectHostedMapPayload.Result(room.roomEpoch(), stale.stamp(),
                SelectHostedMapPayload.Result.Kind.STALE_SCOPE, null, "error.veiled.setup.unavailable"));
            clock.addAndGet(5_000_000_000L);
            selection.retry();
            if (selection.busy() || !packets.isEmpty() || ClientSetupSnapshotState.revisionsCurrent())
                throw new AssertionError("Stale scope did not reconcile setup without replaying the old selection");
        } finally {
            restore.run();
        }
    }
    private static SelectHostedMapPayload discoverSelection(ClientHostedMapSelection selection,
            ArrayDeque<CustomPacketPayload> packets) {
        var request = (SelectionLedgerPayload.Discover) packets.remove();
        selection.receive(new SelectionLedgerPayload.Discovered(request, UUID.randomUUID(), 0));
        return (SelectHostedMapPayload) packets.remove();
    }

    private static void setStatic(Class<?> type, String name, Object value) {
        setField(type, null, name, value);
    }

    private static void setField(Class<?> type, Object instance, String name, Object value) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(instance, value);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static <T> T await(ClientGameTestContext context, CompletableFuture<T> future) {
        context.waitFor(client -> future.isDone());
        return future.join();
    }
    private static void checkAdmissionDrawer(net.minecraft.client.Minecraft client) {
        RoomNavigation.openRoot();
        var root = RoomNavigation.root();
        root.resize(640, 360);
        net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.rules");
        var search = root.children().stream().filter(child -> child instanceof net.minecraft.client.gui.components.EditBox box && box.visible)
            .map(net.minecraft.client.gui.components.EditBox.class::cast).findFirst().orElseThrow();
        root.setFocused(search);
        search.setValue("voice");
        search.setCursorPosition(4);
        search.setHighlightPos(1);
        click(root, "hosting.veiled.access.requests");
        if (client.gui.screen() != root || root.children().contains(search))
            throw new AssertionError("Admission requests did not cover the active Rules input");
        var escape = new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0);
        try {
            if (net.methanium.veiled.client.screen.setup.room.RoomInputRouter.consume(root, escape))
                throw new AssertionError("The first Escape press was consumed before reaching the drawer");
            root.keyPressed(escape);
            if (!net.methanium.veiled.client.screen.setup.room.RoomInputRouter.consume(root, escape))
                throw new AssertionError("Holding Escape traversed more than one room route");
            if (root.getFocused() != search || search.getCursorPosition() != 4 || !search.getHighlighted().equals("oic"))
                throw new AssertionError("Closing requests lost the Rules editor state");
        } finally {
            net.methanium.veiled.client.screen.setup.room.RoomInputRouter.reset();
        }
        search.setValue("");
        root.setFocused(null);
    }

    private static void checkHostLayouts(net.minecraft.client.Minecraft client) {
        for (var locale : java.util.List.of("en_us", "de_de")) {
            net.methanium.veiled.client.support.ClientTestLanguage.withLanguage(ManagedHostingClientGameTest.class, locale, () -> {
                for(var size:java.util.List.of(new int[]{320,240},new int[]{426,240},new int[]{640,360},new int[]{854,480})) {
                    RoomNavigation.openRoot();
                    var root=RoomNavigation.root();
                    root.resize(size[0],size[1]);
                    assertLayout(root);
                    net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.map");
                    assertLayout(root);
                    net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.players");
                    PrivateHosting.openControls(root);
                    if(!(client.gui.screen() instanceof HostControlsScreen controls)||!RoomNavigation.permitted(controls))
                        throw new AssertionError("Root sharing controls did not register");
                    controls.resize(size[0],size[1]);
                    assertLayout(controls);
                    controls.onClose();
                    if(client.gui.screen()!=root)throw new AssertionError("Host controls lost root parent");
                    var dashboard = new SetupDashboardScreen();
                    client.gui.setScreen(dashboard);
                    dashboard.resize(size[0],size[1]);
                    for(var tab:java.util.List.of("overview","players","map","roles","rules","presets")) {
                        if(!tab.equals("overview"))click(dashboard,"screen.veiled.dashboard."+tab);
                        assertLayout(dashboard);
                    }
                    PrivateHosting.openControls(dashboard);
                    if(!(client.gui.screen() instanceof HostControlsScreen setupControls)||!RoomNavigation.permitted(setupControls))
                        throw new AssertionError("Setup sharing controls did not register");
                    setupControls.onClose();
                    if(client.gui.screen()!=dashboard)throw new AssertionError("Host controls lost setup parent");
                }
            });
        }
    }
    private static void assertLayout(net.minecraft.client.gui.screens.Screen screen) {
        var widgets=Screens.getWidgets(screen).stream().filter(widget -> widget.visible).toList();
        if(widgets.stream().filter(HostInvitePanel.PanelButton.class::isInstance).count()!=2)
            throw new AssertionError("Owner invitation missing from "+screen.getClass().getSimpleName());
        for(int i=0;i<widgets.size();i++) {
            var a=widgets.get(i);
            if(a.getX()<0||a.getY()<0||a.getRight()>screen.width||a.getBottom()>screen.height)
                throw new AssertionError("Host widget outside viewport: "+a.getMessage().getString());
            for(int j=i+1;j<widgets.size();j++) {
                var b=widgets.get(j);
                if(a.getX()<b.getRight()&&a.getRight()>b.getX()&&a.getY()<b.getBottom()&&a.getBottom()>b.getY())
                    throw new AssertionError("Host controls overlap in "+screen.getClass().getSimpleName()+": "+a.getMessage().getString()+" / "+b.getMessage().getString());
            }
        }
    }
    private static void click(net.minecraft.client.gui.screens.Screen screen, String key) {
        var button = Screens.getWidgets(screen).stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(widget -> widget.visible && widget.getMessage().getString().equals(Component.translatable(key).getString()))
            .findFirst().orElseThrow();
        if (!screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(button.getX()+button.getWidth()/2.0,
                button.getY()+button.getHeight()/2.0,new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0)),false))
            throw new AssertionError("Menu action was not clickable: "+key);
    }
}
