package net.methanium.veiled.client.screen;
import net.methanium.veiled.client.screen.book.workspace.LetterPaperRenderer;
import net.methanium.veiled.client.screen.book.workspace.LetterPatch;

import net.methanium.veiled.client.screen.widgets.PaperGeometryCache;
import net.methanium.veiled.client.screen.widgets.TileCrop;
import net.methanium.veiled.client.screen.widgets.UiRect;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class PaperGeometryCacheTest {
    private record Patch(LetterPatch texture, int x, int y, int turns, int width, int height) {}
    private static PaperGeometryCache<Patch> cache(int capacity) {
        return new PaperGeometryCache<>(capacity, key -> {
            var patches = new ArrayList<Patch>();
            LetterPaperRenderer.patches(new UiRect(0, 0, key.width(), key.height()), key.seed(), key.closeCorner(), key.rotateFill(),
                (texture, x, y, turns, width, height) -> patches.add(new Patch(texture, x, y, turns, width, height)));
            return patches;
        });
    }
    @Test void cachedGeometryMatchesGeneratorIncludingPartialEdges() {
        var cache=cache(2);
        for(int width:new int[]{32,47,128})for(int height:new int[]{32,59,192})
            for(boolean close:new boolean[]{false,true})for(boolean rotate:new boolean[]{false,true}) {
                var key=new PaperGeometryCache.Key(width,height,417,close,rotate);
                var expected=new ArrayList<Patch>();
                LetterPaperRenderer.patches(new UiRect(0,0,width,height),417,close,rotate,
                    (texture,x,y,turns,w,h) -> expected.add(new Patch(texture,x,y,turns,w,h)));
                var actual=cache.geometry(key);
                assertEquals(expected,actual);
                assertSame(actual,cache.geometry(key));
            }
    }
    @Test void leastRecentlyUsedGeometryIsEvicted() {
        var cache=cache(1);
        var first=new PaperGeometryCache.Key(47,59,1,true,true);
        var old=cache.geometry(first);
        cache.geometry(new PaperGeometryCache.Key(48,59,1,true,true));
        assertEquals(old,cache.geometry(first));
        assertNotSame(old,cache.geometry(first));
    }
    @Test void rotatedCropMapsBackToTheVisibleRectangle() {
        for(int turns=0;turns<4;turns++)for(int width=1;width<=16;width++)for(int height=1;height<=16;height++) {
            var crop=TileCrop.rotated(16,width,height,turns);
            for(int x=0;x<16;x++)for(int y=0;y<16;y++) {
                int rx=switch(turns){case 1 -> 15-y;case 2 -> 15-x;case 3 -> y;default -> x;};
                int ry=switch(turns){case 1 -> x;case 2 -> 15-y;case 3 -> 15-x;default -> y;};
                assertEquals(rx<width && ry<height,x>=crop.x() && x<crop.x()+crop.width() && y>=crop.y() && y<crop.y()+crop.height());
            }
        }
    }
}
