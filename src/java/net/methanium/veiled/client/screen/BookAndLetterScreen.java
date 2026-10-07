package net.methanium.veiled.client.screen;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.ClientBookReferenceState;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.RolePublicView;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;

public final class BookAndLetterScreen extends HotbarInventoryScreen implements LiveVeiledScreen {
    private static final WidgetSprites NEXT_PAGE = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/next_page"));
    private static final WidgetSprites PREVIOUS_PAGE = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/previous_page"));
    private final Screen back;
    private final RoleBookRenderer bookRenderer = new RoleBookRenderer();
    private final RoleBookDetailRenderer detailRenderer = new RoleBookDetailRenderer();
    private final RoleBookMarkerRenderer markerRenderer = new RoleBookMarkerRenderer();
    private final LetterStack letters = new LetterStack();
    private LetterKind initialLetter;
    private RoleArchetype chapter = RoleArchetype.VILLAGER;
    private RoleBookLayout.Layout bookLayout;
    private List<List<RolePublicView>> rolePages = List.of();
    private RoleBookDetailRenderer.Pages detailPages;
    private int roleListPage;
    private int detailPage;
    private String selectedRoleId;

    public BookAndLetterScreen(Player player) {
        this(player, null, null);
    }

    public BookAndLetterScreen(Player player, Screen back) {
        this(player, back, null);
    }

    public BookAndLetterScreen(Player player, Screen back, LetterKind initialLetter) {
        super(player, Component.translatable("screen.veiled.book_and_letter"));
        this.back = back;
        this.initialLetter = initialLetter;
    }

    @Override
    protected void initVeiledWidgets() {
        bookLayout = RoleBookLayout.calculate(width, height);
        detailPages = null;
        rolePages = List.of();
        var view = ClientBookReferenceState.view();
        if (view == null) return;
        ensureSelection(view);
        rolePages = RoleBookRoleList.paginate(RoleBookRoleList.roles(view, chapter), bookLayout.leftBody(), font);
        roleListPage = Math.clamp(roleListPage, 0, rolePages.size() - 1);
        addRoleListWidgets();
        addNavigation(bookLayout.leftPage(), roleListPage, rolePages.size(), false);
        RolePublicView selected = selectedRole(view);
        if (selected != null) {
            detailPages = detailRenderer.paginate(font, selected, bookLayout.rightBody());
            detailPage = Math.clamp(detailPage, 0, detailPages.body().size() - 1);
            addNavigation(bookLayout.rightPage(), detailPage, detailPages.body().size(), true);
        }
        letters.reconcile(LetterModelFactory.build(view, ClientGameState.view()));
        if (initialLetter != null) {
            letters.bringKindToFront(initialLetter);
            initialLetter = null;
        }
        letters.layout(bookLayout.letterArea(), font);
    }

    private void ensureSelection(BookReferenceView view) {
        var selected = selectedRole(view);
        if (selected != null && selected.archetype().equals(chapter.name())) return;
        selectedRoleId = RoleBookRoleList.roles(view, chapter).stream().findFirst().map(RolePublicView::id).orElse(null);
        roleListPage = 0;
        detailPage = 0;
    }

    private RolePublicView selectedRole(BookReferenceView view) {
        return view.roles().stream()
            .filter(role -> role.id().equals(selectedRoleId)).findFirst().orElse(null);
    }

    private void selectChapter(RoleArchetype next) {
        if (chapter == next) return;
        playPageTurnSound();
        chapter = next;
        selectedRoleId = null;
        roleListPage = 0;
        detailPage = 0;
        rebuildWidgets();
    }

    private void openRole(String roleId) {
        var reference = ClientBookReferenceState.view();
        if (reference == null) return;
        var role = reference.roles().stream().filter(candidate -> candidate.id().equals(roleId)).findFirst().orElse(null);
        if (role == null) return;
        playPageTurnSound();
        chapter = RoleArchetype.valueOf(role.archetype());
        selectedRoleId = role.id();
        detailPage = 0;
        var pages = RoleBookRoleList.paginate(RoleBookRoleList.roles(reference, chapter), bookLayout.leftBody(), font);
        for (int page = 0; page < pages.size(); page++) {
            if (pages.get(page).stream().anyMatch(candidate -> candidate.id().equals(roleId))) {
                roleListPage = page;
                break;
            }
        }
        rebuildWidgets();
    }

    private void selectRole(String roleId) {
        if (roleId.equals(selectedRoleId)) return;
        selectedRoleId = roleId;
        detailPage = 0;
        rebuildWidgets();
    }

    private void playPageTurnSound() {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0F));
    }

    private void addRoleListWidgets() {
        UiRect bounds = bookLayout.leftBody();
        if (bounds.width() == 0 || bounds.height() == 0) return;
        int y = bounds.top();
        for (var role : rolePages.get(roleListPage)) {
            Component label = RoleBookRoleList.label(role, role.id().equals(selectedRoleId));
            int textHeight = font.split(label, bounds.width()).size() * font.lineHeight;
            var button = addRenderableWidget(new PlainTextButton(bounds.left(), y, bounds.width(), textHeight,
                label, ignored -> selectRole(role.id()), font) {
                @Override
                public void playDownSound(SoundManager soundManager) {
                    playPageTurnSound();
                }

                @Override
                public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                    Component text = isHoveredOrFocused()
                        ? getMessage().copy().withStyle(ChatFormatting.UNDERLINE) : getMessage();
                    RoleBookTextRenderer.drawWrapped(graphics, font, text, getX(), getY(), getWidth());
                }
            });
            button.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.role.open")));
            y += RoleBookRoleList.height(role, font, bounds.width());
        }
    }

    private void addNavigation(UiRect page, int current, int count, boolean detail) {
        if (page.width() < RoleBookLayout.PAGE_BUTTON_SIZE * 2 || page.height() < RoleBookLayout.PAGE_BUTTON_SIZE) return;
        if (current > 0) addPageButton(page, false, detail);
        if (current + 1 < count) addPageButton(page, true, detail);
    }

    private void addPageButton(UiRect page, boolean next, boolean detail) {
        UiRect bounds = bookLayout.navigation(page, next);
        Component label = Component.translatable(next ? "gui.veiled.next" : "gui.veiled.previous");
        ImageButton button = new ImageButton(bounds.left(), bounds.top(), bounds.width(), bounds.height(),
            next ? NEXT_PAGE : PREVIOUS_PAGE, ignored -> {
                int step = next ? 1 : -1;
                if (detail) detailPage += step;
                else roleListPage += step;
                rebuildWidgets();
            }, label) {
                @Override
                public void playDownSound(SoundManager soundManager) {
                    playPageTurnSound();
                }
            };
        button.setTooltip(Tooltip.create(label));
        addRenderableWidget(button);
    }

    @Override
    protected void extractVeiledBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (bookLayout == null) return;
        bookRenderer.extract(graphics, bookLayout.book());
        markerRenderer.extract(graphics, bookLayout.book(), chapter, mouseX, mouseY);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (bookLayout == null) return;
        if (detailPages != null) detailRenderer.extract(graphics, font, detailPages, detailPage, bookLayout.rightBody());
        letters.extract(graphics, font, mouseX, mouseY);
        String hoveredLetter = letters.exposedLetterAt(mouseX, mouseY);
        if (hoveredLetter != null && letters.actionAt(mouseX, mouseY) == null) {
            String hint = !letters.isFront(hoveredLetter) ? "tooltip.veiled.letter.bring_forward"
                : letters.frontScrollable() ? "tooltip.veiled.letter.scroll" : null;
            if (hint != null) graphics.setComponentTooltipForNextFrame(font,
                List.of(Component.translatable(hint)), mouseX, mouseY);
        }
        RoleArchetype hoveredChapter = markerRenderer.at(bookLayout.book(), chapter, mouseX, mouseY);
        if (hoveredLetter == null && hoveredChapter != null) graphics.setComponentTooltipForNextFrame(font,
            List.of(Component.translatable("archetype.veiled." + hoveredChapter.name().toLowerCase(java.util.Locale.ROOT))), mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (bookLayout == null || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick);
        var letterHit = letters.hitAt(event.x(), event.y());
        if (letterHit != null) {
            var action = letterHit.action();
            if (action != null) {
                switch (action) {
                    case LetterAction.OpenRole role -> openRole(role.roleId());
                    case LetterAction.OpenGrimoire grimoire -> {
                        playPageTurnSound();
                        minecraft.gui.setScreen(new GrimoireScreen(this, grimoire.entries()));
                    }
                }
            } else if (!letters.isFront(letterHit.letterId())) {
                letters.bringToFront(letterHit.letterId());
                rebuildWidgets();
            }
            return true;
        }
        if (detailPages != null) {
            var roleLink = detailRenderer.roleLinkAt(detailPages, detailPage,
                event.x(), event.y());
            if (roleLink != null) {
                openRole(roleLink.roleId());
                return true;
            }
        }
        var marker = markerRenderer.at(bookLayout.book(), chapter, event.x(), event.y());
        if (marker != null) {
            selectChapter(marker);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        return letters.scroll(mouseX, mouseY, vertical) || super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (VeiledKeyMappings.matchesBookAndLetter(event) || minecraft.options.keyInventory.matches(event)) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void refreshFromView() { rebuildWidgets(); }

    @Override
    public void onClose() { minecraft.gui.setScreen(back); }
}
