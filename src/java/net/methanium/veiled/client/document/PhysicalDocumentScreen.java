package net.methanium.veiled.client.document;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.methanium.veiled.client.onboarding.OnboardingExposure;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload.Success;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerPublicView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class PhysicalDocumentScreen extends Screen {
    private final ClientRoomSession.Token connection;
    private final Success snapshot;
    private final List<Component> paragraphs = new ArrayList<>();
    private List<FormattedCharSequence> lines = List.of();
    private int scroll;

    PhysicalDocumentScreen(ClientRoomSession.Token connection, Success snapshot) {
        super(Component.translatable("item.veiled." + snapshot.document().kind().name().toLowerCase(Locale.ROOT)));
        this.connection = connection;
        this.snapshot = snapshot;
        var document = snapshot.document();
        if (document.author() != null) paragraphs.add(Component.translatable("document.veiled.read.author", playerName(document.author())));
        if (document.recipient() != null) paragraphs.add(Component.translatable("document.veiled.read.recipient", playerName(document.recipient())));
        for (UUID signer : document.signatures()) paragraphs.add(Component.translatable("document.veiled.read.signature", playerName(signer)));
        paragraphs.add(Component.empty());
        paragraphs.add(Component.literal(document.text()));
    }

    private static Component playerName(UUID id) {
        return ClientGameState.view().players().stream().filter(player -> player.id().equals(id))
            .findFirst().map(PlayerPublicView::name).<Component>map(Component::literal)
            .orElse(Component.translatable("document.veiled.read.unknown_player"));
    }

    boolean current() {
        return connection.equals(ClientRoomSession.token()) && ClientPhysicalDocumentSession.active(snapshot.matchId());
    }

    @Override protected void init() {
        lines = paragraphs.stream().flatMap(text -> font.split(text, Math.max(1, width - 48)).stream()).toList();
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
            .bounds((width - 120) / 2, height - 28, 120, 20).build());
    }

    @Override public Component getNarrationMessage() {
        var message = title.copy();
        if (current()) paragraphs.forEach(text -> message.append("\n").append(text));
        return message;
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (!current()) return;
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
        if (width <= 48 || height <= 64) return;
        int bottom = height - 36;
        int lineHeight = font.lineHeight + 2;
        scroll = Math.clamp(scroll, 0, Math.max(0, lines.size() * lineHeight - (bottom - 28)));
        graphics.enableScissor(24, 28, width - 24, bottom);
        for (int index = scroll / lineHeight, y = 28 - scroll % lineHeight;
                index < lines.size() && y < bottom; index++, y += lineHeight) {
            graphics.text(font, lines.get(index), 24, y, 0xFFFFFFFF, false);
        }
        graphics.disableScissor();
        OnboardingExposure.physicalDocumentVisible(this, snapshot.matchId(), snapshot.document().documentId(), snapshot.document().revision());
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        scroll = Math.max(0, scroll - (int) (vertical * 24));
        return true;
    }
}
