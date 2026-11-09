package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.methanium.veiled.game.presentation.PublicDeclaration;
import net.methanium.veiled.game.information.InformationPresentations;
import net.methanium.veiled.Veiled;
import net.minecraft.network.chat.Component;

import net.methanium.veiled.network.view.KnowledgeView;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.GameResultView;

final class LetterModelFactory {
    private LetterModelFactory() {}

    static List<LetterModel> build(BookReferenceView reference, PlayerGameView game) {
        return build(reference, game, game == null ? null : game.result());
    }

    static List<LetterModel> build(BookReferenceView reference, PlayerGameView game, GameResultView matchResult) {
        return build(reference, game, matchResult, reference, null);
    }

    static List<LetterModel> build(BookReferenceView reference, PlayerGameView game, GameResultView matchResult,
            BookReferenceView resultReference, net.methanium.veiled.network.view.PublicMatchSettingsView settings) {
        return build(reference, game, matchResult, resultReference, settings, null, null);
    }

    static List<LetterModel> build(BookReferenceView reference, PlayerGameView game, GameResultView matchResult,
            BookReferenceView resultReference, net.methanium.veiled.network.view.PublicMatchSettingsView settings,
            net.methanium.veiled.network.view.ReferenceKey key,
            net.methanium.veiled.network.view.PublicReferenceDocument resultDocument) {
        List<LetterModel> result = new ArrayList<>();
        if (game != null) result.add(roleLetter(reference, game));
        var roster = rosterLetter(reference, game);
        result.add(roster);
        if (key != null) result.add(rulesLetter(key, settings, LetterKind.RULES));
        if (resultDocument != null && matchResult != null && !resultDocument.key().equals(key))
            result.add(rulesLetter(resultDocument.key(), resultDocument.content().settings(), LetterKind.RESULT_RULES));
        if (game != null && !game.publicDeclarations().isEmpty()) {
            var announcements = game.publicDeclarations().stream()
                .filter(declaration -> !declaration.titleTranslationKey().equals("splash.veiled.hydra_revealed.title")).toList();
            var byTitle = new LinkedHashMap<String, List<PublicDeclaration>>();
            for (var announcement : announcements) {
                byTitle.computeIfAbsent(announcement.titleTranslationKey(), ignored -> new ArrayList<>()).add(announcement);
            }
            byTitle.forEach((title, declarations) -> {
                String seal = switch (title) {
                    case "splash.veiled.heretic.title" -> "heretic_reveal";
                    case "public.veiled.ice_witch.title" -> "ice_witch_deferred";
                    default -> "public_announcements";
                };
                String argument = declarations.getLast().argument();
                result.add(new LetterModel(game.matchId() + ":public_announcements:" + title, LetterKind.PUBLIC_ANNOUNCEMENTS,
                    declarationParagraphs(declarations), Veiled.id("textures/gui/sprites/ui/seals/" + seal + ".png"),
                    Component.translatable(title, argument.startsWith("role.veiled.")
                        ? Component.translatable(argument) : Component.literal(argument))));
            });
        }
        if (game != null) {
            var groups = LetterKnowledgeRouting.partition(game.knowledge());
            addKnowledgeLetter(result, reference, game, groups.get(LetterKnowledgeRouting.Group.INITIAL),
                LetterKind.INITIAL_INFORMATION, "initial_information");
            addKnowledgeLetter(result, reference, game, groups.get(LetterKnowledgeRouting.Group.DAILY),
                LetterKind.ROLE_INFORMATION, "information");
            var team = teamLetter(game);
            if (team != null) result.add(team);
            addKnowledgeLetter(result, reference, game, groups.get(LetterKnowledgeRouting.Group.TEAM),
                LetterKind.TEAM_DOSSIER, "team_information");
            addKnowledgeLetter(result, reference, game, groups.get(LetterKnowledgeRouting.Group.SAFE_CLAIMS),
                LetterKind.SAFE_CLAIMS, "safe_claims");
            boolean hitmanPossible = reference.availableRoleIds().contains("hitman");
            if (hitmanPossible) {
                var publicTargets = game.publicParameters().publicHitmanTargetRoleIds();
                if (!publicTargets.isEmpty()) {
                    result.add(publicHitmanLetter(reference, game, publicTargets));
                } else if (game.ownRole().id().equals("hitman") && !game.privateHitmanTargetRoleIds().isEmpty()) {
                    result.add(privateHitmanLetter(reference, game));
                }
            }
            addKnowledgeLetter(result, reference, game, groups.get(LetterKnowledgeRouting.Group.PROSECUTOR),
                LetterKind.PROSECUTOR_CONTRACT, "prosecutor_contract");
            var hydraReveal = groups.get(LetterKnowledgeRouting.Group.HYDRA_REVEAL);
            if (!hydraReveal.isEmpty()) {
                addKnowledgeLetter(result, reference, game, hydraReveal, LetterKind.HYDRA, "hydra_reveal");
            } else {
                var declarations = game.publicDeclarations().stream()
                    .filter(declaration -> declaration.titleTranslationKey().equals("splash.veiled.hydra_revealed.title")).toList();
                if (!declarations.isEmpty()) result.add(new LetterModel(game.matchId() + ":hydra_reveal",
                    LetterKind.HYDRA, declarationParagraphs(declarations)));
            }
            if (game.ownRole().id().equals("hydra")) {
                result.add(new LetterModel(game.matchId() + ":hydra", LetterKind.HYDRA,
                    List.of(LetterTextTemplate.translated("ability.veiled.hydra_consensus.description", Map.of())),
                    Veiled.id("textures/gui/sprites/ui/seals/hydra_instructions.png"),
                    Component.translatable("ability.veiled.hydra_consensus.name")));
            }
        }
        if (matchResult != null && resultReference != null) result.add(summaryLetter(resultReference, matchResult));
        return List.copyOf(result);
    }

    private static LetterModel rulesLetter(net.methanium.veiled.network.view.ReferenceKey key,
            net.methanium.veiled.network.view.PublicMatchSettingsView settings, LetterKind kind) {
        var paragraphs = new ArrayList<LetterParagraph>();
        if (settings == null) paragraphs.add(new LetterParagraph(List.of(LetterSpan.text(
            Component.translatable("letter.veiled.rules.unresolved")))));
        else {
            net.methanium.veiled.config.GameSettingSection previous = null;
            for (var entry : settings.entries()) {
                var section = net.methanium.veiled.config.GameSettingCatalog.require(entry.settingId()).section();
                if (section != net.methanium.veiled.config.GameSettingSection.MATCH_RULES
                        && !Set.of("morningTicks", "freeDayTicks", "meetingTicks", "nightMinimumTicks").contains(entry.settingId())) continue;
                if (section != previous) paragraphs.add(new LetterParagraph(List.of(LetterSpan.text(
                    Component.translatable("screen.veiled.setup.section." + section.name().toLowerCase(java.util.Locale.ROOT)))), 1));
                previous = section;
                paragraphs.add(new LetterParagraph(List.of(LetterSpan.text(Component.translatable("setting.veiled."
                    + GameSettingText.snakeCase(entry.settingId())).append(": ")
                    .append(entry.effectiveValue().replaceFirst(" \\(\\d+ ticks\\)$", "")))), 1));
            }
        }
        return new LetterModel(key.roomEpoch() + ":" + key.matchId() + ":rules", kind, paragraphs);
    }

    private static void addKnowledgeLetter(List<LetterModel> output, BookReferenceView reference,
            PlayerGameView game, List<KnowledgeView> entries, LetterKind kind, String suffix) {
        if (entries.isEmpty()) return;
        var bySource = new LinkedHashMap<String, List<KnowledgeView>>();
        for (var entry : entries) bySource.computeIfAbsent(entry.source(), ignored -> new ArrayList<>()).add(entry);
        bySource.forEach((source, readings) -> {
            var paragraphs = KnowledgeSentenceFormatter.format(reference, game, readings);
            String seal = source.startsWith("collector_copy/") ? "collector_copy"
                : source.equals("hydra_execution_reveal") ? "hydra" : source;
            var label = Component.translatable(InformationPresentations.require(source).sourceLabelTranslationKey());
            if (!paragraphs.isEmpty()) output.add(new LetterModel(game.matchId() + ":" + suffix + ":" + source, kind, paragraphs,
                Veiled.id("textures/gui/sprites/ui/seals/" + seal + ".png"),
                Component.translatable("letter.veiled.envelope." + kind.name().toLowerCase(java.util.Locale.ROOT))
                    .append(" · ").append(label)));
        });
    }

    private static LetterModel roleLetter(BookReferenceView reference, PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.you_are", Map.of("role", LetterText.role(reference, game.ownRole().id()))));
        for (String key : game.ownWinConditions()) {
            paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.win_condition", Map.of("condition", LetterText.translated(key))));
        }
        if (game.ownRole().id().equals("hunter") && game.privateHunterTrophies() >= 0) {
            paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.hunter_trophies",
                Map.of("count", LetterText.number(game.privateHunterTrophies()))));
        }
        return new LetterModel(game.matchId() + ":role", LetterKind.ROLE, paragraphs);
    }

    private static LetterModel teamLetter(PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        var teammates = game.badTeamMembers().stream().filter(member -> !member.playerId().equals(game.selfId())).toList();
        for (var archetype : teammates.stream().map(member -> member.archetype()).distinct().toList()) {
            String key = switch (archetype) {
                case INSTIGATOR -> "letter.veiled.role.bad_team.instigator";
                case ACCOMPLICE -> "letter.veiled.role.bad_team.accomplice";
                case VILLAGER, BURDENER, NEUTRAL -> "letter.veiled.role.bad_team.ally";
            };
            var players = teammates.stream().filter(member -> member.archetype() == archetype)
                .map(member -> LetterText.player(game, member.playerId())).toList();
            paragraphs.add(players.size() == 1 ? LetterTextTemplate.translated(key, Map.of("player", players.getFirst()))
                : LetterTextTemplate.translatedList(key + ".plural", players, "letter.veiled.list.join"));
        }
        return paragraphs.isEmpty() ? null : new LetterModel(game.matchId() + ":team", LetterKind.TEAM_DOSSIER, paragraphs);
    }

    private static LetterModel publicHitmanLetter(BookReferenceView reference, PlayerGameView game, List<String> targets) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translatedList("letter.veiled.role.hitman_public_contract",
            targets.stream().map(id -> LetterText.role(reference, id)).toList(), "letter.veiled.list.join"));
        if (game.ownRole().id().equals("hitman")) addHitmanProgress(paragraphs, reference, game);
        return new LetterModel(game.matchId() + ":hitman_contract", LetterKind.HITMAN_CONTRACT, paragraphs);
    }

    private static LetterModel privateHitmanLetter(BookReferenceView reference, PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.hitman_private_notice", Map.of()));
        paragraphs.add(LetterTextTemplate.translatedList("letter.veiled.role.hitman_contract",
            game.privateHitmanTargetRoleIds().stream().map(id -> LetterText.role(reference, id)).toList(), "letter.veiled.list.join"));
        addHitmanProgress(paragraphs, reference, game);
        return new LetterModel(game.matchId() + ":hitman_contract", LetterKind.HITMAN_CONTRACT, paragraphs);
    }

    private static void addHitmanProgress(List<LetterParagraph> paragraphs, BookReferenceView reference, PlayerGameView game) {
        var rules = game.publicParameters().roleRules().isEmpty()
            ? reference.publicRoleRules() : game.publicParameters().roleRules();
        boolean progress = rules.stream().filter(rule -> rule.ruleId().equals("hitman_progress"))
            .flatMap(rule -> rule.arguments().stream()).anyMatch(argument -> argument.name().equals("mode")
                && argument.value().equals("letter.veiled.roster.setting.enabled"));
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.hitman_settings", Map.of(
            "confirmation", LetterText.translated("letter.veiled.role.hitman_confirmation." + (progress ? "enabled" : "disabled")))));
        if (!game.privateHitmanCompletedRoleIds().isEmpty()) {
            paragraphs.add(LetterTextTemplate.translatedList("letter.veiled.role.hitman_completed",
                game.privateHitmanCompletedRoleIds().stream().map(id -> LetterText.role(reference, id)).toList(), "letter.veiled.list.join"));
        }
    }

    private static List<LetterParagraph> declarationParagraphs(List<PublicDeclaration> declarations) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        for (var declaration : declarations) {
            Component argument = declaration.argument().startsWith("role.veiled.")
                ? Component.translatable(declaration.argument()) : Component.literal(declaration.argument());
            paragraphs.add(new LetterParagraph(List.of(LetterSpan.text(
                Component.translatable(declaration.titleTranslationKey(), argument)))));
            if (!declaration.subtitleTranslationKey().isBlank()) {
                paragraphs.add(new LetterParagraph(List.of(LetterSpan.text(
                    Component.translatable(declaration.subtitleTranslationKey())))));
            }
        }
        return paragraphs;
    }

    private static LetterModel summaryLetter(BookReferenceView reference, GameResultView result) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.summary.winner", Map.of(
            "team", LetterSpan.text(net.minecraft.network.chat.Component.translatable("team.veiled."
                + result.winningTeam().toLowerCase(java.util.Locale.ROOT)).withStyle(
                    net.methanium.veiled.client.VeiledRoleText.teamColor(result.winningTeam()))))));
        paragraphs.add(new LetterParagraph(List.of(LetterText.translated(result.descriptionTranslationKey()))));
        for (var announcement : result.publicDeathAnnouncements()) {
            paragraphs.add(new LetterParagraph(List.of(LetterSpan.text(net.minecraft.network.chat.Component.translatable(
                announcement.titleTranslationKey(), net.minecraft.network.chat.Component.literal(announcement.argument()))))));
        }
        paragraphs.addAll(declarationParagraphs(result.publicDeclarations()));
        for (var player : result.players()) {
            var status = LetterSpan.text(net.minecraft.network.chat.Component.translatable(
                player.alive() ? "status.veiled.alive" : "status.veiled.dead").withStyle(
                    player.alive() ? net.minecraft.ChatFormatting.DARK_GREEN : net.minecraft.ChatFormatting.DARK_RED));
            var startingRole = LetterText.role(reference, player.startingRoleId());
            var finalRole = LetterText.role(reference, player.finalRoleId());
            if (player.startingRoleId().equals(player.finalRoleId())) {
                paragraphs.add(LetterTextTemplate.translated("letter.veiled.summary.player", Map.of(
                    "player", LetterText.raw(player.name()), "role", finalRole, "status", status)));
            } else {
                paragraphs.add(LetterTextTemplate.translated("letter.veiled.summary.player_transformed", Map.of(
                    "player", LetterText.raw(player.name()), "starting_role", startingRole,
                    "final_role", finalRole, "status", status)));
            }
        }
        return new LetterModel("match_summary", LetterKind.SUMMARY, paragraphs);
    }

    private static LetterModel rosterLetter(BookReferenceView reference, PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        var counts = reference.baseRoster();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster.summary", Map.of(
            "villagers", LetterText.rosterCount("villager", counts.villagers()), "burdeners", LetterText.rosterCount("burdener", counts.burdeners()),
            "accomplices", LetterText.rosterCount("accomplice", counts.accomplices()), "instigators", LetterText.rosterCount("instigator", counts.instigators()),
            "neutrals", LetterText.rosterCount("neutral", counts.neutrals()))));
        Set<String> available = Set.copyOf(reference.availableRoleIds());
        Set<String> guaranteed = Set.copyOf(reference.guaranteedRoleIds());
        for (String archetype : List.of("villager", "burdener", "accomplice", "instigator", "neutral")) {
            var archetypeRoles = reference.roles().stream().filter(role -> available.contains(role.id())
                && role.archetype().equalsIgnoreCase(archetype)).toList();
            var required = archetypeRoles.stream().filter(role -> guaranteed.contains(role.id())).toList();
            var roles = archetypeRoles.stream().filter(role -> !guaranteed.contains(role.id())).toList();
            var spans = new ArrayList<LetterSpan>();
            if (!required.isEmpty()) {
                spans.addAll(LetterTextTemplate.translatedList("letter.veiled.roster.guaranteed."
                        + (required.size() == 1 ? "single." : "multiple.") + archetype,
                    required.stream().map(role -> LetterText.role(reference, role.id())).toList(), "letter.veiled.list.join").spans());
                spans.add(LetterText.raw(roles.isEmpty() ? "." : "; "));
            }
            if (!roles.isEmpty()) spans.addAll(LetterTextTemplate.translatedList("letter.veiled.roster."
                    + (required.isEmpty() ? "available." : "possible.") + archetype,
                roles.stream().map(role -> LetterText.role(reference, role.id())).toList(), "letter.veiled.list.join").spans());
            if (!spans.isEmpty()) paragraphs.add(new LetterParagraph(spans));
        }
        for (var rule : reference.publicRoleRules()) {
            String owner = rule.ownerRoleId();
            if (owner.equals("hitman") && rule.ruleId().equals("hitman_contract")) {
                boolean privateContract = rule.arguments().stream().anyMatch(argument -> argument.name().equals("visibility")
                    && argument.value().equals("letter.veiled.roster.visibility.private"));
                if (available.contains(owner) && privateContract) {
                    paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster.hitman_private", Map.of()));
                }
                continue;
            }
            if (owner.isEmpty()) {
                paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster." + rule.ruleId(), Map.of()));
                continue;
            }
            if (!available.contains(owner)) continue;
            Map<String, LetterSpan> arguments = new LinkedHashMap<>();
            arguments.put(owner, LetterText.role(reference, owner));
            for (var argument : rule.arguments()) {
                arguments.put(argument.name(), switch (argument.kind()) {
                    case NUMBER -> LetterText.number(Integer.parseInt(argument.value()));
                    case ROLE -> LetterText.role(reference, argument.value());
                    case TRANSLATION -> LetterText.translated(argument.value());
                });
            }
            boolean roleGuaranteed = reference.guaranteedRoleIds().contains(owner);
            boolean singular = rule.arguments().stream().anyMatch(argument -> argument.name().equals("count")
                && argument.kind() == net.methanium.veiled.network.view.PublicRuleArgumentKind.NUMBER
                && argument.value().equals("1"));
            paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster.rule." + rule.ruleId() + "."
                + (roleGuaranteed ? "guaranteed" : "possible") + (singular ? ".one" : ""), arguments));
        }
        return new LetterModel("roster", LetterKind.ROSTER, paragraphs);
    }

}
