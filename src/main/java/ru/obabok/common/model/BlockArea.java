package ru.obabok.common.model;

import net.minecraft.core.BlockBox;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class BlockArea {
    private List<BlockBox> ranges = new ArrayList<>();
    private List<BlockPos[]> cornerOrder = new ArrayList<>();

    public BlockArea(){}

    public BlockArea(BlockArea area){
        ranges = area.getBoxes();
        cornerOrder = area.cornerOrder;
    }

    public BlockArea(BlockBox box){
        ranges.add(box);
    }

    public BlockArea(BlockPos pos1, BlockPos pos2){
        ranges.add(new BlockBox(pos1, pos2));
    }

    public BlockArea(List<BlockBox> area){
        ranges = new ArrayList<>(area);
    }

    public boolean isEmpty(){
        return ranges.isEmpty();
    }

    public void clearAll(){
        ranges.clear();
        cornerOrder.clear();
    }

    public void setBox(int index, BlockBox box) {
        ranges.set(index, box);
    }

    public void setCorners(int index, BlockPos c1, BlockPos c2) {
        ranges.set(index, new BlockBox(c1, c2));
        while (cornerOrder.size() <= index) cornerOrder.add(null);
        cornerOrder.set(index, new BlockPos[]{c1, c2});
    }

    public BlockPos[] getCornerOrder(int index) {
        return index < cornerOrder.size() ? cornerOrder.get(index) : null;
    }

    public BlockPos[] getCorners(int index) {
        if (index >= ranges.size()) throw new IndexOutOfBoundsException("No region " + index);
        BlockPos[] raw = getCornerOrder(index);
        return raw != null ? raw : new BlockPos[]{ranges.get(index).min(), ranges.get(index).max()};
    }

    public void remove(int index){
        boolean aligned = cornerOrder.size() == ranges.size();
        ranges.remove(index);
        if (aligned) cornerOrder.remove(index);
    }

    public BlockBox getArea(int i){
       return ranges.get(i);
    }

    public int size(){
        return ranges.size();
    }

    public void add(BlockBox box){
        ranges.add(box);
        while (cornerOrder.size() < ranges.size()) cornerOrder.add(null);
        cornerOrder.set(ranges.size() - 1, new BlockPos[]{box.min(), box.max()});
    }

    public List<BlockBox> getBoxes(){
        return ranges;
    }

    public HashSet<ChunkPos> getAffectedChunks() {
        HashSet<ChunkPos> chunks = new HashSet<>(); // LinkedHashSet сохраняет порядок добавления

        for (int i = 0; i < ranges.size(); i++) {
            int startX = ranges.get(i).min().getX() >> 4;
            int startZ = ranges.get(i).min().getZ() >> 4;
            int endX = ranges.get(i).max().getX() >> 4;
            int endZ = ranges.get(i).max().getZ() >> 4;

            for (int cx = startX; cx <= endX; cx++) {
                for (int cz = startZ; cz <= endZ; cz++) {
                    chunks.add(new ChunkPos(cx, cz));
                }
            }
        }
        return chunks;
    }

    public List<BlockBox> getBoxesIntersectingChunk(ChunkPos chunkPos) {
        int chunkMinX = chunkPos.x() << 4;
        int chunkMaxX = chunkMinX + 15;
        int chunkMinZ = chunkPos.z() << 4;
        int chunkMaxZ = chunkMinZ + 15;

        List<BlockBox> result = new ArrayList<>();
        for (int i = 0; i < ranges.size(); i++) {
            boolean intersectsX = ranges.get(i).min().getX() <= chunkMaxX && ranges.get(i).max().getX() >= chunkMinX;
            boolean intersectsZ = ranges.get(i).min().getZ() <= chunkMaxZ && ranges.get(i).max().getZ() >= chunkMinZ;

            if (intersectsX && intersectsZ) {
                result.add(ranges.get(i));
            }
        }
        return result;
    }

    public boolean intersectsChunk(ChunkPos chunkPos) {
        int chunkMinX = chunkPos.x() << 4;
        int chunkMaxX = chunkMinX + 15;
        int chunkMinZ = chunkPos.z() << 4;
        int chunkMaxZ = chunkMinZ + 15;

        for (int i = 0; i < ranges.size(); i++) {
            boolean intersectsX = ranges.get(i).min().getX() <= chunkMaxX && ranges.get(i).max().getX() >= chunkMinX;
            boolean intersectsZ = ranges.get(i).min().getZ() <= chunkMaxZ && ranges.get(i).max().getZ() >= chunkMinZ;
            if (intersectsX && intersectsZ) {
                return true;
            }
        }
        return false;
    }
}
