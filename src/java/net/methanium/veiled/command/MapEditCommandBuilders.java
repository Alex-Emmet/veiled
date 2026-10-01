package net.methanium.veiled.command;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.methanium.veiled.config.GameSettingKey;
import net.methanium.veiled.server.GameManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

final class MapEditCommandBuilders {
    private MapEditCommandBuilders() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapAreaCommands() {
        return Commands.literal("area").requires(CommandAccess::administratorPlayer)
            .then(Commands.literal("center").executes(context -> execute(context, "Set map area center", () -> {
                var source = context.getSource();
                manager(source).mapAdmin().setPlayAreaCenter(source.getPlayerOrException());
                send(source, "Map area center updated.");
            })))
            .then(Commands.literal("radius")
                .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                    .executes(context -> execute(context, "Set map radius", () -> {
                        var source = context.getSource();
                        manager(source).mapAdmin().setMapRadius(
                            source.getPlayerOrException(), DoubleArgumentType.getDouble(context, "radius"));
                        send(source, "Map draft radius updated.");
                    }))));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotCommands() {
        var root = Commands.literal("slot").requires(CommandAccess::administratorPlayer);
        root.then(Commands.literal("add").executes(context -> execute(context, "Add player slot", () -> {
            var source = context.getSource();
            int index = manager(source).mapAdmin().addSlot(source.getPlayerOrException());
            send(source, "Added player slot " + index + ".");
        })));
        root.then(Commands.literal("insert").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(MapCommandSuggestions::slotInsertTargets)
            .executes(context -> execute(context, "Insert player slot", () -> {
                var source = context.getSource();
                manager(source).mapAdmin().insertSlot(source.getPlayerOrException(),
                    IntegerArgumentType.getInteger(context, "index"));
                send(source, "Player slot inserted.");
            }))));
        root.then(Commands.literal("swap").then(Commands.argument("first", IntegerArgumentType.integer(0))
            .suggests(MapCommandSuggestions::slotIndices)
            .then(Commands.argument("second", IntegerArgumentType.integer(0)).suggests(MapCommandSuggestions::slotIndices)
                .executes(context -> execute(context, "Swap player slots", () -> {
                    var source = context.getSource();
                    manager(source).mapAdmin().swapSlots(source.getPlayerOrException(),
                        IntegerArgumentType.getInteger(context, "first"),
                        IntegerArgumentType.getInteger(context, "second"));
                    send(source, "Player slots swapped.");
                })))));
        root.then(Commands.literal("list").executes(context -> execute(context, "List player slots", () -> {
            var source = context.getSource();
            var draft = manager(source).mapAdmin().draft(source.getPlayerOrException().getUUID());
            if (draft == null) throw new net.methanium.veiled.server.VeiledOperationException("No map edit in progress.");
            MapCommandFormatting.showSlots(source, draft.build());
        })));
        root.then(Commands.literal("remove").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(MapCommandSuggestions::slotIndices)
            .executes(context -> execute(context, "Remove player slot", () -> {
                var source = context.getSource();
                manager(source).mapAdmin().removeSlot(source.getPlayerOrException(),
                    IntegerArgumentType.getInteger(context, "index"));
                send(source, "Player slot removed.");
            }))));
        root.then(Commands.literal("move").then(Commands.argument("from", IntegerArgumentType.integer(0))
            .suggests(MapCommandSuggestions::slotIndices)
            .then(Commands.argument("to", IntegerArgumentType.integer(0))
                .suggests(MapCommandSuggestions::slotMoveTargets).executes(context -> execute(context,
                "Move player slot", () -> {
                    var source = context.getSource();
                    manager(source).mapAdmin().moveSlot(source.getPlayerOrException(),
                        IntegerArgumentType.getInteger(context, "from"),
                        IntegerArgumentType.getInteger(context, "to"));
                    send(source, "Player slot moved.");
                })))));
        root.then(slotRegionCommands("house", true));
        root.then(slotRegionCommands("seat", false));
        return root;
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotRegionCommands(
            String name, boolean house) {
        return Commands.literal(name).requires(CommandAccess::administratorPlayer)
            .then(slotPositionCommand("set", house))
            .then(slotPositionClearCommand("clear", house));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotPositionCommand(
        String name, boolean house) {
        var root = Commands.literal(name).requires(CommandAccess::administratorPlayer);
        root.then(Commands.argument("index", IntegerArgumentType.integer(0)).suggests(MapCommandSuggestions::slotIndices)
            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1)).executes(context -> execute(context,
                "Set slot " + name, () -> {
                    var source = context.getSource();
                    var admin = manager(source).mapAdmin();
                    var player = source.getPlayerOrException();
                    int index = IntegerArgumentType.getInteger(context, "index");
                    double radius = DoubleArgumentType.getDouble(context, "radius");
                    if (house) admin.setSlotHouse(player, index, radius);
                    else admin.setSlotSeat(player, index, radius);
                    send(source, "Updated slot " + name + ".");
                }))));
        return root;
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> slotPositionClearCommand(
        String name, boolean house) {
        return Commands.literal(name).then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(house ? MapCommandSuggestions::slotsWithHouse : MapCommandSuggestions::slotsWithSeat)
            .executes(context -> execute(context, "Clear slot position", () -> {
                var source = context.getSource();
                var admin = manager(source).mapAdmin();
                int index = IntegerArgumentType.getInteger(context, "index");
                if (house) admin.clearSlotHouse(source.getPlayerOrException(), index);
                else admin.clearSlotSeat(source.getPlayerOrException(), index);
                send(source, "Cleared slot " + (house ? "house" : "seat") + ".");
            })));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> positionCommand(
        String name, PositionAction action) {
        return Commands.literal(name)
            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                .executes(context -> execute(context, "Set " + name + " position", () -> {
                    var source = context.getSource();
                    action.run(manager(source), source.getPlayerOrException(),
                        DoubleArgumentType.getDouble(context, "radius"));
                    send(source, "Updated " + name + " position.");
                })));
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> positionListCommand(
        String name, PositionAction add, ClearAction clear, IndexedPositionAction set, RemovePositionAction remove) {
        var root = Commands.literal(name).requires(CommandAccess::administratorPlayer);
        root.then(Commands.literal("add").then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
            .executes(context -> execute(context, "Add " + name + " position", () -> {
                var source = context.getSource();
                add.run(manager(source), source.getPlayerOrException(),
                    DoubleArgumentType.getDouble(context, "radius"));
                send(source, "Added " + name + " position.");
            }))));
        root.then(Commands.literal("list").executes(context -> execute(context, "List " + name + " positions", () ->
            MapCommandFormatting.showDraftPositions(context.getSource(), context.getSource().getPlayerOrException(), name))));
        root.then(Commands.literal("set").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(MapCommandSuggestions::executionIndices)
            .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.1))
                .executes(context -> execute(context, "Set " + name + " position", () -> {
                    var source = context.getSource();
                    set.run(manager(source), source.getPlayerOrException(),
                        IntegerArgumentType.getInteger(context, "index"),
                        DoubleArgumentType.getDouble(context, "radius"));
                    send(source, "Updated " + name + " position #"
                        + IntegerArgumentType.getInteger(context, "index") + ".");
                })))));
        root.then(Commands.literal("remove").then(Commands.argument("index", IntegerArgumentType.integer(0))
            .suggests(MapCommandSuggestions::executionIndices)
            .executes(context -> execute(context, "Remove " + name + " position", () -> {
                var source = context.getSource();
                remove.run(manager(source), source.getPlayerOrException(),
                    IntegerArgumentType.getInteger(context, "index"));
                send(source, "Removed " + name + " position #"
                    + IntegerArgumentType.getInteger(context, "index") + ".");
            }))));
        root.then(Commands.literal("clear").executes(context -> execute(context, "Clear " + name + " positions", () -> {
            var source = context.getSource();
            clear.run(manager(source), source.getPlayerOrException());
            send(source, "Cleared " + name + " positions.");
        })));
        return root;
    }

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> mapSettingsCommands() {
        return Commands.literal("settings").requires(CommandAccess::administratorPlayer)
            .then(Commands.literal("show").executes(context -> execute(context, "Show map settings", () -> {
                var source = context.getSource();
                var draft = manager(source).mapAdmin().draft(source.getPlayerOrException().getUUID());
                if (draft == null) throw new net.methanium.veiled.server.VeiledOperationException("No map edit in progress.");
                send(source, MapCommandFormatting.formattedGameConfig(draft.gameDefaults()));
            })))
            .then(Commands.literal("set").then(Commands.argument("setting", StringArgumentType.word())
                .suggests(MapCommandSuggestions::suggestGameSettings)
                .then(Commands.argument("value", StringArgumentType.word())
                    .suggests(MapCommandSuggestions::suggestCurrentMapSettingValue)
                    .executes(context -> execute(context,
                    "Set map game default", () -> {
                        var source = context.getSource();
                        GameSettingKey key = GameSettingKey.require(StringArgumentType.getString(context, "setting"));
                        manager(source).setMapGameDefault(source.getPlayerOrException(), key,
                            StringArgumentType.getString(context, "value"));
                        send(source, "Updated map setting '" + key.id() + "'.");
                    })))));
    }

    private static int execute(CommandContext<CommandSourceStack> context, String action, CommandAction command) {
        return CommandRunner.run(context, action, command::run);
    }

    private static GameManager manager(CommandSourceStack source) {
        return CommandManagers.require(source);
    }

    private static void send(CommandSourceStack source, String message) {
        CommandOutput.send(source, message);
    }

    private static void send(CommandSourceStack source, List<String> lines) {
        send(source, String.join("\n", lines));
    }

    @FunctionalInterface
    interface PositionAction {
        void run(GameManager manager, ServerPlayer player, double radius);
    }

    @FunctionalInterface
    interface ClearAction {
        void run(GameManager manager, ServerPlayer player);
    }

    @FunctionalInterface
    interface IndexedPositionAction {
        void run(GameManager manager, ServerPlayer player, int index, double radius);
    }

    @FunctionalInterface
    interface RemovePositionAction {
        void run(GameManager manager, ServerPlayer player, int index);
    }

    @FunctionalInterface
    private interface CommandAction {
        void run() throws Exception;
    }

}
