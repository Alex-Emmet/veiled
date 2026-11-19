package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.Arrays;

/** One bounded transfer. Duplicate fragments must agree byte-for-byte. */
public final class NavigationFragmentAssembler {
    private final int length;
    private final byte[][] fragments;
    private int received;
    public NavigationFragmentAssembler(int length, int count) {
        if (length <= 0 || length > NavigationArtifactCodec.MAX_BYTES || count != (length + 16383) / 16384)
            throw new IllegalArgumentException("Invalid transfer bounds");
        this.length = length; fragments = new byte[count][];
    }
    public boolean accept(int index, byte[] bytes) {
        if (index < 0 || index >= fragments.length || bytes.length != Math.min(16384, length - index * 16384))
            throw new IllegalArgumentException("Invalid fragment length or index");
        if (fragments[index] != null) {
            if (!Arrays.equals(fragments[index], bytes)) throw new IllegalArgumentException("Conflicting fragment");
        } else { fragments[index] = bytes.clone(); received++; }
        return received == fragments.length;
    }
    public byte[] finish() {
        if (received != fragments.length) throw new IllegalStateException("Incomplete navigation transfer");
        byte[] result = new byte[length];
        for (int i = 0; i < fragments.length; i++) System.arraycopy(fragments[i], 0, result, i * 16384, fragments[i].length);
        return result;
    }
}
