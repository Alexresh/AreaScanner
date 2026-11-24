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
            "budget", "nbt", "chunks", "packets", "deltaPos", "pendingNbt", "maxSelectedBlock", "maxRange", "maxWhitelistLength"
    };


    private static final Map<String, Integer> DEFAULTS = Map.of(
            "budget", 3,
            "nbt", 20,
            "chunks", 20,
            "packets", 20,
            "deltaPos", 1024,
            "pendingNbt", 192,
            "maxSelectedBlock", 10000,
            "maxRange", 1000,
            "maxWhitelistLength", 8192
    );

    // Ограничения: min, max
    public static final Map<String, int[]> BOUNDS = Map.of(
            "budget", new int[]{1, 50},
            "nbt", new int[]{1, 1024},
            "chunks", new int[]{1, 1024},
            "packets", new int[]{1, 1024},
            "deltaPos", new int[]{1, 8192},
            "pendingNbt", new int[]{1, 1024},
            "maxSelectedBlock", new int[]{1, Integer.MAX_VALUE},
            "maxRange", new int[]{1, Integer.MAX_VALUE},
            "maxWhitelistLength", new int[]{1, 32767} //max readUtf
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
