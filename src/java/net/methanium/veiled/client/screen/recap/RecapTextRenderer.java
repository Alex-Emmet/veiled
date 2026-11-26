package net.methanium.veiled.client.screen.recap;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.recap.ClientMatchRecapStore;
import net.methanium.veiled.client.recap.ClientRecapPageSession.ReferenceState;
import net.methanium.veiled.client.screen.book.reference.RoleBookTermStyle;


import java.util.*;
import net.methanium.veiled.client.presentation.VeiledRoleText;
import net.methanium.veiled.presentation.recap.model.*;
import net.methanium.veiled.presentation.text.*;
import net.minecraft.ChatFormatting;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.*;

/** Local non-executable link tokens survive font wrapping in glyph styles. */
public final class RecapTextRenderer {
    private final RecapReferenceContext references;
    private final Map<String, RecapLink> links = new HashMap<>();
    private final Map<RecapLink, String> tokens = new HashMap<>();
    private final Set<String> diagnostics = new HashSet<>();
    public RecapTextRenderer(MatchRecap recap) {
        this(recap, null);
    }

    RecapTextRenderer(MatchRecap recap, ClientMatchRecapStore.Entry entry) {
        references = new RecapReferenceContext(recap, entry);
    }
    public RecapReferenceContext references() { return references; }
    public RecapLink resolve(String token) { return links.get(token); }
    public Component message(RecapMessage message) {
        try {
            var result = Component.empty();
            for (var part : TranslationTemplate.parse(Language.getInstance().getOrDefault(message.key()), message.arguments().size())) {
                switch (part) {
                    case TranslationTemplate.Literal literal -> result.append(markup(literal.value()));
                    case TranslationTemplate.Slot slot -> result.append(argument(message.arguments().get(slot.index())));
                }
            }
            return result;
        } catch (IllegalArgumentException invalid) {
            diagnostic(message.key(), net.methanium.veiled.client.recap.RecapDiagnostics.Event.TEMPLATE_INVALID,
                net.methanium.veiled.client.recap.RecapDiagnostics.Reason.TEMPLATE);
            return Component.translatable("result.veiled.reference.unavailable");
        }
    }
    private Component argument(RecapMessage.Argument value) {
        return switch (value) {
            case RecapMessage.Player player -> Component.literal(references.playerName(player.id()));
            case RecapMessage.Role role -> reference(new RecapLink.Role(role.id()), null);
            case RecapMessage.TeamRef team -> reference(new RecapLink.Team(team.value()), null);
            case RecapMessage.ArchetypeRef archetype -> reference(new RecapLink.Archetype(archetype.value()), null);
            case RecapMessage.TermRef term -> reference(new RecapLink.Term(term.id()), null);
            case RecapMessage.Text text -> Component.literal(text.value());
            case RecapMessage.Number number -> Component.literal(Long.toString(number.value()));
            case RecapMessage.Nested nested -> message(nested.value());
            case RecapMessage.Sequence sequence -> {
                var out = Component.empty();
                var values = sequence.values();
                if (values.size() == 2) yield message(RecapMessage.of("result.veiled.list.pair",
                    new RecapMessage.Nested(values.getFirst()), new RecapMessage.Nested(values.getLast())));
                for (int i = 0; i < values.size(); i++) {
                    if (i > 0) out.append(Component.translatable(i == values.size() - 1 ? "result.veiled.list.final_separator" : "result.veiled.list.separator"));
                    out.append(message(values.get(i)));
                }
                yield out;
            }
        };
    }
    public Component translated(String key) { return markup(Language.getInstance().getOrDefault(key)); }
    public Component markup(String literal) {
        var result = Component.empty();
        for (var token : VeiledMarkup.parse(literal).tokens()) {
            switch (token.kind()) {
                case TEXT -> result.append(token.visible());
                case ROLE -> result.append(reference(new RecapLink.Role(token.id()), token.visible()));
                case TERM -> result.append(reference(new RecapLink.Term(token.id()), token.visible()));
                case CHANCE -> {
                    String chance = references.setting("chance." + token.id());
                    result.append(Component.literal(token.visible() + " ").append(chance == null
                        ? Component.translatable("result.veiled.reference.unavailable") : Component.literal(chance)));
                }
            }
        }
        return result;
    }
    public Component reference(RecapLink link, String label) {
        var state = references.state(link);
        if (state == ReferenceState.ABSENT) {
            diagnostic(link.toString(), net.methanium.veiled.client.recap.RecapDiagnostics.Event.REFERENCE_MISSING,
                link instanceof RecapLink.Role ? net.methanium.veiled.client.recap.RecapDiagnostics.Reason.ROLE : net.methanium.veiled.client.recap.RecapDiagnostics.Reason.TERM);
            return label == null ? Component.translatable("result.veiled.value.unknown_role") : Component.literal(label);
        }
        String key;
        ChatFormatting color;
        if (link instanceof RecapLink.Role roleLink) {
            var role = references.role(roleLink.roleId());
            key = role.map(RecapRole::nameKey).orElse("result.veiled.value.unknown_role");
            color = role.map(value -> VeiledRoleText.archetypeColor(value.displayArchetype())).orElse(ChatFormatting.GRAY);
        } else {
            var term = term(link); key = references.termName(link);
            color = link instanceof RecapLink.Team team ? VeiledRoleText.teamColor(team.value().name())
                : link instanceof RecapLink.Archetype archetype ? VeiledRoleText.archetypeColor(archetype.value().name()) : RoleBookTermStyle.color(term);
        }
        // The paper palette's dark shades need brighter equivalents on recap panels.
        color = switch (color) {
            case DARK_GREEN -> ChatFormatting.GREEN;
            case DARK_RED -> ChatFormatting.RED;
            case DARK_AQUA -> ChatFormatting.AQUA;
            case DARK_PURPLE -> ChatFormatting.LIGHT_PURPLE;
            case DARK_GRAY -> ChatFormatting.GRAY;
            case BLUE -> ChatFormatting.AQUA;
            default -> color;
        };
        String token = tokens.computeIfAbsent(link, ignored -> {
            String id = "recap:" + tokens.size(); links.put(id, link); return id;
        });
        var visible = label == null ? Component.translatable(key) : Component.literal(label);
        var shade = color;
        return visible.withStyle(style -> style.withColor(shade).withUnderlined(true).withInsertion(token));
    }
    public static GameTerm term(RecapLink link) {
        return switch (link) {
            case RecapLink.Term term -> GameTerm.require(term.termId());
            case RecapLink.Team team -> GameTerm.require(team.value() == net.methanium.veiled.game.content.role.definition.Team.BAD ? "evil" : team.value().name().toLowerCase(Locale.ROOT));
            case RecapLink.Archetype archetype -> GameTerm.require(archetype.value().name().toLowerCase(Locale.ROOT));
            case RecapLink.Role ignored -> throw new IllegalArgumentException("Role is not a term");
        };
    }
    public List<Component> detail(RecapLink link) {
        var state = references.state(link);
        if (state != ReferenceState.PRESENT) {
            String key = switch (state) {
                case FAILED -> "result.veiled.reference.failed";
                case ABSENT -> "result.veiled.reference.unavailable";
                default -> "result.veiled.reference.loading";
            };
            return List.of(Component.translatable(key));
        }
        if (link instanceof RecapLink.Role roleLink) {
            var role = references.role(roleLink.roleId()).orElseThrow();
            var result = new ArrayList<Component>();
            result.add(reference(link, null));
            result.add(Component.empty().append(reference(new RecapLink.Archetype(net.methanium.veiled.game.content.role.definition.RoleArchetype.valueOf(role.displayArchetype())), null))
                .append(" · ").append(reference(new RecapLink.Team(role.defaultTeam()), null)));
            result.add(translated(role.timingKey())); result.add(translated(role.descriptionKey()));
            if (!role.afterDeathKey().isEmpty()) result.add(translated(role.afterDeathKey()));
            return List.copyOf(result);
        }
        return List.of(reference(link, null), translated(references.termDescription(link)));
    }
    private void diagnostic(String localIdentity, net.methanium.veiled.client.recap.RecapDiagnostics.Event event,
            net.methanium.veiled.client.recap.RecapDiagnostics.Reason reason) {
        if (diagnostics.size() < 32 && diagnostics.add(localIdentity)) net.methanium.veiled.client.recap.RecapDiagnostics.record(event, reason, 1);
    }
}
