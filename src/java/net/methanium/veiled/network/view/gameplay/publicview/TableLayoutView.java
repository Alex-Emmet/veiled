package net.methanium.veiled.network.view.gameplay.publicview;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


public record TableLayoutView(int seatCount, int executionSlotCount) {
    public TableLayoutView {
        if (seatCount < 0) throw new IllegalArgumentException("Seat count cannot be negative");
        if (executionSlotCount < 0) throw new IllegalArgumentException("Execution slot count cannot be negative");
    }
}
