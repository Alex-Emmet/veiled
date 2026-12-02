package net.methanium.veiled.client.panorama;

import java.util.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.methanium.veiled.block.VeiledBlocks;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Chunk-local bitsets replace baked marker cubes, so capture can omit them without world edits. */
public final class RoomBorderMarkers {
    private static final int VISIBLE_RADIUS=64,FRAME_MARKERS=8192;
    private static ClientLevel level;
    private static final Map<net.minecraft.world.level.ChunkPos,BitSet> chunks=new HashMap<>();
    private RoomBorderMarkers() {}
    public static void clear(){level=null;chunks.clear();}
    public static void register(){
        ClientChunkEvents.CHUNK_LOAD.register(RoomBorderMarkers::loaded);
        ClientChunkEvents.CHUNK_UNLOAD.register((world,chunk) -> {if(world==level)chunks.remove(chunk.getPos());});
    }
    private static void loaded(ClientLevel world,LevelChunk chunk){
        if(level!=world){level=world;chunks.clear();}
        var bits=new BitSet();var sections=chunk.getSections();
        for(int section=0;section<sections.length;section++){
            var current=sections[section];if(!current.getStates().maybeHas(state -> state.is(VeiledBlocks.ROOM_BORDER)))continue;
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)if(current.getBlockState(x,y,z).is(VeiledBlocks.ROOM_BORDER))bits.set(((section*16+y)*16+z)*16+x);
        }
        if(!bits.isEmpty())chunks.put(chunk.getPos(),bits);
    }
    public static void changed(ClientLevel world,BlockPos pos,BlockState state){
        if(level!=world)return;var chunk=new net.minecraft.world.level.ChunkPos(pos.getX()>>4,pos.getZ()>>4);
        var bits=chunks.get(chunk);boolean marker=state.is(VeiledBlocks.ROOM_BORDER);
        if(bits==null){if(!marker)return;bits=new BitSet();chunks.put(chunk,bits);}
        int index=(((pos.getY()-world.getMinY())*16+(pos.getZ()&15))*16+(pos.getX()&15));
        if(index>=0)bits.set(index,marker);if(bits.isEmpty())chunks.remove(chunk);
    }
    public static List<BlockPos> visible(Vec3 camera){
        if(level!=net.minecraft.client.Minecraft.getInstance().level)return List.of();
        var result=new ArrayList<BlockPos>();
        for(var entry:chunks.entrySet()){
            var chunk=entry.getKey();
            if(Math.abs(chunk.getMiddleBlockX()-camera.x())>VISIBLE_RADIUS+16 || Math.abs(chunk.getMiddleBlockZ()-camera.z())>VISIBLE_RADIUS+16)continue;
            for(int bit=entry.getValue().nextSetBit(0);bit>=0;bit=entry.getValue().nextSetBit(bit+1)){
                var pos=new BlockPos(chunk.getMinBlockX()+(bit&15),level.getMinY()+(bit>>8),chunk.getMinBlockZ()+((bit>>4)&15));
                if(pos.distToCenterSqr(camera)<VISIBLE_RADIUS*VISIBLE_RADIUS)result.add(pos);
                if(result.size()>=FRAME_MARKERS)return result;
            }
        }return result;
    }
}
