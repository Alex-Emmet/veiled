package net.methanium.veiled.command.map;

import net.methanium.veiled.command.*;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

final class MapEditorOpenCommand {
    private MapEditorOpenCommand() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("edit").requires(CommandAccess::canOpenEditor)
            .then(Commands.argument("map", StringArgumentType.word())
                .suggests(MapCommandSuggestions::suggestEditableMapIds)
                .executes(context -> CommandRunner.run(context, "Open map editor", () -> {
                    var source = context.getSource();
                    CommandManagers.require(source).mapOperations().openMapEditor(source.getPlayerOrException(),
                        StringArgumentType.getString(context, "map"));
                    CommandOutput.sendTranslated(source, "command.veiled.maps.editor_loading");
                })));
    }
}
