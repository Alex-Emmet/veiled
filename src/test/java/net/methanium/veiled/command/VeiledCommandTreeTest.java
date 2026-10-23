package net.methanium.veiled.command;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeAll;

import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.commands.CommandSourceStack;

class VeiledCommandTreeTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void registersCommandsInTheirDomainNamespaces() {
        var root = VeiledCommands.commandTree().build();
        assertNotNull(path(root, "roster", "edit"));
        assertNotNull(path(root, "roster", "roles", "enable"));
        assertNotNull(path(root, "roster", "preset", "apply"));
        assertNotNull(path(root, "settings", "edit"));
        assertNotNull(path(root, "match", "start"));
        assertNotNull(path(root, "map", "edit", "map"));
        assertNotNull(path(root, "editor", "undo"));
        assertNotNull(path(root, "maintenance", "cleanup", "retry"));
    }

    @Test
    void doesNotRegisterTheOldGrammar() {
        var root = VeiledCommands.commandTree().build();
        assertNull(path(root, "preset"));
        assertNull(path(root, "role", "setup"));
        assertNull(path(root, "config", "setup"));
        assertNull(path(root, "map", "copy"));
        assertNull(path(root, "cleanup", "retry"));
        assertNull(path(root, "map", "edit", "undo"));
        assertNull(path(root, "map", "editor"));
    }

    @SafeVarargs
    private static CommandNode<CommandSourceStack> path(
            CommandNode<CommandSourceStack> root, String... names) {
        CommandNode<CommandSourceStack> node = root;
        for (String name : names) {
            if (node == null) return null;
            node = node.getChild(name);
        }
        return node;
    }
}
