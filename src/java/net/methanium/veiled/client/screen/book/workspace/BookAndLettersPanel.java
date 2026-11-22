package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.book.LetterLinkFocus;
import net.methanium.veiled.client.screen.book.BookWorkspaceToken;
import net.methanium.veiled.client.screen.book.screen.GrimoireScreen;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.render.RoleBookRenderer;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.reference.RoleBookTextRenderer;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Button;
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

public final class BookAndLettersPanel extends ReferencePanel implements LiveVeiledScreen {
    private boolean followSelectedRole;
    public static boolean isLetterChild(Screen screen) {
        return screen instanceof LetterReaderScreen || screen instanceof ClosedLetterSelectorScreen;
    }
    private static final WidgetSprites NEXT_PAGE = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/next_page"));
    private static final WidgetSprites PREVIOUS_PAGE = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/previous_page"));
    private final Screen shell;
    private final BookNavigationController navigation = new BookNavigationController();
    public BookWorkspaceToken workspaceToken() { return navigation.workspaceToken; }
    private final net.methanium.veiled.client.screen.book.reference.BookReferenceContext referenceContext;
    private final java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm;
    private final java.util.function.Supplier<net.methanium.veiled.network.view.gameplay.PlayerGameView> gameSource;
    private final RoleBookRenderer bookRenderer = new RoleBookRenderer();
    private final RoleBookDetailRenderer detailRenderer = new RoleBookDetailRenderer();
    private final RoleBookMarkerRenderer markerRenderer = new RoleBookMarkerRenderer();
    private final net.methanium.veiled.network.view.reference.PublicReferenceDocument preview;
    private final ClientLetterPresentationStore presentation;
    private final LettersWorkspaceController workspace;
    private LetterKind initialLetter;
    public void showLetter(LetterKind kind) { initialLetter = kind; if (width > 0) rebuildWidgets(); }
    private RoleBookLayout.Layout bookLayout;
    private List<List<RoleBookSection.Entry>> rolePages = List.of();
    private RoleBookDetailRenderer.Pages detailPages;
    private Button compactAccess;
    private Button lobbyStatus;
    private boolean embedded;

    public void initInBody(int width, int bodyHeight) {
        embedded = true;
        init(width, bodyHeight);
    }

    public BookAndLettersPanel(Screen shell, java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm,
            java.util.function.Supplier<net.methanium.veiled.network.view.gameplay.PlayerGameView> gameSource, LetterKind initialLetter) {
        this(shell, dominantArm, gameSource, initialLetter, null);
    }

    public BookAndLettersPanel(Screen shell, java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm,
            java.util.function.Supplier<net.methanium.veiled.network.view.gameplay.PlayerGameView> gameSource, LetterKind initialLetter,
            net.methanium.veiled.network.view.reference.PublicReferenceDocument preview) {
        this(shell, dominantArm, gameSource, initialLetter, preview,
            new net.methanium.veiled.client.screen.book.reference.BookReferenceContext(() -> {
                var game = gameSource.get();
                return game == null ? null : game.matchId();
            }, false));
    }

    public BookAndLettersPanel(Screen shell,
            java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm,
            java.util.function.Supplier<net.methanium.veiled.network.view.gameplay.PlayerGameView> gameSource,
            net.methanium.veiled.client.screen.book.reference.BookReferenceContext referenceContext) {
        this(shell, dominantArm, gameSource, null, null, referenceContext);
    }

    private BookAndLettersPanel(Screen shell,
            java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm,
            java.util.function.Supplier<net.methanium.veiled.network.view.gameplay.PlayerGameView> gameSource, LetterKind initialLetter,
            net.methanium.veiled.network.view.reference.PublicReferenceDocument preview,
            net.methanium.veiled.client.screen.book.reference.BookReferenceContext referenceContext) {
        super(Component.translatable("screen.veiled.book_and_letter"));
        this.referenceContext = java.util.Objects.requireNonNull(referenceContext);
        this.preview = preview;
        presentation = preview == null && !referenceContext.referenceOnly()
            ? ClientLetterPresentationStore.get() : new ClientLetterPresentationStore();
        workspace = new LettersWorkspaceController(presentation);
        this.shell = shell;
        this.dominantArm = dominantArm;
        this.gameSource = gameSource;
        this.initialLetter = initialLetter;
        navigation.restore(presentation.bookPosition);
    }

    private net.methanium.veiled.network.view.reference.BookReferenceView reference() {
        if (preview != null) return preview.content().book();
        return ClientBookReferenceState.viewForMatch(referenceContext.matchId().get());
    }
    private net.methanium.veiled.network.view.reference.PublicReferenceDocument document() {
        return preview != null ? preview : ClientBookReferenceState.documentForMatch(referenceContext.matchId().get());
    }

    @Override
    protected void init() {
        lobbyStatus = null;
        roleLink.clear();
        roleLink.install(this::addWidget);
        bookLayout = embedded ? RoleBookLayout.calculateInBody(width, height) : RoleBookLayout.calculate(width, height);
        detailPages = null;
        rolePages = List.of();
        var view = reference();
        if (view == null) {
            workspace.models = List.of();
            if (referenceContext.referenceOnly()) {
                presentation.setMatch(referenceContext.matchId().get());
                return;
            }
            workspace.empty(preview == null);
            addCompactAccess();
            refreshLetterLayout(null);
            return;
        }
        navigation.ensureSelection(view);
        var currentDocument = document();
        rolePages = currentDocument == null ? RoleBookRoleList.paginate(view, navigation.chapter.entries(view), bookLayout.leftBody(), font)
            : presentation.layouts.roles(currentDocument, navigation.chapter, bookLayout.leftBody(), font);
        if (followSelectedRole) {
            navigation.followSelection(rolePages);
            followSelectedRole = false;
        }
        navigation.clampPage(false, rolePages.size());
        addRoleListWidgets();
        addNavigation(bookLayout.leftPage(), navigation.roleListPage, rolePages.size(), false);
        var selected = navigation.selectedRole(view);
        if (selected != null) {
            detailPages = currentDocument == null ? detailRenderer.paginate(font, selected, bookLayout.rightBody())
                : presentation.layouts.details(currentDocument, selected, bookLayout.rightBody(), font);
            navigation.clampPage(true, detailPages.body().size());
            addNavigation(bookLayout.rightPage(), navigation.detailPage, detailPages.body().size(), true);
        }
        if (referenceContext.referenceOnly()) {
            presentation.setMatch(referenceContext.matchId().get());
            workspace.empty(false);
            return;
        }
        var game = gameSource.get();
        workspace.reconcile(view, game, document(), preview != null);
        String requestedId = null;
        if (initialLetter != null) {
            var requested = workspace.models.stream().filter(model -> model.kind() == initialLetter && model.kind() != LetterKind.LAST_MATCH).findFirst();
            if (requested.isPresent()) {
                requestedId = requested.get().id();
                if (workspace.capacity(bookLayout.letterArea(), font) > 0) presentation.state(requestedId).open();
            }
            initialLetter = null;
        }
        addCompactAccess();
        refreshLetterLayout(requestedId);
        if (requestedId != null) {
            if (workspace.capacity(bookLayout.letterArea(), font) > 0) {
                workspace.letters.bringToFront(requestedId);
                workspace.letters.layout(bookLayout.letterArea(), font);
            } else openEnvelope(requestedId);
        }
    }

    private void addCompactAccess() {
        compactAccess = addRenderableWidget(Button.builder(Component.translatable("ui.veiled.letters"), ignored ->
            minecraft.gui.setScreen(new ClosedLetterSelectorScreen(shell, this, closedModels(), this::openEnvelope)))
            .bounds(embedded ? Math.max(0, width - 80) : 0, 0, Math.min(width, 80), Math.min(height, 20)).build());
        if (preview == null && !referenceContext.referenceOnly()) {
            int buttonWidth = Math.min(104, width / 2);
            lobbyStatus = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.lobby.status"), ignored ->
                minecraft.gui.setScreen(net.methanium.veiled.client.screen.RoomScreenAccess.lobbyStatus(shell, this::focusLobbyStatus)))
                .bounds(embedded ? 0 : width - buttonWidth, 0, buttonWidth, Math.min(height, 20)).build());
            refreshLobbyStatus();
        }
    }

    private void focusLobbyStatus() {
        if (minecraft.gui.screen() == shell && lobbyStatus != null && lobbyStatus.visible) {
            shell.setFocused(this);
            setFocused(lobbyStatus);
        }
    }

    private void refreshLobbyStatus() {
        if (lobbyStatus == null) return;
        var room = net.methanium.veiled.client.setup.ClientRoomState.view();
        var player = minecraft.player == null ? null : minecraft.player.getUUID();
        lobbyStatus.visible = net.methanium.veiled.client.screen.setup.room.LobbyStatusPresenter.available(room, player);
        lobbyStatus.active = lobbyStatus.visible;
        if (!lobbyStatus.visible && getFocused() == lobbyStatus) setFocused(null);
    }
    public boolean lettersVisible() { return !workspace.openModels().isEmpty(); }

    List<LetterModel> closedModels() {
        return workspace.closedModels();
    }

    private void refreshLetterLayout(String preferredId) {
        invalidateLetterLinks();
        workspace.layout(bookLayout.letterArea(), font, width, height, dominantArm.get(), preferredId);
        net.methanium.veiled.client.diagnostics.RoomDiagnosticScene.contentChanged(lettersVisible()
            ? net.methanium.veiled.debug.client.DiagnosticWorkload.LETTERS : net.methanium.veiled.debug.client.DiagnosticWorkload.ROLE_BOOK);
        if (compactAccess != null) compactAccess.visible = workspace.envelopes.needsCompactAccess();
    }

    private void invalidateLetterLinks() {
        roleLink.layoutChanged();
        net.methanium.veiled.client.onboarding.ClientOnboarding.roleLinkLayoutChanged(shell);
    }

    private void openEnvelope(String id) {
        var selected = workspace.models.stream().filter(letter -> letter.id().equals(id)).findFirst().orElseThrow();
        if (selected.recapKey() != null) {
            net.methanium.veiled.client.recap.ClientMatchRecapStore.open(selected.recapKey());
            return;
        }
        if (workspace.capacity(bookLayout.letterArea(), font) == 0) {
            var model = workspace.models.stream().filter(letter -> letter.id().equals(id)).findFirst().orElseThrow();
            minecraft.gui.setScreen(new LetterReaderScreen(shell, this, model, presentation));
            return;
        }
        presentation.state(id).open();
        refreshLetterLayout(id);
        workspace.letters.bringToFront(id);
        workspace.letters.layout(bookLayout.letterArea(), font);
        playPageTurnSound();
    }

    private void closeLetter(String id) {
        presentation.state(id).close();
        refreshLetterLayout(null);
        playPageTurnSound();
    }

    @Override
    public void tick() {
        workspace.envelopes.updateMainArm(dominantArm.get());
        if (compactAccess != null) compactAccess.visible = workspace.envelopes.needsCompactAccess();
    }

    private void selectChapter(RoleBookSection next) {
        if (!navigation.selectChapter(next)) return;
        playPageTurnSound();
        navigationChanged();
    }

    private final LetterLinkFocus roleLink = new LetterLinkFocus(this::openLetterLink);

    private void openLetterLink(LetterAction action) {
        switch (action) {
            case LetterAction.OpenRole role -> {
                net.methanium.veiled.client.onboarding.OnboardingExposure.referenceLinkOpened(navigation.workspaceToken);
                openRole(role.roleId());
            }
            case LetterAction.OpenTerm term -> {
                net.methanium.veiled.client.onboarding.OnboardingExposure.referenceLinkOpened(navigation.workspaceToken);
                openTerm(term.termId());
            }
            case LetterAction.OpenGrimoire grimoire -> {
                playPageTurnSound();
                minecraft.gui.setScreen(new GrimoireScreen(shell, grimoire.entries()));
            }
        }
    }

    private void openRole(String roleId) {
        var reference = reference();
        if (reference == null || !navigation.openRole(reference, roleId)) return;
        net.methanium.veiled.client.onboarding.ClientOnboarding.roleLinkSelected(roleId);
        playPageTurnSound();
        var pages = RoleBookRoleList.paginate(reference, navigation.chapter.entries(reference), bookLayout.leftBody(), font);
        navigation.followSelection(pages);
        navigationChanged();
    }

    public void openTerm(String termId) {
        openRole("term:" + termId);
    }

    private void selectRole(String roleId) {
        if (!navigation.selectRole(roleId)) return;
        navigationChanged();
    }

    private void playPageTurnSound() {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BOOK_PAGE_TURN, 1.0F));
    }

    private void addRoleListWidgets() {
        UiRect bounds = bookLayout.leftBody();
        if (bounds.width() == 0 || bounds.height() == 0) return;
        int y = bounds.top();
        for (var role : rolePages.get(navigation.roleListPage)) {
            Component label = RoleBookRoleList.label(reference(), role, role.id().equals(navigation.selectedRoleId), font, bounds);
            int inset = role.sectionHeader() ? Math.min(4, bounds.width() - 1) : 0;
            int textHeight = font.split(label, Math.max(1, bounds.width() - inset)).size() * font.lineHeight;
            var button = addRenderableWidget(new PlainTextButton(bounds.left() + inset, y, bounds.width() - inset, textHeight,
                label, ignored -> selectRole(role.id()), font) {
                @Override
                public void playDownSound(SoundManager soundManager) {
                    playPageTurnSound();
                }

                @Override
                public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                    Component text = !role.sectionHeader() && isHoveredOrFocused()
                        ? getMessage().copy().withStyle(ChatFormatting.UNDERLINE) : getMessage();
                    RoleBookTextRenderer.drawWrapped(graphics, font, text, getX(), getY(), getWidth());
                }
            });
            if (role.sectionHeader()) button.active = false;
            if (role.role() != null) {
                var eligibility = RoleBookEligibility.of(reference(), role.id());
                button.setTooltip(Tooltip.create(role.title().copy()
                    .append(eligibility.suffix(false)).append("\n").append(eligibility.tooltip())
                    .append("\n").append(Component.translatable("tooltip.veiled.role.open"))));
            }
            y += RoleBookRoleList.height(reference(), role, font, bounds);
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
                navigation.turnPage(detail, next);
                navigationChanged();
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
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (reference() == null) {
            Component loading = Component.translatable("screen.veiled.book.loading");
            graphics.text(font, loading, width / 2 - font.width(loading) / 2, height / 2,
                0xFFFFFFFF, true);
            return;
        }
        if (bookLayout == null) return;
        bookRenderer.extract(graphics, bookLayout.book());
        net.methanium.veiled.client.diagnostics.ClientUiOpening.background(shell, "paper");
        markerRenderer.extract(graphics, bookLayout.book(), navigation.chapter, mouseX, mouseY);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (bookLayout == null) return;
        if (preview == null && !referenceContext.referenceOnly() && reference() != null)
            net.methanium.veiled.client.onboarding.OnboardingExposure.bookWorkspaceVisible(navigation.workspaceToken);
        if (preview == null && !referenceContext.referenceOnly() && !lettersVisible()
                && navigation.roleListPage >= 0 && navigation.roleListPage < rolePages.size()
                && rolePages.get(navigation.roleListPage).stream().anyMatch(entry -> entry.role() != null))
            net.methanium.veiled.client.onboarding.OnboardingExposure.rosterVisible();
        if (detailPages != null) {
            detailRenderer.extract(graphics, font, detailPages, navigation.detailPage, bookLayout.rightBody());
            if (preview == null && !referenceContext.referenceOnly() && !lettersVisible())
                net.methanium.veiled.client.onboarding.ClientOnboarding.roleDetailVisible(navigation.selectedRoleId);
            if (preview == null && !referenceContext.referenceOnly() && !lettersVisible())
                net.methanium.veiled.client.onboarding.OnboardingExposure.referenceDetailVisible(navigation.workspaceToken);
        }
        workspace.envelopes.updateMainArm(dominantArm.get());
        workspace.envelopes.updateHover(mouseX, mouseY);
        String envelopeId = workspace.envelopes.clickableAt(mouseX, mouseY);
        boolean overEnvelope = envelopeId != null;
        workspace.letters.extract(graphics, font, overEnvelope ? Integer.MIN_VALUE : mouseX, overEnvelope ? Integer.MIN_VALUE : mouseY);
        workspace.envelopes.extract(graphics);
        var links = new java.util.LinkedHashMap<LetterAction, List<UiRect>>();
        workspace.letters.visibleLinks().forEach((action, geometry) -> {
            var visible = geometry.stream().filter(link -> workspace.envelopes.clickableAt(
                (link.left() + link.right()) / 2.0, (link.top() + link.bottom()) / 2.0) == null).toList();
            if (!visible.isEmpty()) links.put(action, visible);
        });
        roleLink.extract(graphics, links);
        var ownRole = ClientGameState.view() == null ? null : ClientGameState.view().ownRole();
        if (preview == null && !referenceContext.referenceOnly() && ownRole != null) {
            var action = new LetterAction.OpenRole(ownRole.id());
            var bounds = links.getOrDefault(action, List.of());
            net.methanium.veiled.client.onboarding.ClientOnboarding.roleLinkAnchor(shell, bounds, roleLink.widget(action),
                (x, y) -> workspace.envelopes.clickableAt(x, y) == null && action.equals(workspace.letters.actionAt(x, y)));
        }
        if (reference() != null) net.methanium.veiled.client.diagnostics.ClientUiOpening.content(shell);
        String hoveredLetter = overEnvelope ? null : workspace.letters.exposedLetterAt(mouseX, mouseY);
        if (hoveredLetter != null && workspace.letters.actionAt(mouseX, mouseY) == null) {
            String hint = workspace.letters.closeAt(mouseX, mouseY) != null ? "tooltip.veiled.letter.close"
                : !workspace.letters.isFront(hoveredLetter) ? "tooltip.veiled.letter.bring_forward"
                : workspace.letters.frontScrollable() ? "tooltip.veiled.letter.scroll" : null;
            if (hint != null) graphics.setComponentTooltipForNextFrame(font,
                List.of(Component.translatable(hint)), mouseX, mouseY);
        }
        RoleBookSection hoveredChapter = markerRenderer.at(bookLayout.book(), navigation.chapter, mouseX, mouseY);
        if (!overEnvelope && hoveredLetter == null && hoveredChapter != null) graphics.setComponentTooltipForNextFrame(font,
            List.of(hoveredChapter.title()), mouseX, mouseY);
        if (overEnvelope) {
            var model = workspace.models.stream().filter(candidate -> candidate.id().equals(envelopeId)).findFirst().orElseThrow();
            var tooltip = new java.util.ArrayList<Component>();
            tooltip.add(model.title());
            tooltip.add(Component.translatable("tooltip.veiled.envelope.open"));
            tooltip.add(Component.translatable(presentation.state(envelopeId).pinned
                ? "tooltip.veiled.envelope.unpin" : "tooltip.veiled.envelope.pin"));
            if (workspace.envelopes.overflowing()) tooltip.add(Component.translatable(workspace.envelopes.scrollBlocked()
                ? "tooltip.veiled.envelope.scroll_blocked" : "tooltip.veiled.envelope.more"));
            graphics.setComponentTooltipForNextFrame(font, tooltip, mouseX, mouseY);
        } else if (workspace.envelopes.overflowing() && workspace.envelopes.insideDock(mouseX, mouseY)) {
            graphics.setComponentTooltipForNextFrame(font, List.of(Component.translatable(workspace.envelopes.scrollBlocked()
                ? "tooltip.veiled.envelope.scroll_blocked" : "tooltip.veiled.envelope.more")), mouseX, mouseY);
        }
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        return !event.isCycleFocus() && super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (bookLayout == null) return super.mouseClicked(event, doubleClick);
        if (embedded && compactAccess != null && compactAccess.visible && compactAccess.isMouseOver(event.x(), event.y()))
            return super.mouseClicked(event, doubleClick);
        workspace.envelopes.updateMainArm(dominantArm.get());
        workspace.envelopes.updateHover(event.x(), event.y());
        String envelopeId = workspace.envelopes.clickableAt(event.x(), event.y());
        if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE && envelopeId != null) {
            workspace.envelopes.togglePin(envelopeId);
            invalidateLetterLinks();
            return true;
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick);
        if (envelopeId != null) {
            openEnvelope(envelopeId);
            return true;
        }
        String closeId = workspace.letters.closeAt(event.x(), event.y());
        if (closeId != null) {
            closeLetter(closeId);
            return true;
        }
        var letterHit = workspace.letters.hitAt(event.x(), event.y());
        if (letterHit != null) {
            var action = letterHit.action();
            if (action != null) {
                openLetterLink(action);
            } else if (!workspace.letters.isFront(letterHit.letterId())) {
                workspace.letters.bringToFront(letterHit.letterId());
                refreshLetterLayout(null);
            }
            return true;
        }
        if (detailPages != null) {
            var roleLink = detailRenderer.roleLinkAt(detailPages, navigation.detailPage,
                event.x(), event.y());
            if (roleLink != null) {
                openRole(roleLink.roleId());
                return true;
            }
        }
        var marker = markerRenderer.at(bookLayout.book(), navigation.chapter, event.x(), event.y());
        if (marker != null) {
            selectChapter(marker);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (workspace.envelopes.scroll(mouseX, mouseY, vertical)) {
            invalidateLetterLinks();
            return true;
        }
        if (workspace.envelopes.clickableAt(mouseX, mouseY) != null) return true;
        if (workspace.letters.scroll(mouseX, mouseY, vertical)) {
            invalidateLetterLinks();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void refreshFromView() { rebuildWidgets(); }

    @Override public void refreshFromView(java.util.Set<net.methanium.veiled.client.session.UiDomain> changes) {
        if (changes.contains(net.methanium.veiled.client.session.UiDomain.LOBBY_STATUS)) refreshLobbyStatus();
        if (changes.contains(net.methanium.veiled.client.session.UiDomain.CONTEXT) || changes.contains(net.methanium.veiled.client.session.UiDomain.REFERENCE)) {
            rebuildWidgets();
        } else if (changes.contains(net.methanium.veiled.client.session.UiDomain.LETTERS) && preview == null && gameSource.get() != null) {
            workspace.reconcileLetters();
            if (bookLayout != null) refreshLetterLayout(null);
        }
    }

    public LetterModel letter(String id) {
        return workspace.models.stream().filter(model -> model.id().equals(id)).findFirst().orElse(null);
    }

    @Override
    public void onClose() { shell.onClose(); }

    @Override
    public void removed() {
        roleLink.clear();
        saveBookPosition();
        super.removed();
    }

    private void saveBookPosition() {
        presentation.bookPosition = navigation.snapshot();
    }

    private void navigationChanged() {
        saveBookPosition();
        rebuildWidgets();
    }
}
