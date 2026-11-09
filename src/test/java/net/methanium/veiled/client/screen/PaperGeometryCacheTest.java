package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

class PaperGeometryCacheTest {
    @Test void cachedGeometryMatchesGeneratorIncludingPartialEdges() {
        var cache=new PaperGeometryCache(2);
        for(int width:new int[]{32,47,128})for(int height:new int[]{32,59,192})
            for(boolean close:new boolean[]{false,true})for(boolean rotate:new boolean[]{false,true}) {
                var key=new PaperGeometryCache.Key(width,height,417,close,rotate);
                var expected=new ArrayList<PaperGeometryCache.Patch>();
                LetterPaperRenderer.patches(new UiRect(0,0,width,height),417,close,rotate,
                    (texture,x,y,turns,w,h) -> expected.add(new PaperGeometryCache.Patch(texture,x,y,turns,w,h)));
                var actual=cache.geometry(key);
                assertEquals(expected,actual);
                assertSame(actual,cache.geometry(key));
            }
    }
    @Test void leastRecentlyUsedGeometryIsEvicted() {
        var cache=new PaperGeometryCache(1);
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
