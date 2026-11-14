package net.methanium.veiled.client.screen;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;
import net.methanium.veiled.client.ClientBookReferenceState;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.VeiledKeyMappings;
import net.methanium.veiled.network.view.BookReferenceView;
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
    private static final WidgetSprites NEXT_PAGE = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/next_page"));
    private static final WidgetSprites PREVIOUS_PAGE = new WidgetSprites(Identifier.fromNamespaceAndPath("veiled", "ui/previous_page"));
    private final Screen shell;
    private final java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm;
    private final java.util.function.Supplier<net.methanium.veiled.network.view.PlayerGameView> gameSource;
    private final RoleBookRenderer bookRenderer = new RoleBookRenderer();
    private final RoleBookDetailRenderer detailRenderer = new RoleBookDetailRenderer();
    private final RoleBookMarkerRenderer markerRenderer = new RoleBookMarkerRenderer();
    private final net.methanium.veiled.network.view.PublicReferenceDocument preview;
    private final ClientLetterPresentationStore presentation;
    private final LetterStack letters;
    private final EnvelopeDock envelopes;
    private List<LetterModel> letterModels = List.of();
    private LetterKind initialLetter;
    public void showLetter(LetterKind kind) { initialLetter = kind; if (width > 0) rebuildWidgets(); }
    private RoleBookSection chapter = RoleBookSection.TERMINOLOGY;
    private RoleBookLayout.Layout bookLayout;
    private List<List<RoleBookSection.Entry>> rolePages = List.of();
    private RoleBookDetailRenderer.Pages detailPages;
    private int roleListPage;
    private int detailPage;
    private String selectedRoleId;
    private Button compactAccess;
    private boolean embedded;

    public void initInBody(int width, int bodyHeight) {
        embedded = true;
        init(width, bodyHeight);
    }

    public BookAndLettersPanel(Screen shell, java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm,
            java.util.function.Supplier<net.methanium.veiled.network.view.PlayerGameView> gameSource, LetterKind initialLetter) {
        this(shell, dominantArm, gameSource, initialLetter, null);
    }

    BookAndLettersPanel(Screen shell, java.util.function.Supplier<net.minecraft.world.entity.HumanoidArm> dominantArm,
            java.util.function.Supplier<net.methanium.veiled.network.view.PlayerGameView> gameSource, LetterKind initialLetter,
            net.methanium.veiled.network.view.PublicReferenceDocument preview) {
        super(Component.translatable("screen.veiled.book_and_letter"));
        this.preview = preview;
        presentation = preview == null ? ClientLetterPresentationStore.get() : new ClientLetterPresentationStore();
        letters = new LetterStack(presentation);
        envelopes = new EnvelopeDock(presentation);
        this.shell = shell;
        this.dominantArm = dominantArm;
        this.gameSource = gameSource;
        this.initialLetter = initialLetter;
        var position = presentation.bookPosition;
        if (position != null) {
            chapter = position.chapter();
            selectedRoleId = position.roleId();
            roleListPage = position.roleListPage();
            detailPage = position.detailPage();
        }
    }

    private net.methanium.veiled.network.view.BookReferenceView reference() {
        if (preview != null) return preview.content().book();
        var game = gameSource.get();
        return ClientBookReferenceState.viewForMatch(game == null ? null : game.matchId());
    }
    private net.methanium.veiled.network.view.PublicReferenceDocument document() {
        var game = gameSource.get();
        return preview != null ? preview : ClientBookReferenceState.documentForMatch(game == null ? null : game.matchId());
    }

    @Override
    protected void init() {
        bookLayout = embedded ? RoleBookLayout.calculateInBody(width, height) : RoleBookLayout.calculate(width, height);
        detailPages = null;
        rolePages = List.of();
        var view = reference();
        if (view == null) {
            letterModels = List.of();
            addLastMatch();
            presentation.reconcile(letterModels);
            compactAccess = addRenderableWidget(Button.builder(Component.translatable("ui.veiled.letters"), ignored ->
                minecraft.gui.setScreen(new ClosedLetterSelectorScreen(shell, this, closedModels(), this::openEnvelope)))
                .bounds(embedded ? Math.max(0, width - 80) : 0, 0, Math.min(width, 80), Math.min(height, 20)).build());
            refreshLetterLayout(null);
            return;
        }
        ensureSelection(view);
        var currentDocument = document();
        rolePages = currentDocument == null ? RoleBookRoleList.paginate(view, chapter.entries(view), bookLayout.leftBody(), font)
            : presentation.layouts.roles(currentDocument, chapter, bookLayout.leftBody(), font);
        if (followSelectedRole) {
            for (int page = 0; page < rolePages.size(); page++) {
                if (rolePages.get(page).stream().anyMatch(role -> role.id().equals(selectedRoleId))) { roleListPage = page; break; }
            }
            followSelectedRole = false;
        }
        roleListPage = Math.clamp(roleListPage, 0, rolePages.size() - 1);
        addRoleListWidgets();
        addNavigation(bookLayout.leftPage(), roleListPage, rolePages.size(), false);
        var selected = selectedRole(view);
        if (selected != null) {
            detailPages = currentDocument == null ? detailRenderer.paginate(font, selected, bookLayout.rightBody())
                : presentation.layouts.details(currentDocument, selected, bookLayout.rightBody(), font);
            detailPage = Math.clamp(detailPage, 0, detailPages.body().size() - 1);
            addNavigation(bookLayout.rightPage(), detailPage, detailPages.body().size(), true);
        }
        var game = gameSource.get();
        var result = preview != null ? null : game != null ? game.result() : ClientGameState.lastResult();
        if (game != null) presentation.setMatch(game.matchId());
        else if (result == null) presentation.setMatch(null);
        var resultReference = game != null ? view : ClientBookReferenceState.viewForMatch(ClientGameState.lastResultMatchId());
        var document = preview != null ? preview : ClientBookReferenceState.documentForMatch(game == null ? null : game.matchId());
        letterModels = preview == null && game != null && game == ClientGameState.view() ? ClientLetterInbox.snapshot() : LetterModelFactory.build(view, game, result, resultReference,
            document == null ? null : document.content().settings(),
            document == null ? null : document.key(), game == null
                ? ClientBookReferenceState.documentForMatch(ClientGameState.lastResultMatchId()) : document);
        addLastMatch();
        presentation.reconcile(letterModels);
        String requestedId = null;
        if (initialLetter != null) {
            var requested = letterModels.stream().filter(model -> model.kind() == initialLetter && model.kind() != LetterKind.LAST_MATCH).findFirst();
            if (requested.isPresent()) {
                requestedId = requested.get().id();
                if (maximumOpenLetters() > 0) presentation.state(requestedId).open();
            }
            initialLetter = null;
        }
        compactAccess = addRenderableWidget(Button.builder(Component.translatable("ui.veiled.letters"), ignored ->
                minecraft.gui.setScreen(new ClosedLetterSelectorScreen(shell, this, closedModels(), this::openEnvelope)))
                .bounds(embedded ? Math.max(0, width - 80) : 0, 0, Math.min(width, 80), Math.min(height, 20)).build());
        refreshLetterLayout(requestedId);
        if (requestedId != null) {
            if (maximumOpenLetters() > 0) {
                letters.bringToFront(requestedId);
                letters.layout(bookLayout.letterArea(), font);
            } else openEnvelope(requestedId);
        }
    }

    private List<LetterModel> openModels() {
        return letterModels.stream().filter(model -> model.kind() != LetterKind.LAST_MATCH && !presentation.state(model.id()).closed).toList();
    }
    public boolean lettersVisible() { return !openModels().isEmpty(); }

    List<LetterModel> closedModels() {
        return letterModels.stream().filter(model -> model.kind() == LetterKind.LAST_MATCH || presentation.state(model.id()).closed).toList();
    }

    private int maximumOpenLetters() {
        var area = bookLayout.letterArea();
        int inset = LetterStackLayout.TEXT_INSET;
        int minimumHeight = inset * 2 + font.lineHeight;
        return area.height() < minimumHeight || area.width() <= inset * 2 ? 0 : Math.max(0, Math.min(
            1 + area.height() - minimumHeight,
            1 + (area.width() - inset * 2 - 1) / (RoleBookLayout.SCREEN_MARGIN / 2)));
    }

    private void enforceOpenLetterCapacity(String preferredId) {
        var openIds = openModels().stream().map(LetterModel::id).toList();
        presentation.reconcileOpenOrder(openIds);
        int allowed = maximumOpenLetters();
        while (openIds.size() > allowed) {
            String evict = presentation.openOrder().stream().filter(id -> !id.equals(preferredId))
                .findFirst().orElse(openIds.getFirst());
            presentation.state(evict).close();
            openIds = openModels().stream().map(LetterModel::id).toList();
            presentation.reconcileOpenOrder(openIds);
        }
    }

    private void refreshLetterLayout(String preferredId) {
        enforceOpenLetterCapacity(preferredId);
        letters.reconcile(openModels());
        letters.layout(bookLayout.letterArea(), font);
        envelopes.reconcile(closedModels(), width, height, dominantArm.get());
        net.methanium.veiled.client.diagnostics.RoomDiagnosticScene.contentChanged(lettersVisible()
            ? net.methanium.veiled.debug.client.DiagnosticWorkload.LETTERS : net.methanium.veiled.debug.client.DiagnosticWorkload.ROLE_BOOK);
        if (compactAccess != null) compactAccess.visible = envelopes.needsCompactAccess();
    }

    private void openEnvelope(String id) {
        var selected = letterModels.stream().filter(letter -> letter.id().equals(id)).findFirst().orElseThrow();
        if (selected.recapKey() != null) {
            net.methanium.veiled.client.recap.ClientMatchRecapStore.open(selected.recapKey());
            return;
        }
        if (maximumOpenLetters() == 0) {
            var model = letterModels.stream().filter(letter -> letter.id().equals(id)).findFirst().orElseThrow();
            minecraft.gui.setScreen(new LetterReaderScreen(shell, this, model, presentation));
            return;
        }
        presentation.state(id).open();
        refreshLetterLayout(id);
        letters.bringToFront(id);
        letters.layout(bookLayout.letterArea(), font);
        playPageTurnSound();
    }

    private void addLastMatch() {
        if (preview != null) return;
        var entry = net.methanium.veiled.client.recap.ClientMatchRecapStore.latest();
        if (entry == null) return;
        var models = new java.util.ArrayList<>(letterModels);
        models.add(new LetterModel("last_match:" + entry.header.key().matchId() + ":" + entry.header.revision(), LetterKind.LAST_MATCH,
            List.of(), LetterKind.LAST_MATCH.seal().texture(), Component.translatable("letter.veiled.envelope.last_match"), entry.header.key()));
        letterModels = List.copyOf(models);
    }

    private void closeLetter(String id) {
        presentation.state(id).close();
        refreshLetterLayout(null);
        playPageTurnSound();
    }

    @Override
    public void tick() {
        envelopes.updateMainArm(dominantArm.get());
        if (compactAccess != null) compactAccess.visible = envelopes.needsCompactAccess();
    }

    private void ensureSelection(BookReferenceView view) {
        var selected = selectedRole(view);
        if (selected != null) return;
        selectedRoleId = chapter.entries(view).getFirst().id();
        roleListPage = 0;
        detailPage = 0;
    }

    private RoleBookSection.Entry selectedRole(BookReferenceView view) {
        return chapter.entries(view).stream()
            .filter(role -> role.id().equals(selectedRoleId)).findFirst().orElse(null);
    }

    private void selectChapter(RoleBookSection next) {
        if (chapter == next) return;
        playPageTurnSound();
        chapter = next;
        selectedRoleId = null;
        roleListPage = 0;
        detailPage = 0;
        rebuildWidgets();
    }

    private void openRole(String roleId) {
        var reference = reference();
        if (reference == null) return;
        var role = reference.roles().stream().filter(candidate -> candidate.id().equals(roleId)).findFirst().orElse(null);
        if (role == null && !roleId.startsWith("term:")) return;
        playPageTurnSound();
        chapter = role == null ? RoleBookSection.TERMINOLOGY : RoleBookSection.valueOf(net.methanium.veiled.client.VeiledRoleText.displayArchetype(role));
        selectedRoleId = roleId;
        detailPage = 0;
        var pages = RoleBookRoleList.paginate(reference, chapter.entries(reference), bookLayout.leftBody(), font);
        for (int page = 0; page < pages.size(); page++) {
            if (pages.get(page).stream().anyMatch(candidate -> candidate.id().equals(roleId))) {
                roleListPage = page;
                break;
            }
        }
        rebuildWidgets();
    }

    void openTerm(String termId) {
        openRole("term:" + termId);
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
            Component label = RoleBookRoleList.label(reference(), role, role.id().equals(selectedRoleId), font, bounds);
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
        markerRenderer.extract(graphics, bookLayout.book(), chapter, mouseX, mouseY);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (bookLayout == null) return;
        if (detailPages != null) detailRenderer.extract(graphics, font, detailPages, detailPage, bookLayout.rightBody());
        envelopes.updateMainArm(dominantArm.get());
        envelopes.updateHover(mouseX, mouseY);
        String envelopeId = envelopes.clickableAt(mouseX, mouseY);
        boolean overEnvelope = envelopeId != null;
        letters.extract(graphics, font, overEnvelope ? Integer.MIN_VALUE : mouseX, overEnvelope ? Integer.MIN_VALUE : mouseY);
        envelopes.extract(graphics);
        if (reference() != null) net.methanium.veiled.client.diagnostics.ClientUiOpening.content(shell);
        String hoveredLetter = overEnvelope ? null : letters.exposedLetterAt(mouseX, mouseY);
        if (hoveredLetter != null && letters.actionAt(mouseX, mouseY) == null) {
            String hint = letters.closeAt(mouseX, mouseY) != null ? "tooltip.veiled.letter.close"
                : !letters.isFront(hoveredLetter) ? "tooltip.veiled.letter.bring_forward"
                : letters.frontScrollable() ? "tooltip.veiled.letter.scroll" : null;
            if (hint != null) graphics.setComponentTooltipForNextFrame(font,
                List.of(Component.translatable(hint)), mouseX, mouseY);
        }
        RoleBookSection hoveredChapter = markerRenderer.at(bookLayout.book(), chapter, mouseX, mouseY);
        if (!overEnvelope && hoveredLetter == null && hoveredChapter != null) graphics.setComponentTooltipForNextFrame(font,
            List.of(hoveredChapter.title()), mouseX, mouseY);
        if (overEnvelope) {
            var model = letterModels.stream().filter(candidate -> candidate.id().equals(envelopeId)).findFirst().orElseThrow();
            var tooltip = new java.util.ArrayList<Component>();
            tooltip.add(model.title());
            tooltip.add(Component.translatable("tooltip.veiled.envelope.open"));
            tooltip.add(Component.translatable(presentation.state(envelopeId).pinned
                ? "tooltip.veiled.envelope.unpin" : "tooltip.veiled.envelope.pin"));
            if (envelopes.overflowing()) tooltip.add(Component.translatable(envelopes.scrollBlocked()
                ? "tooltip.veiled.envelope.scroll_blocked" : "tooltip.veiled.envelope.more"));
            graphics.setComponentTooltipForNextFrame(font, tooltip, mouseX, mouseY);
        } else if (envelopes.overflowing() && envelopes.insideDock(mouseX, mouseY)) {
            graphics.setComponentTooltipForNextFrame(font, List.of(Component.translatable(envelopes.scrollBlocked()
                ? "tooltip.veiled.envelope.scroll_blocked" : "tooltip.veiled.envelope.more")), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (bookLayout == null) return super.mouseClicked(event, doubleClick);
        if (embedded && compactAccess != null && compactAccess.visible && compactAccess.isMouseOver(event.x(), event.y()))
            return super.mouseClicked(event, doubleClick);
        envelopes.updateMainArm(dominantArm.get());
        envelopes.updateHover(event.x(), event.y());
        String envelopeId = envelopes.clickableAt(event.x(), event.y());
        if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE && envelopeId != null) {
            envelopes.togglePin(envelopeId);
            return true;
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick);
        if (envelopeId != null) {
            openEnvelope(envelopeId);
            return true;
        }
        String closeId = letters.closeAt(event.x(), event.y());
        if (closeId != null) {
            closeLetter(closeId);
            return true;
        }
        var letterHit = letters.hitAt(event.x(), event.y());
        if (letterHit != null) {
            var action = letterHit.action();
            if (action != null) {
                switch (action) {
                    case LetterAction.OpenRole role -> openRole(role.roleId());
                    case LetterAction.OpenTerm term -> openTerm(term.termId());
                    case LetterAction.OpenGrimoire grimoire -> {
                        playPageTurnSound();
                        minecraft.gui.setScreen(new GrimoireScreen(shell, grimoire.entries()));
                    }
                }
            } else if (!letters.isFront(letterHit.letterId())) {
                letters.bringToFront(letterHit.letterId());
                refreshLetterLayout(null);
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
        if (envelopes.scroll(mouseX, mouseY, vertical)) return true;
        if (envelopes.clickableAt(mouseX, mouseY) != null) return true;
        return letters.scroll(mouseX, mouseY, vertical) || super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public void refreshFromView() { rebuildWidgets(); }

    @Override public void refreshFromView(java.util.Set<net.methanium.veiled.client.UiDomain> changes) {
        if (changes.contains(net.methanium.veiled.client.UiDomain.CONTEXT) || changes.contains(net.methanium.veiled.client.UiDomain.REFERENCE)) {
            rebuildWidgets();
        } else if (changes.contains(net.methanium.veiled.client.UiDomain.LETTERS) && preview == null && gameSource.get() != null) {
            letterModels = ClientLetterInbox.snapshot();
            addLastMatch();
            presentation.reconcile(letterModels);
            if (bookLayout != null) refreshLetterLayout(null);
        }
    }

    LetterModel letter(String id) {
        return letterModels.stream().filter(model -> model.id().equals(id)).findFirst().orElse(null);
    }

    @Override
    public void onClose() { shell.onClose(); }

    @Override
    public void removed() {
        presentation.bookPosition = new ClientLetterPresentationStore.BookPosition(chapter, selectedRoleId, roleListPage, detailPage);
        super.removed();
    }
}
