package net.methanium.veiled.server;

import java.util.Set;
import net.methanium.veiled.command.CommandCapability;

public record CommandVisibility(Set<CommandCapability> capabilities) {
    public CommandVisibility { capabilities = Set.copyOf(capabilities); }

    public boolean waitingOperational() { return capabilities.contains(CommandCapability.CONFIGURE_WAITING); }
}
