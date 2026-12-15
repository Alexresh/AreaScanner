package ru.obabok.client.render;


import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import fi.dy.masa.malilib.util.data.Color4f;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.CommonColors;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.joml.*;
import ru.obabok.client.Config;
import ru.obabok.client.Scan;
import ru.obabok.client.gui.screens.ScanTaskScreen;
import ru.obabok.client.models.BlockGroup;
import ru.obabok.client.util.ConnectedBlockFinder;
import ru.obabok.client.util.ObsidianPredictor.AsyncObsidianPredictor;
import ru.obabok.common.model.BlockArea;
import ru.obabok.common.References;

import java.lang.Math;
import java.util.*;
import java.util.Random;


public class RenderUtil {
    public static volatile List<BlockPos> renderBlocksList = List.of();
    public static volatile List<ChunkPos> renderChunksList = List.of();
    private static final Minecraft client = Minecraft.getInstance();

    private static final ByteBufferBuilder allocator = new ByteBufferBuilder(1024 * 1024 * 2); // 2 MB
    private static BufferBuilder buffer;
    private static final int MAX_VERTEX_COUNT = 16_777_215;
    private static int bufferedVertices = 0;
    private static final Vector4f COLOR_MODULATOR = new Vector4f(1f, 1f, 1f, 1f);
    private static final Vector3f MODEL_OFFSET = new Vector3f();
    private static final Matrix4f TEXTURE_MATRIX = new Matrix4f();
    //block groups
    private static List<BlockGroup> cachedGroups = new ArrayList<>();
    private static boolean blockGroupsDirty = true;
    public static long time = 0;

    private static final RenderPipeline BLOCKS_RENDER = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath(References.MOD_ID, "pipeline/box")).withDepthStencilState(Optional.empty())
            .build()
    );
    private static final ByteBufferBuilder sortAllocator = new ByteBufferBuilder(1024 * 1024);


    public static void render(LevelRenderContext context) {
        if(!Config.Generic.MAIN_RENDER.getBooleanValue()) return;
        if(Minecraft.getInstance().gui.hud.isHidden()) return;
        long currentTimeMillis = System.nanoTime();
        BlockArea scanRange = Scan.getArea();
        if(scanRange != null && Config.Generic.AREA_LINES_RENDER.getBooleanValue()){
            for (int i = 0; i < scanRange.size(); i++) {
                if(Minecraft.getInstance().gui.screen() instanceof ScanTaskScreen && i != ScanTaskScreen.selectedBoxIndex){
                    renderAreaOutline(scanRange.getArea(i).min(), scanRange.getArea(i).max(), 1, CommonColors.GRAY, CommonColors.GRAY, CommonColors.GRAY);
                }else{
                    renderAreaOutline(scanRange.getArea(i).min(), scanRange.getArea(i).max(), 1, CommonColors.RED, CommonColors.GREEN, CommonColors.BLUE);
                }
            }
//            if(Config.Generic.AREA_EDGE_RENDER.getBooleanValue()){
//                renderAreaSides(scanRange.min(), scanRange.max(), Config.Generic.AREA_EDGE_COLOR.getColor(), false);
//            }
        }

        boolean hasNormalRender = !renderChunksList.isEmpty() || !renderBlocksList.isEmpty();
        boolean hasLavaRender = AsyncObsidianPredictor.hasRenderableMarkers();

        if(hasNormalRender || hasLavaRender){
            try {

                context.poseStack().pushPose();
                ensureBuffer();
                prepareRenderChunks(context);

                prepareRenderBlocksOptimized(context);
                if(Config.Generic.OBSIDIAN_PREDICTOR.getBooleanValue()){
                    //vibecode warning
                    AsyncObsidianPredictor.render(context);
                    //vibecode warning
                }
                context.poseStack().popPose();
                renderAll(Minecraft.getInstance(), BLOCKS_RENDER, context.poseStack());
            }catch (Exception ignored){
                releaseBuffer();
            }

        }
        time = System.nanoTime() - currentTimeMillis;
    }


    private static void prepareRenderChunks(LevelRenderContext context){
        List<ChunkPos> chunks = renderChunksList;
        if(chunks.isEmpty()) return;
        PoseStack matrices = context.poseStack();
        Vec3 camera = context.levelState().cameraRenderState.pos;


        int chunkColor = Config.Generic.UNLOADED_CHUNK_COLOR.getIntegerValue();
        int maxChunkDist = Config.Generic.UNLOADED_CHUNK_MAX_DISTANCE.getIntegerValue();
        int offset = Config.Generic.UNLOADED_CHUNK_Y_OFFSET.getIntegerValue();
        boolean checkChunkDist = maxChunkDist >= 0;
        int maxDistSq = maxChunkDist * maxChunkDist;

        for (int i = 0; i < chunks.size(); i++) {
            ChunkPos pos = chunks.get(i);
            double centerX = (pos.x() << 4) + 8.5;
            double centerZ = (pos.z() << 4) + 8.5;

            double relx = centerX - camera.x;
            double relz = centerZ - camera.z;
            if (checkChunkDist) {
                double distSq = relx * relx + relz * relz;
                if (distSq > maxDistSq) {
                    continue;
                }
            }
            filledPlane(matrices.last().pose(), pos.x() << 4, pos.z() << 4, (pos.x() << 4) + 16, (pos.z() << 4) + 16, camera.y + offset, camera, chunkColor);
        }
    }

    private static void prepareRenderBlocksOptimized(LevelRenderContext context) {
        List<BlockPos> blocks = renderBlocksList;
        if(blocks.isEmpty()) return;

        PoseStack matrices = context.poseStack();
        Vec3 camera = context.levelState().cameraRenderState.pos;
        Quaternionf orientation = context.levelState().cameraRenderState.orientation;

        Vec3 lookDirection = getLookDirection(orientation);

        int maxDistance = Config.Generic.SELECTED_BLOCKS_MAX_DISTANCE.getIntegerValue();
        boolean checkDistance = maxDistance != -1;
        int color =  Config.Generic.SELECTED_BLOCKS_COLOR.getIntegerValue();

        if(Config.Generic.AREA_EDGE_RENDER.getBooleanValue()){
            BlockArea area = Scan.getArea();
            for (int i = 0; i < area.size(); i++) {
                if((camera.x <= area.getArea(i).min().getX() || camera.x >= area.getArea(i).max().getX() + 1) ||
                        (camera.y <= area.getArea(i).min().getY() || camera.y >= area.getArea(i).max().getY() + 1) ||
                        (camera.z <= area.getArea(i).min().getZ() || camera.z >= area.getArea(i).max().getZ() + 1)) {
                    newRenderFilledBox(matrices.last().pose(),
                            area.getArea(i).min().getX(),
                            area.getArea(i).min().getY(),
                            area.getArea(i).min().getZ(),
                            area.getArea(i).max().getX() + 1,
                            area.getArea(i).max().getY() + 1,
                            area.getArea(i).max().getZ() + 1,
                            camera,
                            Config.Generic.AREA_EDGE_COLOR.getIntegerValue());
                }
            }

        }
        if(Config.Generic.GROUP_RENDER.getBooleanValue()){
            if(blockGroupsDirty){
                blockGroupsDirty = false;
                cachedGroups = ConnectedBlockFinder.findGroups(blocks);
            }
            for (int i = 0; i < cachedGroups.size(); i ++) {
                double relX = cachedGroups.get(i).centerX + 0.5 - camera.x;
                double relZ = cachedGroups.get(i).centerZ + 0.5 - camera.z;

                double distXZ = Math.sqrt(relX * relX + relZ * relZ);

                if (distXZ < (double) Config.Generic.LOD2_HORIZON.getIntegerValue()) {
                    buildGroupMesh(matrices.last().pose(), cachedGroups.get(i), camera, color);
                } else if (!Config.Generic.LOD2_HUD.getBooleanValue() && (maxDistance < 0 || distXZ < maxDistance)) {
                    addBillboardLOD(matrices.last().pose(), cachedGroups.get(i).centerX, camera.y, cachedGroups.get(i).centerZ, camera, color, 2, 5);
                }
            }
        }else{
            for (BlockPos pos : blocks) {
                double relX = pos.getX() + 0.5 - camera.x;
                double relY = pos.getY() + 0.5 - camera.y;
                double relZ = pos.getZ() + 0.5 - camera.z;

                double distXZ = Math.sqrt(relX * relX + relZ * relZ);
                double distance = Math.sqrt(relX * relX + relY * relY + relZ * relZ);

                if (checkDistance && distXZ > maxDistance) {
                    continue;
                }
                double dot = (relX * lookDirection.x + relY * lookDirection.y + relZ * lookDirection.z) / distance;
                if (dot < -0.2) {
                    continue;
                }

                //LOD
                if (distXZ < (double) Config.Generic.LOD1.getIntegerValue()) {
                    newRenderFilledBox(matrices.last().pose(), pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1, camera, color);
                } else if (distXZ < Config.Generic.LOD2.getIntegerValue()) {
                    addMediumDetailCube(matrices.last().pose(), pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1, camera, color);
                } else if (distXZ < Config.Generic.LOD2_HORIZON.getIntegerValue()) {
                    addBillboardLOD(matrices.last().pose(), pos.getX(), pos.getY(), pos.getZ(), camera, color, 1, 1);
                } else if (!Config.Generic.LOD2_HUD.getBooleanValue() && (maxDistance < 0 || distXZ < maxDistance)) {
                    addBillboardLOD(matrices.last().pose(), pos.getX(), camera.y, pos.getZ(), camera, color, 2, 5);
                }
            }
        }
    }

    public static Vec3 getLookDirection(Quaternionf orientation) {
        org.joml.Vector3f forward = new org.joml.Vector3f(0, 0, -1);
        orientation.transform(forward);
        return new Vec3(forward.x, forward.y, forward.z);
    }

    private static void addMediumDetailCube(Matrix4fc matrix, double x1, double y1, double z1, double x2, double y2, double z2, Vec3 camera, int color) {
        float rx1 = (float)(x1 - camera.x);
        float ry1 = (float)(y1 - camera.y);
        float rz1 = (float)(z1 - camera.z);
        float rx2 = (float)(x2 - camera.x);
        float ry2 = (float)(y2 - camera.y);
        float rz2 = (float)(z2 - camera.z);

        putVertex(matrix, rx1, ry1, rz1, color);
        putVertex(matrix, rx2, ry1, rz2, color);
        putVertex(matrix, rx2, ry2, rz2, color);
        putVertex(matrix, rx1, ry2, rz1, color);
        putVertex(matrix, rx2, ry1, rz1, color);
        putVertex(matrix, rx1, ry1, rz2, color);
        putVertex(matrix, rx1, ry2, rz2, color);
        putVertex(matrix, rx2, ry2, rz1, color);

    }

    public static void buildGroupMesh(Matrix4fc positionMatrix, BlockGroup group, Vec3 camera, int color) {
        for (BlockPos pos : group.blocks) {
            int x = pos.getX();
            int y = pos.getY();
            int z = pos.getZ();

            boolean drawUp    = !group.blocks.contains(pos.above());
            boolean drawDown  = !group.blocks.contains(pos.below());
            boolean drawNorth = !group.blocks.contains(pos.north());
            boolean drawSouth = !group.blocks.contains(pos.south());
            boolean drawEast  = !group.blocks.contains(pos.east());
            boolean drawWest  = !group.blocks.contains(pos.west());

            addBoxFaces(positionMatrix, x, y, z, camera, color, drawUp, drawDown, drawNorth, drawSouth, drawEast, drawWest);
        }
    }

    private static void addBoxFaces(Matrix4fc positionMatrix, int x, int y, int z, Vec3 camera, int color, boolean up, boolean down, boolean north, boolean south, boolean east, boolean west) {

        if(up){
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y + 1 - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y + 1 - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y + 1 - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y + 1 - camera.y), (float)(z - camera.z), color);
        }

        if(down){
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y - camera.y), (float)(z + 1 - camera.z), color);
        }

        if(north){
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y + 1 - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y + 1 - camera.y), (float)(z - camera.z), color);
        }

        if(south){
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y + 1 - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y + 1 - camera.y), (float)(z + 1 - camera.z), color);
        }

        if(west){
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y + 1 - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x - camera.x), (float)(y + 1 - camera.y), (float)(z - camera.z), color);
        }

        if(east){
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y - camera.y), (float)(z + 1 - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y + 1 - camera.y), (float)(z - camera.z), color);
            putVertex(positionMatrix, (float)(x + 1 - camera.x), (float)(y + 1 - camera.y), (float)(z + 1 - camera.z), color);
        }

    }


    private static void addBillboardLOD(Matrix4fc viewMatrix, double blockX, double blockY, double blockZ, Vec3 camera, int color, float width, float height) {
        float cx = (float)(blockX + 0.5 - camera.x);
        float cy = (float)(blockY + 0.5 - camera.y);
        float cz = (float)(blockZ + 0.5 - camera.z);

        double lenSq = cx*cx + cy*cy + cz*cz;
        if (lenSq == 0) return;

        double invLen = 1.0 / Math.sqrt(lenSq);
        double nx = cx * invLen;
        double ny = cy * invLen;
        double nz = cz * invLen;

        double rightX = nz;
        double rightY = 0;
        double rightZ = -nx;

        double rLenSq = rightX*rightX + rightZ*rightZ;
        if (rLenSq < 1e-6) {
            rightX = 1; rightY = 0; rightZ = 0;
        } else {
            double invRLen = 1.0 / Math.sqrt(rLenSq);
            rightX *= invRLen;
            rightZ *= invRLen;
        }

        double upX = rightY * nz - rightZ * ny;
        double upY = rightZ * nx - rightX * nz;
        double upZ = rightX * ny - rightY * nx;

        float halfW = width * 0.5f;
        float halfH = height * 0.5f;


        float rW = (float)(rightX * halfW);
        float rH_up = (float)(upX * halfH);
        putVertex(viewMatrix, cx - rW - rH_up, cy - (float)(rightY * halfW) - (float)(upY * halfH), cz - (float)(rightZ * halfW) - (float)(upZ * halfH), color);
        putVertex(viewMatrix, cx + rW - rH_up, cy + (float)(rightY * halfW) - (float)(upY * halfH), cz + (float)(rightZ * halfW) - (float)(upZ * halfH), color);
        putVertex(viewMatrix, cx + rW + rH_up, cy + (float)(rightY * halfW) + (float)(upY * halfH), cz + (float)(rightZ * halfW) + (float)(upZ * halfH), color);
        putVertex(viewMatrix, cx - rW + rH_up, cy - (float)(rightY * halfW) + (float)(upY * halfH), cz - (float)(rightZ * halfW) + (float)(upZ * halfH), color);

    }

    private static void newRenderFilledBox(Matrix4fc positionMatrix, double x1, double y1, double z1, double x2, double y2, double z2, Vec3 camera, int color) {

        //up
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y2 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y2 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y2 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y2 - camera.y), (float)(z1 - camera.z), color);

        //down
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y1 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y1 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y1 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y1 - camera.y), (float)(z2 - camera.z), color);

        //north
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y1 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y1 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y2 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y2 - camera.y), (float)(z1 - camera.z), color);

        //south
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y1 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y1 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y2 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y2 - camera.y), (float)(z2 - camera.z), color);

        //west
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y1 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y1 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y2 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y2 - camera.y), (float)(z1 - camera.z), color);

        //east
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y1 - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y1 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y2 - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y2 - camera.y), (float)(z2 - camera.z), color);
    }

    private static void filledPlane(Matrix4fc positionMatrix, double x1, double z1, double x2, double z2, double y, Vec3 camera, int color){
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y - camera.y), (float)(z2 - camera.z), color);
        putVertex(positionMatrix, (float)(x2 - camera.x), (float)(y - camera.y), (float)(z1 - camera.z), color);
        putVertex(positionMatrix, (float)(x1 - camera.x), (float)(y - camera.y), (float)(z1 - camera.z), color);
    }

    private static void renderAreaOutline(BlockPos min, BlockPos max, int i, int color1, int color2, int color3) {
        double minX = min.getX();
        double minY = min.getY();
        double minZ = min.getZ();
        double maxX = max.getX() + 1.0;
        double maxY = max.getY() + 1.0;
        double maxZ = max.getZ() + 1.0;

        Vec3 v000 = new Vec3(minX, minY, minZ);
        Vec3 v100 = new Vec3(maxX, minY, minZ);
        Vec3 v001 = new Vec3(minX, minY, maxZ);
        Vec3 v101 = new Vec3(maxX, minY, maxZ);
        Vec3 v010 = new Vec3(minX, maxY, minZ);
        Vec3 v110 = new Vec3(maxX, maxY, minZ);
        Vec3 v011 = new Vec3(minX, maxY, maxZ);
        Vec3 v111 = new Vec3(maxX, maxY, maxZ);

        // x
        Gizmos.line(v000, v100, color1, i).setAlwaysOnTop();
        Gizmos.line(v001, v101, color1, i).setAlwaysOnTop();
        Gizmos.line(v010, v110, color1, i).setAlwaysOnTop();
        Gizmos.line(v011, v111, color1, i).setAlwaysOnTop();

        //y
        Gizmos.line(v000, v010, color2, i).setAlwaysOnTop();
        Gizmos.line(v100, v110, color2, i).setAlwaysOnTop();
        Gizmos.line(v001, v011, color2, i).setAlwaysOnTop();
        Gizmos.line(v101, v111, color2, i).setAlwaysOnTop();

        //z
        Gizmos.line(v000, v001, color3, i).setAlwaysOnTop();
        Gizmos.line(v100, v101, color3, i).setAlwaysOnTop();
        Gizmos.line(v010, v011, color3, i).setAlwaysOnTop();
        Gizmos.line(v110, v111, color3, i).setAlwaysOnTop();
    }


    private static void putVertex(Matrix4fc matrix, float x, float y, float z, int color) {
        if (bufferedVertices >= MAX_VERTEX_COUNT) flushSegment();
        buffer.addVertex(matrix, x, y, z).setColor(color);
        bufferedVertices++;
    }

    private static void ensureBuffer() {
        if (buffer == null) {
            buffer = new BufferBuilder(allocator, BLOCKS_RENDER.getPrimitiveTopology(), BLOCKS_RENDER.getVertexFormatBinding(0));
        }
    }

    private static void flushSegment() {
        if (buffer != null) {
            renderAll(Minecraft.getInstance(), BLOCKS_RENDER, null);
        }
        ensureBuffer();
        bufferedVertices = 0;
    }

    private static void releaseBuffer() {
        buffer = null;
        bufferedVertices = 0;
    }

    public static void renderAll(Minecraft client, RenderPipeline pipeline, PoseStack matrices) {
        if (buffer == null) return;

        MeshData builtBuffer;
        try {
            builtBuffer = buffer.buildOrThrow();
        } catch (IllegalStateException e) {
            releaseBuffer();
            return;
        }

        if (builtBuffer.drawState().vertexCount() == 0) {
            builtBuffer.close();
            releaseBuffer();
            return;
        }

        GpuBuffer vertexBuffer = RenderSystem.getDevice().createBuffer(
                () -> "mod_vertex_buffer",
                GpuBuffer.USAGE_VERTEX,
                builtBuffer.vertexBuffer()
        );

        draw(client, pipeline, builtBuffer, vertexBuffer, matrices);

        builtBuffer.close();
        releaseBuffer();
    }

    private static void draw(Minecraft client, RenderPipeline pipeline, MeshData builtBuffer, GpuBuffer vertexBuffer, PoseStack matrices) {
        MeshData.DrawState drawParameters = builtBuffer.drawState();

        GpuBuffer indices;
        IndexType indexType;

        MeshData.SortState sortState = builtBuffer.sortQuads(sortAllocator, RenderSystem.getProjectionType().vertexSorting());

        if (sortState != null) {
            indices = RenderSystem.getDevice().createBuffer(
                    () -> "mod_index_buffer",
                    GpuBuffer.USAGE_INDEX,
                    builtBuffer.indexBuffer()
            );
            indexType = drawParameters.indexType();
        } else {
            RenderSystem.AutoStorageIndexBuffer shapeIndexBuffer = RenderSystem.getSequentialBuffer(PrimitiveTopology.TRIANGLES);
            indices = shapeIndexBuffer.getBuffer(drawParameters.indexCount());
            indexType = shapeIndexBuffer.type();
        }

        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(
                        RenderSystem.getModelViewMatrixCopy(),
                        COLOR_MODULATOR,
                        MODEL_OFFSET,
                        TEXTURE_MATRIX
        );
        RenderTarget mainTarget = client.gameRenderer.mainRenderTarget();
        GpuTextureView colorTexture = mainTarget.getColorTextureView();
        assert colorTexture != null;

        try (RenderPass renderPass = RenderSystem.getDevice()
                .createCommandEncoder()
                .createRenderPass(
                        () -> References.MOD_ID  + " render pipeline",
                        colorTexture,
                        Optional.empty(),
                        mainTarget.getDepthTextureView(),
                        OptionalDouble.empty()
                )) {

            renderPass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            RenderSystem.bindDefaultUniforms(renderPass);
            renderPass.setUniform("DynamicTransforms", transforms);

            renderPass.setVertexBuffer(0, vertexBuffer.slice());
            renderPass.setIndexBuffer(indices, indexType);

            renderPass.drawIndexed(drawParameters.indexCount(), 1, 0, 0, 0);
        }

        vertexBuffer.close();
        if (sortState != null) {
            indices.close();
        }

    }

    public static void lookRandomSelectedBlock(){
        if(client.player == null || renderBlocksList.isEmpty()) return;
        List<BlockPos> blocks = renderBlocksList;
        Random random = new Random();
        BlockPos pos = blocks.get(random.nextInt(blocks.size()));
        client.player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(pos.getX(), pos.getY(), pos.getZ()));
    }
    public static void clearRender(){
        renderBlocksList = List.of();
        renderChunksList = List.of();
    }

    public static void onDataUpdated() {
        blockGroupsDirty = true;
    }


    public static void updateAll(Set<BlockPos> blocks, Set<ChunkPos> chunks){
        if(Config.Generic.MAIN_RENDER.getBooleanValue()){
            renderBlocksList = List.copyOf(blocks);
            renderChunksList = List.copyOf(chunks);
        }
    }

    /*public static void addAllRenderBlocks(HashSet<BlockPos> blocks) {
        if(Config.Generic.MAIN_RENDER.getBooleanValue()) renderBlocksList.addAll(blocks);
    }
    public static void addAllRenderChunks(HashSet<ChunkPos> chunkPos) {
        if(Config.Generic.MAIN_RENDER.getBooleanValue()) renderChunksList.addAll(chunkPos);
    }*/


    //VIBECODE (dragons there)
    public static void renderWaypointWithLOD(Matrix4fc matrix, BlockPos pos, Vec3 camera, Vec3 lookDirection, Color4f color) {
        double relX = pos.getX() + 0.5 - camera.x;
        double relY = pos.getY() + 0.5 - camera.y;
        double relZ = pos.getZ() + 0.5 - camera.z;

        double distXZ = Math.sqrt(relX * relX + relZ * relZ);
        double distance = Math.sqrt(relX * relX + relY * relY + relZ * relZ);

        // Frustum check: don't cull if in front horizontally or in front 3D
        if (distance > 0.1) {
            double dot3D = (relX * lookDirection.x + relY * lookDirection.y + relZ * lookDirection.z) / distance;
            double dotHoriz = (relX * lookDirection.x + relZ * lookDirection.z) / Math.max(0.001, distXZ);
            if (dot3D < -0.35 && dotHoriz < -0.35) {
                return;
            }
        }

        int lod1 = Config.Generic.LOD1.getIntegerValue();
        int lod2 = Config.Generic.LOD2.getIntegerValue();
        int lodHorizon = Config.Generic.LOD2_HORIZON.getIntegerValue();

        if (distXZ < lod1) {
            // Close: full 3D filled box
            newRenderFilledBox(matrix, pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1, camera, color.getIntValue());
        } else if (distXZ < lod2) {
            // Medium: 3D filled box
            newRenderFilledBox(matrix, pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1, camera, color.getIntValue());
        } else if (distXZ < lodHorizon) {
            // Horizon: billboard at actual block + horizon beacon
            addBillboardLOD(matrix, pos.getX(), pos.getY(), pos.getZ(), camera, color.getIntValue(), 2.0f, 2.0f);
            addBillboardLOD(matrix, pos.getX(), camera.y, pos.getZ(), camera, color.getIntValue(), 1.5f, 4.0f);
        } else {
            // Distant (> lodHorizon): prominent beacon pillar on horizon + billboard at block
            addBillboardLOD(matrix, pos.getX(), camera.y, pos.getZ(), camera, color.getIntValue(), 2.5f, 8.0f);
            addBillboardLOD(matrix, pos.getX(), pos.getY(), pos.getZ(), camera, color.getIntValue(), 3.0f, 3.0f);
        }
    }
}
