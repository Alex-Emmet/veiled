package net.methanium.veiled.command.map;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.command.CommandAccess;
import net.methanium.veiled.command.CommandManagers;
import net.methanium.veiled.command.CommandOutput;
import net.methanium.veiled.command.CommandRunner;
import net.methanium.veiled.server.diagnostic.FailureCauses;
import net.methanium.veiled.server.runtime.ServerThreadExecutor;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapCreateCommands {
    private MapCreateCommands() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tree() {
        var root = Commands.literal("create").requires(CommandAccess::canOpenEditor);
        for (String mode : java.util.List.of("blank", "dimension", "save")) {
            var id = Commands.argument("id", StringArgumentType.word());
            var radius = Commands.argument("radius", DoubleArgumentType.doubleArg(0.1)).executes(context ->
                CommandRunner.run(context, "Create map", () -> {
                    var source = context.getSource();
                    var manager = CommandManagers.require(source);
                    var player = source.getPlayerOrException();
                    String mapId = StringArgumentType.getString(context, "id");
                    double value = DoubleArgumentType.getDouble(context, "radius");
                    var admission = switch (mode) {
                        case "blank" -> manager.mapOperations().createMapEditor(player, mapId, value);
                        case "dimension" -> manager.mapOperations().cloneMapEditor(player, mapId, StringArgumentType.getString(context, "dimension"), value);
                        case "save" -> manager.mapOperations().importMapEditor(player, mapId, StringArgumentType.getString(context, "directory"), value);
                        default -> throw new IllegalArgumentException("Unknown map source");
                    };
                    reportAdmission(source, "Create map", admission, "command.veiled.maps.editor_loading");
                }));
            switch (mode) {
                case "blank" -> id.then(radius);
                case "dimension" -> id.then(Commands.argument("dimension", StringArgumentType.word())
                    .suggests(MapCommandSuggestions::suggestLoadedDimensions).then(radius));
                case "save" -> id.then(Commands.argument("directory", StringArgumentType.string())
                    .suggests(MapCommandSuggestions::suggestImportDirectories).then(radius));
                default -> throw new IllegalArgumentException("Unknown map source");
            }
            root.then(Commands.literal(mode).then(id));
        }
        return root;
    }

    static void reportAdmission(CommandSourceStack source, String operation, CompletableFuture<Void> admission, String loading) {
        var editor = source.getPlayer();
        admission.whenCompleteAsync((ignored, failure) -> {
            if (editor == null || editor.isRemoved() || source.getServer().getPlayerList().getPlayer(editor.getUUID()) != editor) return;
            if (failure == null) {
                if (loading != null) CommandOutput.sendTranslated(source, loading);
            } else if (!(FailureCauses.unwrap(failure) instanceof CancellationException)) {
                CommandRunner.reportFailure(source, operation, failure);
            }
        }, ServerThreadExecutor.duringShutdown(source.getServer()));
    }
}
