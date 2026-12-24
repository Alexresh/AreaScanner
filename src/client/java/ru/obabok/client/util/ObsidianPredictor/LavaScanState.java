package ru.obabok.client.util.ObsidianPredictor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonIOException;
import net.minecraft.core.BlockBox;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import ru.obabok.client.serializes.BlockBoxSerializer;
import ru.obabok.client.serializes.BlockPosSerializer;
import ru.obabok.client.serializes.ChunkPosSerializer;
import ru.obabok.client.util.WhitelistManager;
import ru.obabok.common.References;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class LavaScanState {
    // Coalesce updates and serialize saves and deletes on the same worker.
    private static final long SAVE_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final ScheduledExecutorService SAVE_EXECUTOR = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ObsidianPredictor-Save-Worker");
        t.setDaemon(true);
        return t;
    });

    private static Runnable pendingUpdate;
    private static ScheduledFuture<?> scheduledUpdate;
    private static long lastUpdate = System.nanoTime() - SAVE_INTERVAL_NANOS;

    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(BlockPos.class, new BlockPosSerializer())
            .registerTypeAdapter(ChunkPos.class, new ChunkPosSerializer())
            .registerTypeAdapter(BlockBox.class, new BlockBoxSerializer())
            .create();

    private static final Path configPath = Path.of(WhitelistManager.stringWhitelistsPath).getParent().resolve("savedLavaScan.json");

    public String dimension;
    public List<LavaMarkerDto> waypoints = new ArrayList<>();
    public Set<BlockPos> predictedObsidian = new HashSet<>();
    // Read older saves with flow data. New saves omit this large, derived set.
    public Set<BlockPos> rememberedFlows;

    public static class LavaMarkerDto {
        public BlockPos pos;
        public LavaMarker.Type type;
        public Set<BlockPos> trackedLava;
        public Set<BlockPos> predictedObsidian;

        public LavaMarkerDto() {}

        public LavaMarkerDto(LavaMarker marker) {
            this.pos = marker.pos;
            this.type = marker.type;
            this.trackedLava = new HashSet<>(marker.trackedLavaBlocks);
            this.predictedObsidian = marker.predictedObsidianBlocks;
        }

        public LavaMarker toMarker() {
            LavaMarker.Type markerType = type != null ? type : LavaMarker.Type.LAVA_WAYPOINT;
            Set<BlockPos> lava = trackedLava != null ? trackedLava : Collections.emptySet();
            Set<BlockPos> obsidian = predictedObsidian != null ? predictedObsidian : Collections.emptySet();
            return new LavaMarker(pos, markerType, lava, obsidian);
        }
    }

    public static boolean hasSavedScan() {
        return Files.exists(configPath);
    }

    public static void save(String dimension, List<LavaMarker> markerList, Set<BlockPos> predictedObsidianSet) {
        queueUpdate(() -> {
            LavaScanState state = new LavaScanState();
            state.dimension = dimension;
            for (LavaMarker marker : markerList) {
                state.waypoints.add(new LavaMarkerDto(marker));
            }
            if (state.waypoints.isEmpty()) {
                deleteSavedScan();
                return;
            }
            state.predictedObsidian = new HashSet<>(predictedObsidianSet);
            write(state);
        });
    }

    private static synchronized void queueUpdate(Runnable update) {
        pendingUpdate = update;
        if (scheduledUpdate == null) {
            long delay = Math.max(0, SAVE_INTERVAL_NANOS - (System.nanoTime() - lastUpdate));
            scheduledUpdate = SAVE_EXECUTOR.schedule(LavaScanState::applyPendingUpdate, delay, TimeUnit.NANOSECONDS);
        }
    }

    private static void applyPendingUpdate() {
        Runnable update;
        synchronized (LavaScanState.class) {
            update = pendingUpdate;
            pendingUpdate = null;
            scheduledUpdate = null;
            lastUpdate = System.nanoTime();
        }
        if (update != null) update.run();
    }

    // Keep the last complete scan file if writing a replacement fails.
    private static void write(LavaScanState state) {
        try {
            Files.createDirectories(configPath.getParent());
            Path temporaryFile = Files.createTempFile(configPath.getParent(), "savedLavaScan-", ".tmp");
            try {
                try (Writer writer = Files.newBufferedWriter(temporaryFile, StandardCharsets.UTF_8)) {
                    GSON.toJson(state, writer);
                }
                try {
                    Files.move(temporaryFile, configPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temporaryFile, configPath, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporaryFile);
            }
        } catch (IOException | JsonIOException e) {
            References.LOGGER.error("Failed to save lava scan", e);
        }
    }

    // Finish the latest pending change when Minecraft closes normally.
    public static void flushPendingUpdate() {
        Future<?> completion;
        synchronized (LavaScanState.class) {
            if (scheduledUpdate != null) scheduledUpdate.cancel(false);
            completion = SAVE_EXECUTOR.submit(LavaScanState::applyPendingUpdate);
        }
        try {
            completion.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            References.LOGGER.error("Failed to finish saving lava scan", e.getCause());
        }
    }

    public static LavaScanState load() {
        if (!Files.exists(configPath)) return null;
        try (Reader reader = Files.newBufferedReader(configPath, StandardCharsets.UTF_8)) {
            return GSON.fromJson(reader, LavaScanState.class);
        } catch (Exception e) {
            References.LOGGER.error("Failed to load lava scan: " + e.getMessage());
            return null;
        }
    }

    public static void delete() {
        queueUpdate(LavaScanState::deleteSavedScan);
    }

    private static void deleteSavedScan() {
        try {
            Files.deleteIfExists(configPath);
        } catch (IOException e) {
            References.LOGGER.error("Failed to delete lava scan", e);
        }
    }
}
