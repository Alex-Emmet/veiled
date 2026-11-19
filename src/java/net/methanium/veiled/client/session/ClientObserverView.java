package net.methanium.veiled.client.session;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.methanium.veiled.server.audience.ObserverMode;

public record ClientObserverView(PublicMatchView match, ObserverMode mode) {}
