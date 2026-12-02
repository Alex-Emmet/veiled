package net.methanium.veiled.server.observer;

import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;

public interface PublicSnapshotSource {
    PublicMatchView samplePublic();
}
