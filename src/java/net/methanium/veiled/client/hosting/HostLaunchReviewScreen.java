package net.methanium.veiled.client.hosting;

import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.hosting.HostCompatibility;
import net.methanium.veiled.hosting.HostLaunchRequest.LaunchMode;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.session.SharingMode;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class HostLaunchReviewScreen extends Screen {
    private final Screen parent;
    private final SavedRoomProfilesModel.Saved saved;
    private HostLaunchDraft draft;
    private HostController launch;
    private String failure;
    private Button start;

    HostLaunchReviewScreen(Screen parent, MapRelease release) {
        this(parent, null, release);
    }

    HostLaunchReviewScreen(Screen parent, SavedRoomProfilesModel.Saved saved, MapRelease release) {
        super(Component.translatable("menu.veiled.host"));
        this.parent = parent;
        this.saved = saved;
        draft = new HostLaunchDraft(saved == null ? UUID.randomUUID() : saved.profile().id(),
            saved == null ? LaunchMode.HOST_SELECTED : LaunchMode.RESUME_PROFILE,
            release, SharingMode.LAN_ONLY, AdmissionPolicy.HOST_APPROVAL, false);
    }

    @Override protected void init() {
        int w = Math.min(340, width - 16), x = (width - w) / 2, y = height / 2 - 60;
        if (!draft.resume()) addRenderableWidget(Button.builder(Component.translatable("screen.veiled.dashboard.select_or_update_map"), b ->
            minecraft.gui.setScreen(new HostCatalogueScreen(this, chosen -> {
                draft = new HostLaunchDraft(draft.profile(), draft.mode(), chosen, draft.sharing(), draft.admission(), draft.allowOfflineAccounts());
                failure = null;
            }))).bounds(x, y, w, 20).build()).active = launch == null;
        int optionWidth = (w - 8) / 3;
        y += 48;
        addRenderableWidget(HostLaunchOptions.sharing(draft::sharing, value -> {
            draft = new HostLaunchDraft(draft.profile(), draft.mode(), draft.release(), value, draft.admission(), draft.allowOfflineAccounts());
            rebuildWidgets();
        }, new UiRect(x, y, x + optionWidth, y + 20))).active = launch == null;
        addRenderableWidget(HostLaunchOptions.admission(draft::admission, value -> {
            draft = new HostLaunchDraft(draft.profile(), draft.mode(), draft.release(), draft.sharing(), value, draft.allowOfflineAccounts());
            rebuildWidgets();
        }, new UiRect(x + optionWidth + 4, y, x + 2 * optionWidth + 4, y + 20))).active = launch == null;
        var offline = addRenderableWidget(Button.builder(CommonComponents.optionStatus(
            Component.translatable("hosting.veiled.allow_offline_accounts"), draft.allowOfflineAccounts()), b -> {
            draft = new HostLaunchDraft(draft.profile(), draft.mode(), draft.release(), draft.sharing(), draft.admission(), !draft.allowOfflineAccounts());
            rebuildWidgets();
        }).bounds(x + 2 * (optionWidth + 4), y, optionWidth, 20).build());
        offline.active = launch == null;
        offline.setTooltip(Tooltip.create(Component.translatable("hosting.veiled.allow_offline_accounts.description")));
        y += 24;
        start = addRenderableWidget(Button.builder(Component.translatable(draft.resume()
            ? "hosting.veiled.resume_room" : "hosting.veiled.host_this_version"), b -> launch())
            .bounds(x, y, (w - 4) / 2, 20).build());
        start.active = launch == null && blocker() == null;
        addRenderableWidget(Button.builder(launch == null ? CommonComponents.GUI_BACK : Component.translatable("gui.cancel"), b -> onClose())
            .bounds(x + (w + 4) / 2, y, (w - 4) / 2, 20).build());
    }

    private Component blocker() {
        if (PrivateHosting.busy()) return Component.translatable("hosting.veiled.busy");
        if (!minecraft.allowsMultiplayer()) return Component.translatable("hosting.veiled.multiplayer_disabled");
        if (draft.sharing() != SharingMode.LAN_ONLY && !PrivateHosting.configuration().relayConfigured())
            return Component.translatable("hosting.veiled.resume.relay_unconfigured");
        if (draft.resume()) {
            if (saved.selection() == null || saved.mapName() == null)
                return Component.translatable("hosting.veiled.profiles.map_unavailable");
            return saved.incompatibility() == null ? null : incompatible(saved.incompatibility());
        }
        var release = draft.release();
        if (release == null) return Component.translatable("hosting.veiled.no_selected_map");
        var required = release.compatibility();
        var current = HostCompatibility.current(required.requiredStemIds());
        if (!required.canLoadOn(current)) return incompatible(required.mismatches(current).getFirst().category());
        return null;
    }

    private static Component incompatible(String category) {
        return Component.translatable("hosting.veiled.compatibility_mismatch",
            Component.translatable("hosting.veiled.compatibility." + category));
    }

    private void launch() {
        if (launch != null || blocker() != null) return;
        failure = null;
        PrivateHosting.startHost(draft.request(), draft.sharing(), draft.admission(), this);
        launch = PrivateHosting.host();
        rebuildWidgets();
    }

    @Override public void tick() {
        if (launch != null && (launch.state() == HostController.State.FAILED || launch.state() == HostController.State.CLOSED)) {
            failure = launch.error();
            launch = null;
            rebuildWidgets();
        }
        start.active = launch == null && blocker() == null;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, height / 2 - 84, 0xFFFFFFFF);
        var release = draft.release();
        Component map = draft.resume()
            ? Component.translatable("hosting.veiled.resume.pinned_map", saved.selection() == null
                ? Component.translatable("hosting.veiled.profiles.map_unavailable") : Component.literal(
                    (saved.mapName() == null ? saved.selection().mapId() : saved.mapName()) + " · " + saved.release()))
            : release == null ? Component.translatable("hosting.veiled.no_selected_map") : Component.literal(release.displayName());
        graphics.centeredText(font, map, width / 2, height / 2 - 36, 0xFFFFFFFF);
        Component status = launch != null ? Component.translatable("hosting.veiled.state." + launch.state().name().toLowerCase(Locale.ROOT))
            : failure != null ? Component.translatable(failure) : blocker();
        if (status != null) graphics.centeredText(font, font.plainSubstrByWidth(status.getString(), width - 16),
            width / 2, height / 2 + 36, 0xFFFFFFFF);
    }

    @Override public void onClose() {
        if (launch != null && launch == PrivateHosting.host() && launch.state() != HostController.State.RUNNING) launch.close();
        minecraft.gui.setScreen(parent);
    }
}
