package net.methanium.veiled.client.hosting;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

public final class HostingEntryScreen extends Screen {
    private final Screen parent;
    private final Map<UUID, String> renameDrafts = new HashMap<>();
    private UUID account;
    private SavedRoomProfilesModel model;
    private List<SavedRoomProfilesModel.Saved> profiles = List.of();
    private UUID renaming;
    private EditBox name;
    private int page;
    private long generation;
    private boolean loading;
    private String status = "hosting.veiled.profiles.loading";

    public HostingEntryScreen(Screen parent) {
        super(Component.translatable("menu.veiled.host"));
        this.parent = parent;
    }

    @Override protected void init() {
        UUID user = minecraft.getUser().getProfileId();
        if (!user.equals(account)) load(user);

        int w = Math.min(360, width - 16), x = (width - w) / 2;
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.new_room"), button ->
            minecraft.gui.setScreen(new HostLaunchReviewScreen(this, null)))
            .bounds(x, 24, w, 20).build());

        int rows = Math.max(1, (height - 130) / 24);
        page = Math.min(page, Math.max(0, (profiles.size() - 1) / rows));
        int firstRow = page * rows;
        for (int i = firstRow; i < Math.min(profiles.size(), firstRow + rows); i++) {
            var saved = profiles.get(i);
            int y = 52 + (i - firstRow) * 24;
            addRenderableWidget(Button.builder(Component.literal(saved.profile().displayName()).append(" · ").append(map(saved)), button ->
                minecraft.gui.setScreen(new HostLaunchReviewScreen(this, saved, null)))
                .bounds(x, y, w - 78, 20).build()).active = !loading;
            addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.profiles.rename"), button -> {
                renaming = saved.profile().id();
                rebuildWidgets();
                if (name != null) setFocused(name);
            }).bounds(x + w - 74, y, 74, 20).build()).active = !loading;
        }

        var selected = profiles.stream().filter(saved -> saved.profile().id().equals(renaming)).findFirst();
        name = null;
        if (selected.isPresent()) mountRename(selected.orElseThrow(), x, w);

        int footer = height - 28;
        boolean paged = profiles.size() > rows;
        if (paged) for (int direction : new int[] {-1, 1}) {
            boolean previous = direction < 0;
            var arrow = addRenderableWidget(Button.builder(Component.literal(previous ? "<" : ">"), button -> {
                page += direction;
                rebuildWidgets();
            }).bounds(previous ? x : x + w - 32, footer, 32, 20).build());
            arrow.active = previous ? page > 0 : firstRow + rows < profiles.size();
        }
        int inset = paged ? 36 : 0;
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, button -> onClose())
            .bounds(x + inset, footer, w - inset * 2, 20).build());
    }

    private void load(UUID user) {
        account = user;
        model = new SavedRoomProfilesModel(user);
        profiles = List.of();
        renameDrafts.clear();
        renaming = null;
        page = 0;
        loading = true;
        status = "hosting.veiled.profiles.loading";
        long request = ++generation;
        PrivateHosting.content().supply(model::load).whenComplete((loaded, failure) -> finishRequest(user, request, () -> {
            if (failure == null) {
                profiles = loaded.profiles();
                status = loaded.partial() ? "hosting.veiled.profiles.partial" : null;
            } else {
                status = "hosting.veiled.profiles.failed";
            }
        }));
    }

    private void mountRename(SavedRoomProfilesModel.Saved saved, int x, int width) {
        UUID id = saved.profile().id();
        int y = height - 76;
        name = new EditBox(font, x, y, width - 78, 20, Component.translatable("hosting.veiled.profiles.name"));
        name.setMaxLength(128);
        name.setValue(renameDrafts.getOrDefault(id, saved.profile().displayName()));
        name.setResponder(value -> renameDrafts.put(id, value));
        name.setEditable(!loading);
        addRenderableWidget(name);
        addRenderableWidget(Button.builder(Component.translatable("hosting.veiled.profiles.rename"),
            button -> rename(id, name.getValue())).bounds(x + width - 74, y, 74, 20).build()).active = !loading;
    }

    private void rename(UUID id, String value) {
        if (loading || value.isBlank()) return;
        UUID user = account;
        var profileModel = model;
        long request = ++generation;
        loading = true;
        rebuildWidgets();
        PrivateHosting.content().supply(() -> profileModel.rename(id, value)).whenComplete((renamed, failure) -> finishRequest(user, request, () -> {
            if (failure == null) {
                renameDrafts.remove(id);
                profiles = profiles.stream().map(saved -> saved.profile().id().equals(id)
                    ? saved.renamed(renamed) : saved).toList();
                status = null;
            } else {
                status = "hosting.veiled.profiles.rename_failed";
            }
        }));
    }

    private void finishRequest(UUID user, long request, Runnable accept) {
        minecraft.execute(() -> {
            if (request != generation || !user.equals(minecraft.getUser().getProfileId())) return;
            loading = false;
            accept.run();
            if (minecraft.gui.screen() == this) rebuildWidgets();
        });
    }

    private static Component map(SavedRoomProfilesModel.Saved saved) {
        if (saved.selection() == null) return Component.translatable("hosting.veiled.profiles.map_unavailable");
        String name = saved.mapName() == null ? saved.selection().mapId() : saved.mapName();
        return Component.literal(name + " · " + saved.release());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 8, 0xFFFFFFFF);
        if (status != null) graphics.centeredText(font, Component.translatable(status), width / 2, height - 48, 0xFFFFFFFF);
    }

    @Override public void onClose() {
        generation++;
        minecraft.gui.setScreen(parent);
    }
}
