package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.minecraft.network.chat.Component;

record ActionInstructionModel(Component title, Component instruction, Component progress, boolean awaitingServer) {}
