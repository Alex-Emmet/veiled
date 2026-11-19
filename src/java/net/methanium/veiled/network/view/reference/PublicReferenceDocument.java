package net.methanium.veiled.network.view.reference;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.Objects;

public record PublicReferenceDocument(ReferenceKey key, long revision, PublicReferenceContent content) {
    public PublicReferenceDocument {
        Objects.requireNonNull(key); Objects.requireNonNull(content);
        if (revision < 0) throw new IllegalArgumentException("Negative document revision");
        if (content.settings() != null && !key.matchId().equals(content.settings().matchId()))
            throw new IllegalArgumentException("Settings scope mismatch");
    }
}
