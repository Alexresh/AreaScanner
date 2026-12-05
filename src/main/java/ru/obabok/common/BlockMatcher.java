package ru.obabok.common;


import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import ru.obabok.common.model.Whitelist;
import ru.obabok.common.model.WhitelistException;
import ru.obabok.common.model.WhitelistItem;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static net.minecraft.world.level.block.piston.PistonBaseBlock.EXTENDED;

public class BlockMatcher {
    public static final List<String> COMPARISON_OPERATORS = List.of("=", "≠", ">", "<", "≥", "≤");
    public static final List<String> EQUALS_OPERATORS = List.of("=", "≠");

    public enum PistonBehavior {
        NORMAL,
        IMMOVABLE,
        DESTROY
    }
    private record Parsed(String operator, String value) {}

    public static boolean matches(Whitelist whitelist, BlockState blockState, Level world, BlockPos pos) throws WhitelistException {
        if (whitelist == null || whitelist.whitelist == null) return false;
        for (int i = 0; i < whitelist.whitelist.size(); i++) {
            WhitelistItem item = whitelist.whitelist.get(i);
            if(item == null) throw new WhitelistException("Whitelist item is null");
            if (matchesItem(whitelist.whitelist.get(i), blockState, world, pos)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesItem(WhitelistItem item, BlockState state, Level world, BlockPos pos) throws WhitelistException {
        return matchesBlock(item.block, state)
                && matchesWaterlogged(item.waterlogged, state)
                && matchesBlastResistance(item.blastResistance, state)
                && matchesPistonBehavior(item.pistonBehavior, state, world, pos)
                && matchesLightLever(item.lightLevel, world, pos)
                && matchesBiome(item.biome, world, pos);
    }

    private static boolean matchesBlock(String raw, BlockState state) throws WhitelistException {
        if (raw == null) return true;
        Parsed cond = parseCondition(raw, EQUALS_OPERATORS, true);
        if (cond == null || cond.value().isEmpty()) {
            throw new WhitelistException("Invalid block format: " + raw);
        }
        try {
            ResourceLocation id = ResourceLocation.parse(cond.value());
            Optional<Block> expected = BuiltInRegistries.BLOCK.getOptional(id);
            if (expected.isEmpty()) {
                throw new WhitelistException("Unknown block id: " + id);
            }
            boolean equal = expected.get() == state.getBlock();
            return switch (cond.operator()) {
                case "=" -> equal;
                case "≠" -> !equal;
                default -> false;
            };
        } catch (Exception e) {
            throw new WhitelistException("Invalid block id: " + cond.value());
        }
    }
    private static boolean matchesWaterlogged(String raw, BlockState state) throws WhitelistException {
        if (raw == null) return true;
        String input = raw.trim();
        if (!input.equalsIgnoreCase("true") && !input.equalsIgnoreCase("false")) {
            throw new WhitelistException("Invalid waterlogged value (expected true/false): " + raw);
        }
        if (!state.hasProperty(BlockStateProperties.WATERLOGGED)) {
            return false;
        }
        return Boolean.parseBoolean(input) == state.getValue(BlockStateProperties.WATERLOGGED);
    }

    private static boolean matchesBlastResistance(String raw, BlockState state) throws WhitelistException {
        if (raw == null) return true;
        Parsed cond = parseCondition(raw, COMPARISON_OPERATORS, false);
        if (cond == null || cond.value().isEmpty() || !isParsableToFloat(cond.value())) {
            throw new WhitelistException("Invalid blastResistance format: " + raw);
        }
        float threshold = Float.parseFloat(cond.value());
        if (!Float.isFinite(threshold)) {
            throw new WhitelistException("Non-finite blastResistance: " + raw);
        }
        Optional<Float> resistance = getBlastResistance(state, state.getFluidState());
        return resistance.filter(aFloat -> compareFloats(aFloat, threshold, cond.operator())).isPresent();
    }

    private static boolean matchesPistonBehavior(String raw, BlockState state, Level world, BlockPos pos) throws WhitelistException {
        if (raw == null) return true;
        Parsed cond = parseCondition(raw, EQUALS_OPERATORS, false);
        if (cond == null || cond.value().isEmpty()) {
            throw new WhitelistException("Invalid pistonBehavior format: " + raw);
        }
        PistonBehavior expected;
        try {
            expected = PistonBehavior.valueOf(cond.value().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new WhitelistException("Unknown pistonBehavior: " + cond.value());
        }
        PistonBehavior actual = getPistonBehavior(state, world, pos);
        return switch (cond.operator()) {
            case "=" -> expected == actual;
            case "≠" -> expected != actual;
            default -> false;
        };
    }

    private static boolean matchesLightLever(String raw, Level world, BlockPos pos) throws WhitelistException {
        if (raw == null) return true;
        Parsed cond = parseCondition(raw, COMPARISON_OPERATORS, false);
        if (cond == null || cond.value().isEmpty() || !isParsableToInt(cond.value())) {
            throw new WhitelistException("Invalid light level format: " + raw);
        }
        int threshold = Integer.parseInt(cond.value());
        int lightLevel = getLightLevel(world, pos);
        return compareInts(lightLevel, threshold, cond.operator());
    }

    private static boolean matchesBiome(String raw, Level world, BlockPos pos) throws WhitelistException {
        if (raw == null) return true;

        Parsed cond = parseCondition(raw, EQUALS_OPERATORS, true);
        if (cond == null || cond.value().isEmpty()) {
            throw new WhitelistException("Invalid biome format: " + raw);
        }

        ResourceLocation expectedId;
        try {
            expectedId = ResourceLocation.parse(cond.value());
        } catch (Exception e) {
            throw new WhitelistException("Invalid biome: " + cond.value());
        }

        Optional<ResourceLocation> actualIdOpt = world.getBiome(pos).unwrapKey().map(ResourceKey::location);

        if (actualIdOpt.isEmpty()) {
            return false;
        }

        boolean isEqual = actualIdOpt.get().equals(expectedId);

        return switch (cond.operator()) {
            case "=" -> isEqual;
            case "≠" -> !isEqual;
            default -> false;
        };
    }

    private static Parsed parseCondition(String raw, List<String> operators, boolean legacyEqualsFallback) {
        String input = raw.trim();
        for (String op : operators) {
            if (input.startsWith(op)) {
                return new Parsed(op, input.substring(op.length()).trim());
            }
        }
        return legacyEqualsFallback ? new Parsed("=", input) : null;
    }

    private static boolean compareFloats(float actual, float threshold, String operator) {
        return switch (operator) {
            case "=" -> actual == threshold;
            case "≠" -> actual != threshold;
            case ">" -> actual > threshold;
            case "<" -> actual < threshold;
            case "≥" -> actual >= threshold;
            case "≤" -> actual <= threshold;
            default -> false;
        };
    }

    private static boolean compareInts(int actual, int threshold, String operator) {
        return switch (operator) {
            case "=" -> actual == threshold;
            case "≠" -> actual != threshold;
            case ">" -> actual > threshold;
            case "<" -> actual < threshold;
            case "≥" -> actual >= threshold;
            case "≤" -> actual <= threshold;
            default -> false;
        };
    }

    public static int getLightLevel(Level level, BlockPos pos) {
        return level.getBrightness(LightLayer.BLOCK, pos);
    }

    public static Optional<Float> getBlastResistance(BlockState blockState, FluidState fluidState) {
        return blockState.isAir() && fluidState.isEmpty()
                ? Optional.empty()
                : Optional.of(Math.max(blockState.getBlock().getExplosionResistance(), fluidState.getExplosionResistance()));
    }

    public static PistonBehavior getPistonBehavior(BlockState state, Level world, BlockPos pos) {
        if (state.isAir()) {
            return PistonBehavior.NORMAL;
        } else if (!state.is(Blocks.OBSIDIAN)
                && !state.is(Blocks.CRYING_OBSIDIAN)
                && !state.is(Blocks.RESPAWN_ANCHOR)
                && !state.is(Blocks.REINFORCED_DEEPSLATE)) {

            if (!state.is(Blocks.PISTON) && !state.is(Blocks.STICKY_PISTON)) {
                if (state.getDestroySpeed(world, pos) == -1.0F) {
                    return PistonBehavior.IMMOVABLE;
                }

                switch (state.getPistonPushReaction()) {
                    case BLOCK -> {
                        return PistonBehavior.IMMOVABLE;
                    }
                    case DESTROY -> {
                        return PistonBehavior.DESTROY;
                    }
                    case PUSH_ONLY -> {
                        return PistonBehavior.NORMAL;
                    }
                }
            } else if (state.getValue(EXTENDED)) {
                return PistonBehavior.IMMOVABLE;
            }

            return (state.hasBlockEntity() ? PistonBehavior.IMMOVABLE : PistonBehavior.NORMAL);

        } else {
            return PistonBehavior.IMMOVABLE;
        }
    }

    private static boolean isParsableToInt(String str) {
        if (str == null || str.isEmpty()) return false;
        try {
            Integer.parseInt(str);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isParsableToFloat(String str) {
        if (str == null || str.isEmpty()) return false;
        try {
            Float.parseFloat(str);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
