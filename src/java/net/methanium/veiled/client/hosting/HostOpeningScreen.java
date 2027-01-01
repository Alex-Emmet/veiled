package net.methanium.veiled.client.hosting;

import java.util.List;

import java.util.UUID;
import net.methanium.veiled.client.screen.setup.room.BookLayout;
import net.methanium.veiled.client.screen.setup.room.BookUi;
import net.methanium.veiled.client.screen.setup.room.RoomBookPage;
import net.methanium.veiled.client.screen.setup.room.RoomBookScreen;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.HostLaunchRequest.LaunchMode;
import net.methanium.veiled.hosting.HostLaunchRequest.OverridePolicy;
import net.methanium.veiled.hosting.catalogue.archive.PackageWorkPhase;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.server.hosting.HostedRoomStateStore;
import net.methanium.veiled.server.hosting.RoomProfileRepository;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Opens the saved lobby. Asks for a map first only when there is none to open it with. */
public final class HostOpeningScreen extends RoomBookScreen {
    private enum View { LOOKING, OPENING, CHOOSING, FAILED }
    private record Saved(UUID profile, MapRelease release, int roles, int rules, boolean usable) {}

    private static HostOpeningScreen current;
    private final Screen parent;
    private View view = View.LOOKING;
    private Saved saved;
    private HostController launch;
    private HostLaunchRequest request;
    private HostMapPage maps;
    private boolean chosen;
    private String notice;

    HostOpeningScreen(Screen parent) {
        super(Component.translatable("menu.veiled.host"));
        this.parent = parent;
        current = this;
        var account = Minecraft.getInstance().getUser().getProfileId();
        PrivateHosting.content().supply(() -> find(account)).whenComplete((found, failure) -> Minecraft.getInstance().execute(() -> {
            if (current != this) return;
            if (failure != null) {
                net.methanium.veiled.Veiled.LOGGER.error("The saved lobby could not be opened", failure);
                fail("lobby.veiled.opening.unreadable");
                return;
            }
            saved = found;
            if (found.usable()) open(new HostLaunchRequest(found.profile(), LaunchMode.RESUME_PROFILE, null, OverridePolicy.PRESERVE));
            else choose(found.release() == null && found.roles() == 0 ? null : HostController.MAP_UNUSABLE);
        }));
    }

    private static Saved find(UUID account) throws java.io.IOException {
        var profiles = new RoomProfileRepository(PrivateHosting.storageRoot().resolve("profiles").resolve(account.toString()));
        var profile = profiles.lobby().orElse(null);
        if (profile == null) return new Saved(UUID.randomUUID(), null, 0, 0, false);
        var store = new HostedRoomStateStore(profiles.path(profile).resolve("room.json"));
        if (!store.exists()) return new Saved(profile.id(), null, 0, 0, false);
        try {
            var snapshot = store.load();
            var release = snapshot.selection() == null ? null : PrivateHosting.packages().installed(snapshot.selection());
            int roles = snapshot.config().roster().configuration().possibleRoleIds().size();
            int rules = (int) GameSettingCatalog.all().stream().filter(rule -> rule.overrideValue(snapshot.config().gameOverrides()) != null).count();
            return new Saved(profile.id(), release, roles, rules, release != null && release.releaseId().equals(snapshot.releaseId()));
        } catch (java.io.IOException damaged) {
            net.methanium.veiled.Veiled.LOGGER.warn("The saved lobby setup is damaged; asking for a map", damaged);
            return new Saved(profile.id(), null, 1, 0, false);
        }
    }

    private void open(HostLaunchRequest request) {
        notice = null;
        view = View.OPENING;
        this.request = request;
        PrivateHosting.startHost(request, this);
        launch = PrivateHosting.host();
        if (launch == null || launch.state() == HostController.State.FAILED || launch.state() == HostController.State.CLOSED) fail("hosting.veiled.start_failed");
    }
    private void choose(String reason) {
        view = View.CHOOSING;
        notice = reason;
        if (maps == null) maps = new HostMapPage(this, new HostMapPage.Target() {
            @Override public boolean room() { return false; }
            @Override public void choose(MapRelease release, boolean clearRules) {
                if (PrivateHosting.busy()) return;
                chosen = true;
                notice = null;
                request = new HostLaunchRequest(saved.profile(), LaunchMode.HOST_SELECTED, release,
                    clearRules ? OverridePolicy.CLEAR : OverridePolicy.PRESERVE);
                PrivateHosting.startHost(request, HostOpeningScreen.this);
                launch = PrivateHosting.host();
            }
            @Override public HostMapPage.Status status() {
                if (launch == null || !opening()) return null;
                var release = launch.release();
                boolean downloading = launch.downloaded() < release.archiveBytes();
                return HostMapPage.progress(downloading && launch.downloaded() > 0 ? PackageWorkPhase.DOWNLOADING : PackageWorkPhase.VERIFYING_ARCHIVE,
                    release.displayName(), Math.min(launch.downloaded(), release.archiveBytes()), release.archiveBytes(), HostOpeningScreen.this::stop);
            }
        });
    }
    private void fail(String reason) {
        view = View.FAILED;
        notice = reason;
    }
    private void stop() {
        if (launch != null && launch == PrivateHosting.host() && launch.state() != HostController.State.RUNNING) launch.close();
        launch = null;
    }
    private boolean opening() {
        return launch != null && launch == PrivateHosting.host() && switch (launch.state()) {
            case INSTALLING, OPENING_WORLD, PREPARING -> true;
            case RUNNING, STOPPING, CLOSED, FAILED -> false;
        };
    }

    @Override public void tick() {
        if (launch != null && (launch.state() == HostController.State.FAILED || launch.state() == HostController.State.CLOSED)) {
            String error = launch.error() == null ? "hosting.veiled.start_failed" : launch.error();
            boolean worldStarted = launch.worldStarted();
            launch = null;
            if (chosen && !worldStarted || HostController.MAP_UNUSABLE.equals(error)) choose(error);
            else fail(error);
        }
        super.tick();
    }

    @Override protected RoomBookPage page() { return view == View.CHOOSING ? maps : this::openingPage; }

    @Override protected void build(BookUi ui, BookLayout layout) {
        boolean choosing = view == View.CHOOSING;
        tabs(choosing ? List.of(tab("map", 0xFFF0CB45)) : List.of(tab("invite", 0xFF62C6BC), tab("map", 0xFFF0CB45), tab("roles", 0xFFB3242E),
            tab("rules", 0xFF9A9A9A), tab("start", 0xFF6FAF4E)), choosing ? "map" : "invite", ignored -> {});
        page().build(ui, layout.right());

        var left = layout.left();
        ui.text(left.left(), left.top(), left.width(), BookUi.bold(Component.translatable(choosing ? "lobby.veiled.opening.choose" : "lobby.veiled.book.players")), BookUi.INK);
        ui.rule(left, left.top() + 12);
        int y = left.top() + 16, footer = BookLayout.footer(left);
        if (choosing) {
            y += 4;
            y += ui.wrapped(left.left(), y, left.width(), 6, Component.translatable("lobby.veiled.opening.choose.help"), BookUi.INK) + 8;
            if (notice != null) ui.wrapped(left.left(), y, left.width(), 6, Component.translatable(notice), BookUi.RED);
        } else {
            var user = minecraft.getUser();
            ui.face(user.getProfileId(), left.left(), y, 10, false);
            ui.text(left.left() + 15, y + 1, BookUi.bold(Component.translatable("lobby.veiled.book.you")), BookUi.INK);
            ui.right(left.right(), y + 1, Component.translatable("lobby.veiled.person.host"), BookUi.FADE);
            ui.wrapped(left.left(), y + 26, left.width(), 3, Component.translatable("lobby.veiled.book.nobody"), BookUi.FADE);
            if (view == View.FAILED) {
                ui.wrapped(left.left(), y + 60, left.width(), 6, Component.translatable(notice), BookUi.RED);
                if (saved != null) {
                    ui.button("again", new UiRect(left.left(), footer - 42, left.right(), footer - 22), Component.translatable("lobby.veiled.code.retry"), true, null,
                        () -> open(request));
                    ui.linkRight("other_map", left.right(), footer - 16, Component.translatable("lobby.veiled.opening.other_map"), BookUi.RED, () -> choose(null));
                }
            } else ui.center(left, footer - 30, Component.translatable("lobby.veiled.opening.wait"), BookUi.FADE);
        }
        if (launch == null || launch.state() == HostController.State.INSTALLING)
            ui.link("title", left.left(), left.bottom() - 12, Component.translatable("lobby.veiled.opening.back"), BookUi.FADE, this::leave);
    }
    private static Tab tab(String id, int color) {
        return new Tab(id, Component.translatable("lobby.veiled.tab." + id), color, id.equals("roles"), 0, 0, false);
    }

    private void openingPage(BookUi ui, UiRect page) {
        boolean tight = page.height() < 205;
        int top = page.top() + (tight ? 0 : 2);
        ui.center(page, top, Component.translatable("hosting.veiled.invite.title"), BookUi.FADE);
        ui.center(page, top + 18, Component.translatable(view == View.FAILED ? "hosting.veiled.invite.no_code" : "lobby.veiled.code.preparing"), BookUi.INK);
        int y = top + (tight ? 50 : 52);
        ui.rule(page, y);
        if (saved == null || saved.release() == null || chosen) return;

        y += 8;
        ui.text(page.left(), y, page.width(), BookUi.bold(Component.translatable("lobby.veiled.opening.last_time")), BookUi.INK);
        y += 14;
        int pictureWidth = Math.min(96, page.width() * 2 / 5), pictureHeight = pictureWidth * 5 / 8;
        var picture = new UiRect(page.left(), y, page.left() + pictureWidth, y + pictureHeight);
        var release = saved.release();
        var image = MapPictures.of(release);
        ui.paint((graphics, hovered) -> HostMapPage.picture(ui, graphics, picture, image, release.displayName()));
        int x = picture.right() + 6, width = page.right() - x;
        ui.text(x, y + 2, width, Component.literal(release.displayName()), BookUi.INK);
        ui.text(x, y + 14, width, Component.translatable("lobby.veiled.opening.roles", saved.roles()), BookUi.FADE);
        ui.text(x, y + 26, width, Component.translatable("lobby.veiled.opening.rules", saved.rules()), BookUi.FADE);
        ui.wrapped(page.left(), picture.bottom() + 10, page.width(), 4, Component.translatable("lobby.veiled.opening.nobody_yet"), BookUi.FADE);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractPanorama(graphics, delta);
        super.extractBackground(graphics, mouseX, mouseY, delta);
    }

    /** True while the book hides this screen, so its own controls must not react. */
    public static boolean covers(Screen screen) {
        return current != null && current.opening() && (screen instanceof LevelLoadingScreen || screen instanceof GenericMessageScreen
            || net.methanium.veiled.client.screen.setup.room.RoomNavigation.joining(screen));
    }

    /** Draws the book over the vanilla loading screens, which keep doing their work underneath. */
    public static boolean coverLoading(Screen screen, GuiGraphicsExtractor graphics) {
        if (!covers(screen)) return false;
        var opening = current;
        if (opening.view == View.CHOOSING) opening.view = View.OPENING;
        if (opening.width != screen.width || opening.height != screen.height) opening.resize(screen.width, screen.height);
        else opening.rebuild();
        graphics.fill(0, 0, screen.width, screen.height, 0xFF07090D);
        opening.extractRenderState(graphics, -1, -1, 0);
        return true;
    }

    /** A start that fails inside the world ends on the title screen. This brings back the page that says why. */
    static void returnAfterFailure(Minecraft client) {
        var opening = current;
        if (opening == null || opening.launch == null) return;
        switch (opening.launch.state()) {
            case RUNNING -> forget();
            case FAILED, CLOSED -> {
                if (client.gui.screen() instanceof ConnectScreen) forget();
                else if (client.gui.screen() != opening && client.player == null && client.level == null && client.getSingleplayerServer() == null)
                    client.gui.setScreen(opening);
            }
            case INSTALLING, OPENING_WORLD, PREPARING, STOPPING -> { }
        }
    }

    /** Ends this page for good, once its lobby is open or the player has left on purpose. */
    public static void forget() {
        if (current != null && current.maps != null) current.maps.close();
        current = null;
    }

    private void leave() {
        stop();
        forget();
        minecraft.gui.setScreen(parent);
    }
    @Override public void onClose() {
        if (view == View.CHOOSING && maps.back()) return;
        if (launch == null || launch.state() == HostController.State.INSTALLING) leave();
    }
}
