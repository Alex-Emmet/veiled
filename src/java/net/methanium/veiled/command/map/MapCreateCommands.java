package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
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
                    switch (mode) {
                        case "blank" -> manager.mapOperations().createMapEditor(player, mapId, value);
                        case "dimension" -> manager.mapOperations().cloneMapEditor(player, mapId, StringArgumentType.getString(context, "dimension"), value);
                        case "save" -> manager.mapOperations().importMapEditor(player, mapId, StringArgumentType.getString(context, "directory"), value);
                        default -> throw new IllegalArgumentException("Unknown map source");
                    }
                    CommandOutput.sendTranslated(source, "command.veiled.maps.editor_loading");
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
}
