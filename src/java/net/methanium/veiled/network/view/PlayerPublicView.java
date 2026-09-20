package net.methanium.veiled.network.view;

import java.util.UUID;

import net.methanium.veiled.game.meeting.HandState;

public record PlayerPublicView(
    UUID id,
    String name,
    boolean alive,
    HandState handState,
    int seatIndex
) {}