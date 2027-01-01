package net.methanium.veiled.client.screen.setup.room;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.client.VeiledScreenInputPolicy;
import net.methanium.veiled.client.hosting.HostController;
import net.methanium.veiled.client.hosting.HostMapPage;
import net.methanium.veiled.client.hosting.admission.HostAccessModel;
import net.methanium.veiled.client.hosting.admission.HostAdmissionPresenter;
import net.methanium.veiled.client.screen.LiveVeiledScreen;
import net.methanium.veiled.client.screen.book.workspace.LetterPaperRenderer;
import net.methanium.veiled.client.screen.book.workspace.LocalBookAndLetterScreen;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ReadyReview;
import net.methanium.veiled.client.voice.RoomVoiceControls;
import net.methanium.veiled.client.voice.SvcClientUiAdapter;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.debug.client.DiagnosticWorkload;
import net.methanium.veiled.network.view.setup.room.SetupCapabilities;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** The private lobby as an open book: players on the left, one topic at a time on the right. */
public final class PrivateRoomScreen extends RoomBookScreen implements VeiledScreenInputPolicy, LiveVeiledScreen {
    enum Section { INVITE, LOBBY, MAP, ROLES, RULES, START }
    private enum Letter { NONE, MENU, OPTIONS, LEAVE }
    private record Owner(ClientRoomSession.Token token, UUID epoch) {}

    private final LetterPaperRenderer paper = new LetterPaperRenderer(
        Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/spritesheets/letter.png"), false);
    private final Map<Section, RoomBookPage> pages = new EnumMap<>(Section.class);
    private Owner owner;
    private SetupCapabilities capabilities;
    private RoomPlayersPage players = new RoomPlayersPage();
    private HostAccessModel access;
    private Section section;
    private Letter letter = Letter.NONE;
    private List<RoomChecklist.Entry> checklist = List.of();
    private String seenMap;
    private List<ReadyReview.RuleChange> seenRules = List.of();

    public PrivateRoomScreen() { super(Component.translatable("screen.veiled.private_room")); }

    HostAccessModel access() { return access; }
    RoomPeople people() { return players.people(); }
    List<RoomChecklist.Entry> checklist() { return checklist; }
    /** During a match only the host opens the book, to manage guests. */
    boolean duringMatch() { return !RoomNavigation.required(); }
    boolean setupContext() { return section == Section.MAP && capabilities != null && capabilities.editSetup(); }
    void dispose() {
        pages.values().forEach(RoomBookPage::close);
        pages.clear();
        access = null;
    }

    public DiagnosticWorkload workload() {
        if (letter == Letter.OPTIONS) return DiagnosticWorkload.ROOM_OPTIONS;
        return section == Section.MAP ? DiagnosticWorkload.MAP_CATALOGUE : DiagnosticWorkload.OTHER;
    }

    void showBook() {
        var room = ClientRoomState.view();
        if (minecraft.player == null || room == null || !room.capabilities().viewReferences()) return;
        minecraft.gui.setScreen(RoomNavigation.referenceChild(this, LocalBookAndLetterScreen.waitingRoom(minecraft.player, this)));
    }
    public void showMaps() { select(Section.MAP); }
    public void showRoles() { select(Section.ROLES); }
    public void showRules() { select(Section.RULES); }
    public void showStart() { select(Section.START); }
    void showPresets() {
        select(Section.ROLES);
        if (page() instanceof RoomRolesPage roles) roles.showPresets();
    }
    void showRule(String setting) {
        boolean role = GameSettingCatalog.require(setting).ownerRoleId().isPresent();
        select(role ? Section.ROLES : Section.RULES);
        if (page() instanceof RoomRolesPage roles) roles.showRule(setting);
        else if (page() instanceof RoomRulesPage rules) rules.show(setting);
    }
    void askToLeave() { letter = Letter.LEAVE; }

    private void select(Section next) {
        letter = Letter.NONE;
        if (next == section) return;
        section = next;
        players.turned();
    }

    private List<Section> sections(SetupCapabilities capabilities) {
        if (duringMatch()) return List.of(capabilities.manageSharing() ? Section.INVITE : Section.LOBBY);
        return capabilities.manageSharing() || capabilities.editSetup() ? List.of(Section.INVITE, Section.MAP, Section.ROLES, Section.RULES, Section.START)
            : List.of(Section.LOBBY, Section.MAP, Section.ROLES, Section.RULES);
    }

    @Override protected RoomBookPage page() {
        return pages.computeIfAbsent(section, key -> switch (key) {
            case INVITE -> new RoomInvitePage(this);
            case LOBBY -> new RoomWaitingPage(this);
            case MAP -> capabilities.editSetup() ? HostMapPage.room(this) : new RoomMapPage(this);
            case ROLES -> new RoomRolesPage(this, capabilities.editSetup());
            case RULES -> new RoomRulesPage(this, capabilities.editSetup());
            case START -> new RoomStartPage(this);
        });
    }

    @Override protected boolean covered() { return letter != Letter.NONE; }

    @Override protected void build(BookUi ui, BookLayout layout) {
        var room = ClientRoomState.view();
        if (room == null) return;
        var next = new Owner(ClientRoomSession.token(), room.roomEpoch());
        if (!next.equals(owner)) {
            dispose();
            owner = next;
            players = new RoomPlayersPage();
            section = null;
            letter = Letter.NONE;
        }
        // Host pages edit, guest pages read. Changing between them needs fresh pages.
        if (capabilities != null && capabilities.editSetup() != room.capabilities().editSetup()) dispose();
        capabilities = room.capabilities();
        var sections = sections(capabilities);
        if (section == null || !sections.contains(section)) section = sections.getFirst();

        var host = HostAccessModel.localOwner();
        if (host == null || HostAdmissionPresenter.current(host) == null) access = null;
        else if (access == null || access.host() != host) access = new HostAccessModel(host);

        players.build(ui, layout.left(), room, access);
        checklist = sections.contains(Section.START) && capabilities.editSetup() ? RoomChecklist.of(this, room, people()) : List.of();
        tabs(tabs(sections), section.name(), id -> select(Section.valueOf(id)));
        page().build(ui, layout.right());
        sideButtons(ui, layout);
        if (letter != Letter.NONE) letter(ui);
    }

    private List<Tab> tabs(List<Section> sections) {
        var changes = ReadyReview.changes();
        if (section == Section.MAP) seenMap = changes.map();
        if (section == Section.RULES) seenRules = changes.rules();
        boolean guest = sections.getFirst() == Section.LOBBY;
        int open = (int) checklist.stream().filter(entry -> entry.kind() != RoomChecklist.Kind.FINE).count();
        boolean blocked = checklist.stream().anyMatch(entry -> entry.kind() == RoomChecklist.Kind.PROBLEM);

        var tabs = new ArrayList<Tab>();
        for (var entry : sections) {
            int color = switch (entry) {
                case INVITE -> 0xFF62C6BC;
                case MAP -> 0xFFF0CB45;
                case ROLES -> 0xFFB3242E;
                case RULES -> 0xFF9A9A9A;
                case LOBBY, START -> 0xFF6FAF4E;
            };
            boolean news = guest && (entry == Section.MAP && changes.map() != null && !changes.map().equals(seenMap)
                || entry == Section.RULES && !changes.rules().isEmpty() && !changes.rules().equals(seenRules));
            tabs.add(new Tab(entry.name(), Component.translatable("lobby.veiled.tab." + entry.name().toLowerCase(java.util.Locale.ROOT)), color,
                entry == Section.ROLES, entry == Section.START ? open : 0, blocked ? BookUi.RED : 0xFFC07818, news));
        }
        return tabs;
    }

    private void sideButtons(BookUi ui, BookLayout layout) {
        if (duringMatch()) return;
        var book = layout.book();
        int size = layout.compact() ? 17 : 20, step = layout.compact() ? 18 : 24;
        int left = layout.compact() ? book.left() : Math.max(4, book.left() - 26);
        int top = layout.compact() ? book.top() - 17 : book.top() + (book.height() - step * 3) / 2 + 5;
        UiRect[] places = new UiRect[3];
        for (int i = 0; i < 3; i++) {
            int x = layout.compact() ? left + i * step : left, y = layout.compact() ? top : top + i * step;
            places[i] = new UiRect(x, y, x + size, y + size);
        }

        ui.icon("chat", places[0], Component.translatable("screen.veiled.room.chat"), true, Component.translatable("screen.veiled.room.chat"),
            () -> RoomSettingsNavigation.chat(this), (graphics, hovered) -> chatIcon(graphics, places[0].left() + (size - 12) / 2, places[0].top() + (size - 10) / 2));
        var microphone = RoomVoiceControls.microphone();
        ui.icon("microphone", places[1], microphone.label(), microphone.active(), microphone.label().copy().append("\n").append(microphone.help()),
            () -> RoomVoiceControls.pressMicrophone(this), (graphics, hovered) -> {
                int x = places[1].left() + (size - 16) / 2, y = places[1].top() + (size - 16) / 2;
                if (microphone.icon() != null) graphics.blit(RenderPipelines.GUI_TEXTURED, microphone.icon(), x, y, 0, 0, 16, 16, 16, 16, 16, 16,
                    microphone.active() ? BookUi.WHITE : 0xFF909090);
                else microphoneIcon(graphics, x + 4, y + 2, microphone.active() ? BookUi.WHITE : 0xFF909090);
            });
        ui.icon("options", places[2], Component.translatable("options.title"), true, Component.translatable("options.title"),
            () -> letter = Letter.OPTIONS, (graphics, hovered) -> optionsIcon(graphics, places[2].left() + (size - 12) / 2, places[2].top() + (size - 11) / 2));
        RoomVoiceControls.tutorialVisible(this);
    }
    private static void chatIcon(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.fill(x, y, x + 12, y + 8, BookUi.WHITE);
        graphics.fill(x + 2, y + 8, x + 5, y + 10, BookUi.WHITE);
        graphics.fill(x + 2, y + 3, x + 10, y + 4, 0xFF606060);
        graphics.fill(x + 2, y + 5, x + 8, y + 6, 0xFF606060);
    }
    private static void microphoneIcon(GuiGraphicsExtractor graphics, int x, int y, int color) {
        graphics.fill(x + 2, y, x + 6, y + 7, color);
        graphics.fill(x, y + 5, x + 1, y + 9, color);
        graphics.fill(x + 7, y + 5, x + 8, y + 9, color);
        graphics.fill(x + 1, y + 9, x + 7, y + 10, color);
        graphics.fill(x + 3, y + 10, x + 5, y + 12, color);
    }
    private static void optionsIcon(GuiGraphicsExtractor graphics, int x, int y) {
        for (int i = 0; i < 3; i++) {
            graphics.fill(x, y + 1 + 4 * i, x + 12, y + 2 + 4 * i, BookUi.WHITE);
            graphics.fill(x + 2 + 3 * i, y + 4 * i, x + 4 + 3 * i, y + 3 + 4 * i, BookUi.WHITE);
        }
    }

    void stopLink(BookUi ui, UiRect area) {
        ui.link("stop_hosting", area.left(), area.bottom() - 12, Component.translatable("lobby.veiled.letter.stop"), BookUi.FADE, this::askToLeave);
    }

    private record Choice(String key, Component text, boolean active, Runnable action) {}

    private void letter(BookUi ui) {
        boolean hosting = capabilities.manageSharing();
        String host = ClientRoomState.view().privateRoom().map(room -> room.ownerName()).orElse("");
        Component title, text = null;
        var choices = new ArrayList<Choice>();
        switch (letter) {
            case MENU -> {
                title = hosting ? Component.translatable("lobby.veiled.letter.open") : Component.translatable("lobby.veiled.book.title", host);
                text = Component.translatable(hosting ? "lobby.veiled.letter.open.help" : "lobby.veiled.letter.guest.help");
                choices.add(new Choice("back_to_lobby", Component.translatable("lobby.veiled.letter.back"), true, () -> letter = Letter.NONE));
                choices.add(new Choice("open_options", Component.translatable("options.title"), true, () -> letter = Letter.OPTIONS));
                choices.add(new Choice("leave_lobby", Component.translatable(hosting ? "lobby.veiled.letter.stop" : "lobby.veiled.letter.leave"), true, this::askToLeave));
            }
            case OPTIONS -> {
                title = Component.translatable("options.title");
                var voice = RoomVoiceControls.voice();
                choices.add(new Choice("voice", voice.label(), voice.active(), RoomVoiceControls::pressVoice));
                choices.add(new Choice("voice_settings", Component.translatable("lobby.veiled.letter.voice"), SvcClientUiAdapter.supported(), () -> SvcClientUiAdapter.open(this)));
                String[] keys = {"options.sounds", "options.accessibility.title", "options.controls", "onboarding.veiled.settings"};
                for (int i = 0; i < keys.length; i++) {
                    var destination = RoomSettingsNavigation.Destination.values()[i];
                    choices.add(new Choice(keys[i], Component.translatable(keys[i]), true, () -> RoomSettingsNavigation.open(this, destination)));
                }
                choices.add(new Choice("back_to_lobby", Component.translatable("lobby.veiled.letter.back"), true, () -> letter = Letter.NONE));
            }
            default -> {
                title = Component.translatable(hosting ? "lobby.veiled.letter.stop_question" : "lobby.veiled.letter.leave_question");
                text = Component.translatable(hosting ? "lobby.veiled.letter.stop_question.help" : "lobby.veiled.letter.leave_question.help");
                choices.add(new Choice("leave_confirmed", Component.translatable(hosting ? "lobby.veiled.letter.stop" : "lobby.veiled.letter.leave"), true, () -> {
                    letter = Letter.NONE;
                    RoomExitActions.leave(Component.translatable("lobby.veiled.letter.leave"));
                }));
                choices.add(new Choice("back_to_lobby", Component.translatable(hosting ? "lobby.veiled.letter.keep" : "lobby.veiled.letter.stay"), true, () -> letter = Letter.NONE));
            }
        }

        boolean list = letter == Letter.OPTIONS;
        int step = list ? 22 : 25, longest = choices.stream().mapToInt(choice -> font.width(choice.text())).max().orElse(0),
            paperWidth = Math.min(width - 8, Math.max(184, longest + 48)), textWidth = paperWidth - 36;
        int lines = text == null ? 0 : Math.min(4, font.split(text, textWidth).size());
        int gap = letter == Letter.MENU ? 6 : 0;
        int paperHeight = 16 + 13 + lines * 10 + 4 + choices.size() * step + gap + 14;
        int left = (width - paperWidth) / 2, top = Math.max(2, (height - paperHeight) / 2);
        ui.layer(BookUi.Layer.LETTER);
        ui.paint((graphics, hovered) -> {
            graphics.fill(0, 0, width, height, 0xA8000000);
            paper.extract(graphics, new UiRect(left, top, left + paperWidth, top + paperHeight), 6, false, false);
        });
        var inner = new UiRect(left + 18, top, left + 18 + textWidth, top + paperHeight);
        int y = top + 16;
        ui.center(inner, y, BookUi.bold(title), BookUi.INK);
        y += 13;
        if (text != null) for (var line : font.split(text, textWidth).subList(0, lines)) {
            int lineY = y, x = inner.left() + (textWidth - font.width(line)) / 2;
            ui.paint((graphics, hovered) -> graphics.text(font, line, x, lineY, BookUi.FADE, false));
            y += 10;
        }
        y += 4;
        for (int i = 0; i < choices.size(); i++) {
            var choice = choices.get(i);
            int buttonY = y + i * step + (i + 1 == choices.size() ? gap : 0);
            ui.button("letter/" + choice.key(), new UiRect(inner.left(), buttonY, inner.right(), buttonY + 20), choice.text(), choice.active(), null, choice.action());
        }
    }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (duringMatch() && !RoomNavigation.editingText(this) && minecraft.options.keyInventory.matches(event)) {
            minecraft.gui.setScreen(null);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public void onClose() {
        if (section == null) return;
        if (letter != Letter.NONE) letter = Letter.NONE;
        else if (page().back()) return;
        else if (duringMatch()) minecraft.gui.setScreen(null);
        else if (section != sections(capabilities).getFirst()) select(sections(capabilities).getFirst());
        else letter = Letter.MENU;
    }
    @Override public void refreshFromView() { rebuild(); }
    @Override public void removed() { players.turned(); }
}
