package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import net.methanium.veiled.server.runtime.*;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.function.Consumer;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.ValidationReport;
import net.methanium.veiled.server.GameManager;
import net.methanium.veiled.server.runtime.VeiledOperationException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;

final class MapCommandValidation {
    private MapCommandValidation() {}

    static int validateMap(CommandContext<CommandSourceStack> context, Integer requestedPlayers) {
        GameManager manager = CommandManagers.require(context.getSource());
        String id = StringArgumentType.getString(context, "id");
        MapDefinition map = manager.maps().get(id);
        if (map == null) {
            context.getSource().sendFailure(Component.translatable("command.veiled.maps.unknown", id,
                manager.maps().all().stream().map(MapDefinition::id).sorted().toList()));
            return 0;
        }
        int playerCount = requestedPlayers == null ? 0 : requestedPlayers;
        var report = manager.configuration().analyzeMap(map, playerCount).validation();
        if (report.valid()) {
            if (requestedPlayers == null) CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.valid", id, map.capacity());
            else CommandOutput.sendTranslated(context.getSource(), "command.veiled.maps.valid_players", id, playerCount, map.capacity());
            return 1;
        }
        report.issues().forEach(issue -> context.getSource().sendFailure(
            Component.translatable(issue.translationKey(), issue.arguments().toArray())));
        return 0;
    }

    static int diagnose(CommandSourceStack source, String id) {
        var manager = CommandManagers.require(source);
        var repository = manager.maps();
        var problems = repository.loadProblems().stream().filter(problem -> problem.id().equals(id)).toList();
        boolean found = !problems.isEmpty();
        String recoveryProblem = manager.matchMapSources().mapRecoveryProblem(id);
        if (recoveryProblem != null) {
            found = true;
            source.sendSystemMessage(Component.literal("Save recovery is blocked for " + id + ": " + recoveryProblem));
        }
        var published = repository.get(id);
        if (published != null) {
            found = true;
            var matchState = manager.matchMapSources().mapWorldState(published, net.methanium.veiled.infrastructure.world.WorldPurpose.MATCH);
            var editState = manager.matchMapSources().mapWorldState(published, net.methanium.veiled.infrastructure.world.WorldPurpose.EDIT);
            source.sendSystemMessage(Component.literal("Published map " + id + ", metadata revision "
                + published.revision() + ", artifact revision " + published.artifactRevision()
                + ", match world " + matchState + ", editor world " + editState));
            if (matchState != net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE
                    || editState != net.methanium.veiled.infrastructure.world.WorldState.AVAILABLE) {
                source.sendSystemMessage(Component.literal(manager.matchMapSources().validateMapTemplate(published).reason()));
            }
        }
        var draft = repository.getDraft(id);
        if (draft != null) {
            found = true;
            source.sendSystemMessage(Component.literal("Saved draft " + id + ", revision " + draft.revision()));
        }
        var legacy = repository.getLegacy(id);
        if (legacy != null) {
            found = true;
            source.sendSystemMessage(Component.literal("Legacy map " + id + " requires world migration, revision "
                + legacy.revision()));
        }
        if (!found) {
            CommandOutput.sendTranslated(source, "command.veiled.maps.no_load_problems", id);
            return 1;
        }
        for (var problem : problems) {
            String details = problem.reason();
            if (problem.parsed() != null) {
                details += " (metadata revision " + problem.parsed().revision()
                    + ", artifact revision " + problem.parsed().artifactRevision() + ")";
            }
            source.sendSystemMessage(Component.literal(problem.path() + ": " + details));
            for (var issue : problem.issues()) {
                source.sendSystemMessage(Component.translatable(issue.translationKey(), issue.arguments().toArray()));
            }
        }
        return 1;
    }

    static net.methanium.veiled.map.authoring.MapDraft requireDraft(CommandSourceStack source, ServerPlayer player) {
        var draft = CommandManagers.require(source).mapAdmin().draft(player.getUUID());
        if (draft == null) throw VeiledOperationException.translated("error.veiled.map.no_edit_in_progress");
        return draft;
    }

    static void validateDraft(CommandSourceStack source, ServerPlayer player) {
        inspectDraft(source, player, report -> {
            if (report.issues().isEmpty()) {
                CommandOutput.sendTranslated(source, "command.veiled.maps.draft_valid");
                return;
            }
            for (var issue : report.issues()) {
                CommandOutput.send(source, Component.translatable(issue.translationKey(), issue.arguments().toArray()));
            }
        });
    }

    static void inspectDraft(CommandSourceStack source, ServerPlayer player, Consumer<ValidationReport> inspected) {
        CommandManagers.require(source).mapAdmin().validateDraftReport(player).whenCompleteAsync((report, failure) -> {
            if (failure == null) inspected.accept(report);
            else CommandRunner.reportFailure(source, "Validate map draft", failure);
        }, source.getServer());
    }
}
