package net.methanium.veiled.client.screen.book;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

public final class LetterLinkFocus {
    private static final int MAX_VISIBLE_LINKS = 16;
    private final List<Link> links = new ArrayList<>();

    private static final class Link {
        final Button widget;
        LetterAction target;

        Link(Consumer<LetterAction> activate) {
            widget = Button.builder(Component.empty(), button -> {
                if (target != null) activate.accept(target);
            }).bounds(0, 0, 0, 0).build();
            clear();
        }

        void hide() {
            widget.active = widget.visible = false;
        }

        void clear() {
            hide();
            widget.setFocused(false);
            target = null;
        }

        void bind(LetterAction action) {
            if (!action.equals(target)) widget.setFocused(false);
            target = action;
            widget.setMessage(label(action));
            widget.active = widget.visible = true;
        }
    }

    public LetterLinkFocus(Consumer<LetterAction> activate) {
        for (int index = 0; index < MAX_VISIBLE_LINKS; index++) links.add(new Link(activate));
    }

    public void install(Consumer<Button> add) { links.forEach(link -> add.accept(link.widget)); }

    public void clear() { links.forEach(Link::clear); }

    public void layoutChanged() { links.forEach(Link::hide); }

    public Button widget(LetterAction target) {
        return links.stream().filter(link -> link.widget.active && target.equals(link.target))
            .findFirst().map(link -> link.widget).orElse(null);
    }

    public void extract(GuiGraphicsExtractor graphics, Map<LetterAction, List<UiRect>> geometry) {
        for (var link : links) {
            if (link.target == null || !geometry.containsKey(link.target)) link.clear();
            else link.bind(link.target);
        }
        for (var entry : geometry.entrySet()) {
            Button button = widget(entry.getKey());
            if (button == null) {
                var unused = links.stream().filter(link -> !link.widget.active).findFirst().orElse(null);
                if (unused == null) break;
                unused.bind(entry.getKey());
                button = unused.widget;
            }
            if (!button.isFocused()) continue;
            for (var bounds : entry.getValue()) {
                graphics.outline(bounds.left(), bounds.top(), bounds.width(), bounds.height(), 0xFF724619);
            }
        }
    }

    private static Component label(LetterAction action) {
        return switch (action) {
            case LetterAction.OpenRole role -> referenceName(role.roleId());
            case LetterAction.OpenTerm term -> referenceName("term:" + term.termId());
            case LetterAction.OpenGrimoire ignored -> Component.translatable(net.methanium.veiled.presentation.text.GameTerm.GRIMOIRE.nameTranslationKey());
        };
    }

    private static Component referenceName(String id) {
        return ClientBookReferenceState.role(id).<Component>map(role -> Component.translatable(role.name()))
            .orElseGet(() -> Component.literal(id.startsWith("term:") ? id.substring(5) : id));
    }
}
