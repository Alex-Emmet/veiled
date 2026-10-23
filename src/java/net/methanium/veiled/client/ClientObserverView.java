package net.methanium.veiled.client;

import net.methanium.veiled.network.view.PublicMatchView;
import net.methanium.veiled.server.audience.ObserverMode;

public record ClientObserverView(PublicMatchView match, ObserverMode mode) {}
