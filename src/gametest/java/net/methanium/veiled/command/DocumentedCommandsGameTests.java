package net.methanium.veiled.command;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.permissions.PermissionSet;

public final class DocumentedCommandsGameTests {
    @GameTest
    public void documentationExamplesParseForAnAdministrator(GameTestHelper helper) throws Exception {
        var player = helper.makeMockServerPlayerInLevel();
        var source = player.createCommandSourceStack().withPermission(PermissionSet.ALL_PERMISSIONS);
        var dispatcher = new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();
        dispatcher.register(VeiledCommands.commandTree());
        try (var input = DocumentedCommandsGameTests.class.getResourceAsStream("/veiled-docs/command-examples.json")) {
            if (input == null) throw new AssertionError("Missing command documentation fixture");
            var examples = com.google.gson.JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonArray();
            for (var example : examples) {
                String command = example.getAsString();
                var parsed = dispatcher.parse(command, source);
                if (parsed.getReader().canRead() || parsed.getContext().getCommand() == null) {
                    helper.fail("Documented command does not parse: " + command + ": " + parsed.getExceptions());
                }
            }
        }
        helper.succeed();
    }
}
