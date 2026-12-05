package ru.obabok.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import ru.obabok.common.References;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public final class ServerScanConfig {

    private static final Path CONFIG_PATH = FabricLoader.getInstance()
            .getConfigDir()
            .resolve("AreaScanner/server_config.json");

    public static final Map<String, Integer> VALUES = new HashMap<>();

    public static final String[] KEYS = {
            "budget",
            "nbt",
            "chunks",
            "packets",
            "deltaPos",
            "pendingNbt",
            "maxSelectedBlock",
            "maxRange",
            "maxWhitelistLength",
            "maxAreasPerScan",
            "maxScansPerPlayer",
            "maxScansTotal"
    };

    private static final Map<String, Integer> DEFAULTS = Map.ofEntries(
            Map.entry("budget", 3),
            Map.entry("nbt", 20),
            Map.entry("chunks", 20),
            Map.entry("packets", 20),
            Map.entry("deltaPos", 1024),
            Map.entry("pendingNbt", 192),
            Map.entry("maxSelectedBlock", 10000),
            Map.entry("maxRange", 1000),
            Map.entry("maxWhitelistLength", 8192),
            Map.entry("maxAreasPerScan", 100),
            Map.entry("maxScansPerPlayer", 2),
            Map.entry("maxScansTotal", 10)
    );

    // Ограничения: min, max
    public static final Map<String, int[]> BOUNDS = Map.ofEntries(
            Map.entry("budget", new int[]{1, 50}),
            Map.entry("nbt", new int[]{1, 1024}),
            Map.entry("chunks", new int[]{1, 1024}),
            Map.entry("packets", new int[]{1, 1024}),
            Map.entry("deltaPos", new int[]{1, 8192}),
            Map.entry("pendingNbt", new int[]{1, 1024}),
            Map.entry("maxSelectedBlock", new int[]{1, Integer.MAX_VALUE}),
            Map.entry("maxRange", new int[]{1, Integer.MAX_VALUE}),
            Map.entry("maxWhitelistLength", new int[]{1, 32767}),
            Map.entry("maxAreasPerScan", new int[]{1, 1024}),
            Map.entry("maxScansPerPlayer", new int[]{1, 128}),
            Map.entry("maxScansTotal", new int[]{1, 256})
    );

    static {
        resetToDefaults();
    }

    private ServerScanConfig() {}

    public static void resetToDefaults() {
        VALUES.clear();
        VALUES.putAll(DEFAULTS);
    }

    public static int getBudgetMs() {
        return VALUES.get("budget");
    }

    public static int getMaxNbtReadsPerTick() {
        return VALUES.get("nbt");
    }

    public static int getMaxPacketsPerTick() {
        return VALUES.get("packets");
    }

    public static int getMaxDeltaPositionsPerPacket() {
        return VALUES.get("deltaPos");
    }

    public static int getMaxPendingNbt() {
        return VALUES.get("pendingNbt");
    }

    public static int getMaxSelectedBlocks(){
        return VALUES.get("maxSelectedBlock");
    }

    public static int getMaxRange(){
        return VALUES.get("maxRange");
    }

    public static int getMaxWhitelistLength(){
        return VALUES.get("maxWhitelistLength");
    }

    public static int getMaxAreasPerScan(){
        return VALUES.get("maxAreasPerScan");
    }

    public static int getMaxScansPerPlayer(){
        return VALUES.get("maxScansPerPlayer");
    }

    public static int getMaxScansTotal(){
        return VALUES.get("maxScansTotal");
    }

    public static void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) {
                save();
                return;
            }
            String json = Files.readString(CONFIG_PATH);
            Gson gson = new Gson();
            Type type = new TypeToken<Map<String, Integer>>(){}.getType();
            Map<String, Integer> loaded = gson.fromJson(json, type);
            if (loaded != null) {
                for (String key : KEYS) {
                    if (loaded.containsKey(key)) {
                        int val = clamp(loaded.get(key), BOUNDS.get(key)[0], BOUNDS.get(key)[1]);
                        VALUES.put(key, val);
                    }
                }
            }
            //References.LOGGER.info("ServerScanConfig loaded");
        } catch (Exception e) {
            References.LOGGER.error("Failed to load config", e);
            resetToDefaults();
        }
    }

    public static void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            Files.writeString(CONFIG_PATH, gson.toJson(VALUES));
            References.LOGGER.info("ServerScanConfig saved");
        } catch (IOException e) {
            References.LOGGER.error("Failed to save config", e);
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
