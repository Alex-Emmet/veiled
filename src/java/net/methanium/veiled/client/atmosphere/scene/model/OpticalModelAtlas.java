package net.methanium.veiled.client.atmosphere.scene.model;

import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_CAPACITY;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_CUBE_GENERATION_MASK;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_HEADER;
import static net.methanium.veiled.client.atmosphere.RendererContract.SCENE_TERRAIN_WIDTH;

import com.google.common.hash.Hasher;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL45C;

public final class OpticalModelAtlas implements OpticalModelLeases {
    static final int COMPONENTS = 4;
    static final int ROW_SIZE = SCENE_TERRAIN_WIDTH * COMPONENTS;

    private final int[] data = new int[SCENE_CUBE_CAPACITY * ROW_SIZE];
    private final int[] leases = new int[SCENE_CUBE_CAPACITY];
    private final long[] lastUsed = new long[SCENE_CUBE_CAPACITY];
    private final Map<Integer, Map<TextureAtlasSprite, Set<OpticalTextureUse>>> animated = new HashMap<>();
    private final BitSet dirty = new BitSet(SCENE_CUBE_CAPACITY);
    private final int[] overhangs = new int[SCENE_CUBE_CAPACITY];
    private long useCounter;
    private int count;

    int touch(int index) {
        if (index > 0) lastUsed[index - 1] = ++useCounter;
        return index;
    }

    public int cullFaces(int index) {
        return index == 0 ? 0 : data[offset(index - 1, SCENE_TERRAIN_HEADER) + 1] & 63;
    }

    public int tintIndex(int index) {
        return index == 0 ? -1 : data[offset(index - 1, SCENE_TERRAIN_HEADER) + 3];
    }

    public int generation(int index) {
        return index == 0 ? 0 : data[offset(index - 1, SCENE_TERRAIN_HEADER) + 2];
    }

    public int overhangFaces(int index) {
        return index == 0 ? 0 : overhangs[index - 1];
    }

    public boolean hasAnimatedSprite(int index) {
        return animated.containsKey(index);
    }

    public Map<TextureAtlasSprite, Set<OpticalTextureUse>> animatedSprites(int index) {
        return animated.getOrDefault(index, Map.of());
    }

    public boolean isExactCube(int index) {
        return index > 0 && data[offset(index - 1, SCENE_TERRAIN_HEADER)] == 0;
    }

    public void addCoverageEvidence(BitSet resident, Hasher fingerprint) {
        for (int model = resident.nextSetBit(1); model >= 0; model = resident.nextSetBit(model + 1)) {
            int start = (model - 1) * ROW_SIZE;
            for (int index = start; index < start + ROW_SIZE; index++) fingerprint.putInt(data[index]);
        }
    }

    @Override public void pin(int index) { ++leases[index - 1]; }
    @Override public void release(int index) { --leases[index - 1]; }

    public long uploadBytes() {
        return (long) dirty.cardinality() * ROW_SIZE * Integer.BYTES;
    }

    public void upload(int texture) {
        for (int first = dirty.nextSetBit(0); first >= 0;) {
            int end = dirty.nextClearBit(first);
            GL45C.glTextureSubImage2D(texture, 0, 0, first, SCENE_TERRAIN_WIDTH, end - first,
                GL45C.GL_RGBA_INTEGER, GL45C.GL_UNSIGNED_INT,
                Arrays.copyOfRange(data, first * ROW_SIZE, end * ROW_SIZE));
            first = dirty.nextSetBit(end);
        }
        dirty.clear();
    }

    void reset() {
        Arrays.fill(leases, 0);
        animated.clear();
        Arrays.fill(overhangs, 0);
        dirty.clear();
        useCounter = 0;
        count = 0;
    }

    int store(OpticalModelCompiler.Compiled compiled, Map<TextureAtlasSprite, Set<OpticalTextureUse>> sprites,
            IntConsumer onEvict) {
        int previousCount = count;
        int row = freeRow();
        if (row < 0) return 0;
        if (row < previousCount) onEvict.accept(row + 1);

        int header = offset(0, SCENE_TERRAIN_HEADER);
        compiled.row()[header + 2] = (generation(row + 1) + 1) & SCENE_CUBE_GENERATION_MASK;
        System.arraycopy(compiled.row(), 0, data, row * ROW_SIZE, ROW_SIZE);
        if (sprites.isEmpty()) animated.remove(row + 1);
        else animated.put(row + 1, sprites);
        overhangs[row] = compiled.overhangs();
        dirty.set(row);
        lastUsed[row] = ++useCounter;
        return row + 1;
    }

    @Override public boolean rowAvailable() {
        if (count < SCENE_CUBE_CAPACITY) return true;
        for (int row = 0; row < count; ++row) {
            if (leases[row] == 0) return true;
        }
        return false;
    }

    private int freeRow() {
        if (count < SCENE_CUBE_CAPACITY) return count++;
        int oldest = -1;
        for (int row = 0; row < count; ++row) {
            if (leases[row] == 0 && (oldest < 0 || lastUsed[row] < lastUsed[oldest])) oldest = row;
        }
        return oldest;
    }

    static int offset(int row, int texel) {
        return (row * SCENE_TERRAIN_WIDTH + texel) * COMPONENTS;
    }
}
