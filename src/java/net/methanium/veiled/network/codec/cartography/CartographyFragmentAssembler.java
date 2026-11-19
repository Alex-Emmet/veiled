package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.Arrays;
import java.util.BitSet;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.payload.cartography.CartographyManifestPayload;

public final class CartographyFragmentAssembler {
    private final byte[] bytes;
    private final BitSet received = new BitSet();
    private final int fragments;
    private final String hash;

    public CartographyFragmentAssembler(String hash, int length, int fragments) {
        CartographyManifestPayload.validate(hash, length, fragments, 0);
        this.hash = hash; this.fragments = fragments; bytes = new byte[length];
    }

    public boolean accept(int index, byte[] fragment) {
        if (index < 0 || index >= fragments) throw new IllegalArgumentException("Invalid fragment index");
        int offset = index * CartographyLimits.FRAGMENT_BYTES;
        if (fragment.length != Math.min(CartographyLimits.FRAGMENT_BYTES, bytes.length - offset))
            throw new IllegalArgumentException("Invalid fragment length");
        if (received.get(index)) {
            if (!Arrays.equals(bytes, offset, offset + fragment.length, fragment, 0, fragment.length))
                throw new IllegalArgumentException("Conflicting fragment");
        } else {
            System.arraycopy(fragment, 0, bytes, offset, fragment.length); received.set(index);
        }
        return received.cardinality() == fragments;
    }

    public byte[] finish() {
        if (received.cardinality() != fragments || !CartographyCodec.hash(bytes).equals(hash))
            throw new IllegalArgumentException("Cartography hash mismatch");
        return bytes.clone();
    }
}
