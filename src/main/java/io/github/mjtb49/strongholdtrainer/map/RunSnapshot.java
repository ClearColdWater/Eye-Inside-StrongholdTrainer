package io.github.mjtb49.strongholdtrainer.map;

import net.minecraft.block.BlockState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.structure.StructureStart;
import net.minecraft.util.Clearable;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.WorldChunk;

import java.util.*;

/** One run, server thread only. Snapshot each piece/column intersection when
 * first loaded. Do not force distant chunks to generate on entering the stairs. */
public final class RunSnapshot {
    private record Region(int x, int z, BlockBox bounds) {}
    private final ServerWorld world;
    private final List<Region> pending = new ArrayList<>();
    private final Map<Region, BlockState[]> states = new LinkedHashMap<>();
    private final Map<BlockPos, CompoundTag> tags = new HashMap<>();

    public RunSnapshot(ServerWorld world, StructureStart<?> start) {
        this.world = world;
        for (var piece : start.getChildren()) {
            var b = piece.getBoundingBox();
            for (int x=b.minX>>4; x<=b.maxX>>4; x++) {
                for (int z=b.minZ>>4; z<=b.maxZ>>4; z++) {
                    int left = Math.max(x*16, b.minX), right = Math.min(x*16+15, b.maxX);
                    int top = Math.max(z*16, b.minZ), bottom = Math.min(z*16+15, b.maxZ);
                    if (left <= right && top <= bottom)
                        pending.add(new Region(x,z,new BlockBox(left,b.minY,top,right,b.maxY,bottom)));
                }
            }
        }
    }

    private static Iterable<BlockPos> blocks(BlockBox b) {
        return BlockPos.iterate(b.minX,b.minY,b.minZ,b.maxX,b.maxY,b.maxZ);
    }

    public void capture() {
        pending.removeIf(r -> {
            if (!world.isChunkLoaded(r.x,r.z)) return false;
            WorldChunk chunk = world.getChunk(r.x,r.z);
            var b = r.bounds;
            BlockState[] copy = new BlockState[(b.maxX-b.minX+1)*(b.maxY-b.minY+1)*(b.maxZ-b.minZ+1)];
            int index = 0;
            for (var pos : blocks(b)) copy[index++] = chunk.getBlockState(pos);
            states.put(r,copy);
            for (var pos : chunk.getBlockEntityPositions()) {
                if (!b.contains(pos)) continue;
                var entity = chunk.getBlockEntity(pos);
                if (entity != null) tags.put(pos.toImmutable(),entity.toTag(new CompoundTag()));
            }
            return true;
        });
    }

    public void restore(ServerWorld target) {
        if (target != world) return;
        states.forEach((region,copy) -> {
            var chunk = world.getChunk(region.x,region.z);
            int index = 0;
            for (var pos : blocks(region.bounds)) {
                BlockState original = copy[index++];
                if (chunk.getBlockState(pos) == original) continue;
                var at = pos.toImmutable();
                Clearable.clear(world.getBlockEntity(at));
                // Notify clients and suppress neighbor shape updates during bulk restore.
                world.setBlockState(at,original,2 | 16 | 32);
            }
        });
        tags.forEach((pos,tag) -> {
            var entity = world.getBlockEntity(pos);
            if (entity == null) return;
            BlockState state = world.getBlockState(pos);
            entity.fromTag(state,tag.copy());
            entity.markDirty();
            world.updateListeners(pos,state,state,2);
        });
    }
}
