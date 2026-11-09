package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

final class PaperGeometryCache {
    record Key(int width,int height,long seed,boolean closeCorner,boolean rotateFill) {}
    record Patch(LetterPatch texture,int x,int y,int turns,int width,int height) {}
    private final int capacity;
    private final LinkedHashMap<Key,List<Patch>> entries=new LinkedHashMap<>(16,0.75f,true);

    PaperGeometryCache(int capacity) {
        if(capacity<=0)throw new IllegalArgumentException("capacity");
        this.capacity=capacity;
    }
    List<Patch> geometry(Key key) {
        var cached=entries.get(key);
        if(cached!=null)return cached;
        var patches=new ArrayList<Patch>();
        LetterPaperRenderer.patches(new UiRect(0,0,key.width(),key.height()),key.seed(),key.closeCorner(),key.rotateFill(),
            (texture,x,y,turns,width,height) -> patches.add(new Patch(texture,x,y,turns,width,height)));
        var result=List.copyOf(patches);
        entries.put(key,result);
        while(entries.size()>capacity)entries.pollFirstEntry();
        return result;
    }
}
