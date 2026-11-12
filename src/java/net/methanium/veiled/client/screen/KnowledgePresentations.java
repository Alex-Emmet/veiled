package net.methanium.veiled.client.screen;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.minecraft.network.chat.Component;

public final class KnowledgePresentations {
    private static final Map<String, java.util.function.BiFunction<KnowledgeTextContext, KnowledgeView, Component>> PRESENTATIONS = new HashMap<>();
    static {
        register("auditor_info", (game, entry) -> Component.translatable("knowledge.veiled.auditor."
            + net.methanium.veiled.game.history.VoteAuditResult.valueOf(entry.value().textValue()
                .toUpperCase(java.util.Locale.ROOT)).name().toLowerCase(java.util.Locale.ROOT),
            entry.round() + 1, KnowledgeTextFormatter.player(game, entry.subject().players().getFirst())));
        register("apothecary_info", (game, entry) -> Component.translatable("knowledge.veiled.apothecary."
            + (entry.value().booleanValue() ? "yes" : "no"), entry.round() + 1,
            KnowledgeTextFormatter.player(game, entry.subject().players().getFirst())));
        register("bellkeeper_info", (game, entry) -> Component.translatable(
            "knowledge.veiled.bellkeeper." + (entry.value().booleanValue() ? "yes" : "no")));
        register("infiltrator_info", (game, entry) -> Component.translatable("knowledge.veiled.infiltrator"
            + (entry.value().players().isEmpty() ? ".none" : ""), entry.round() + 1,
            KnowledgeTextFormatter.player(game, entry.subject().players().getFirst()),
            playerList(game, entry.value().players())));
        register("steward_info", (game, entry) -> Component.translatable("knowledge.veiled.steward", KnowledgeTextFormatter.player(game, entry.value().player())));
        register("nightwatchman_info", (game, entry) -> Component.translatable("knowledge.veiled.nightwatchman", KnowledgeTextFormatter.player(game, entry.value().player())));
        register("knight_info", (game, entry) -> players(game, "knowledge.veiled.knight", entry.value().players()));
        register("noble_info", (game, entry) -> players(game, "knowledge.veiled.noble", entry.value().players()));
        register("shugenja_info", (game, entry) -> Component.translatable("knowledge.veiled.shugenja."
            + (entry.value().booleanValue() ? "clockwise" : "anticlockwise")));
        register("seamstress_info", (game, entry) -> players(game, "knowledge.veiled.seamstress."
            + (entry.value().booleanValue() ? "same" : "different"), entry.subject().players()));
        register("chambermaid_info", (game, entry) -> players(game, "knowledge.veiled.chambermaid." + switch (entry.value().integerValue()) {
            case 0 -> "none";
            case 1 -> "one";
            case 2 -> "both";
            default -> throw new IllegalArgumentException("Invalid Chambermaid count");
        }, entry.subject().players()));
        register("instigator_safe_claims", KnowledgePresentations::safeClaims);
        register("snitch_safe_claims", KnowledgePresentations::safeClaims);
        register("snitch_identity", (game, entry) -> Component.translatable("knowledge.veiled.snitch_identity",
            KnowledgeTextFormatter.player(game, entry.value().player())));
    }

    private KnowledgePresentations() {}

    public static void register(String source, java.util.function.BiFunction<KnowledgeTextContext, KnowledgeView, Component> presentation) {
        PRESENTATIONS.put(source, presentation);
    }

    public static Component render(PlayerGameView game, KnowledgeView knowledge) {
        return render(KnowledgeTextContext.live(game), knowledge);
    }

    public static Component render(KnowledgeTextContext game, KnowledgeView knowledge) {
        var presentation = PRESENTATIONS.get(knowledge.source());
        return presentation == null ? KnowledgeTextFormatter.formatValue(game, knowledge) : presentation.apply(game, knowledge);
    }

    private static Component players(KnowledgeTextContext game, String key, List<java.util.UUID> players) {
        return Component.translatable(key, players.stream().map(id -> KnowledgeTextFormatter.player(game, id)).toArray());
    }

    private static Component playerList(KnowledgeTextContext game, List<java.util.UUID> players) {
        var result = Component.empty();
        for (int index = 0; index < players.size(); index++) {
            if (index > 0) {
                String suffix = players.size() == 2 ? "pair" : index + 1 == players.size() ? "last" : "middle";
                result.append(Component.translatable("letter.veiled.list.join." + suffix));
            }
            result.append(KnowledgeTextFormatter.player(game, players.get(index)));
        }
        return result;
    }

    private static Component safeClaims(KnowledgeTextContext game, KnowledgeView entry) {
        boolean snitch = entry.source().equals("snitch_safe_claims");
        var roles = entry.value().roleIds();
        var list = Component.empty();
        for (int index = 0; index < roles.size(); index++) {
            if (index > 0) {
                String suffix = index < roles.size() - 1 ? "middle" : roles.size() == 2 ? "pair" : "last";
                String prefix = snitch ? "letter.veiled.info.snitch_safe_claim.join." : "knowledge.veiled.safe_claim.join.";
                list.append(Component.translatable(prefix + suffix));
            }
            var role = KnowledgeTextFormatter.role(game, roles.get(index));
            list.append(snitch ? role : Component.translatable("knowledge.veiled.role_article", role));
        }
        if (snitch) return Component.translatable("knowledge.veiled.snitch_safe_claim",
            KnowledgeTextFormatter.player(game, entry.subject().players().getFirst()), list);
        return Component.translatable(roles.size() == 1 ? "knowledge.veiled.safe_claim.one" : "knowledge.veiled.safe_claim.many", list);
    }
}
