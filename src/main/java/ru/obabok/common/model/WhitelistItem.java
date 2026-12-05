package ru.obabok.common.model;


import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.stream.Collectors;

public class WhitelistItem {
    public String block;
    public String waterlogged;
    public String blastResistance;
    public String pistonBehavior;
    public String lightLevel;
    public String biome;

    public ArrayList<Neighbor> neighbors;

    public WhitelistItem(@Nullable String _block, @Nullable String _waterlogged, @Nullable String _blastResistance, @Nullable String _pistonBehavior, @Nullable String _lightLevel, @Nullable String _biome){
        if(_block != null){
            this.block = _block;
        }
        if(_waterlogged != null){
            this.waterlogged = _waterlogged;
        }
        if(_blastResistance != null){
            this.blastResistance = _blastResistance;
        }
        if(_pistonBehavior != null){
            this.pistonBehavior = _pistonBehavior;
        }
        if(_lightLevel != null){
            this.lightLevel = _lightLevel;
        }
        if(_biome != null){
            this.biome = _biome;
        }
    }

    public WhitelistItem setNeighbor(Direction direction, WhitelistItem item) throws IllegalStateException{
        if(neighbors == null) neighbors = new ArrayList<>(6);
        for (int i = 0; i < neighbors.size(); i++) {
            if(neighbors.get(i).direction() == direction){
                neighbors.set(i, new Neighbor(direction, item));
                return this;
            }
        }
        if(neighbors.size() >= 6) throw new IllegalStateException("Can add maximum 6 neighbor");
        neighbors.add(new Neighbor(direction, item));
        return this;
    }

    public void removeNeighbor(Direction direction) {
        if(neighbors == null) return;

        int index = -1;
        for (int i = 0; i < neighbors.size(); i++) {
            if(neighbors.get(i).direction() == direction){
                index = i;
            }
        }
        if(index != -1) neighbors.remove(index);

        if(neighbors.isEmpty()) neighbors = null;
    }

    @Override
    public String toString() {
        String nl = System.lineSeparator();

        StringJoiner joiner = new StringJoiner(
                "," + nl + "  ",
                "{" + nl + "  ",
                nl + "}"
        ).setEmptyValue("{}");

        if (block != null) {
            joiner.add("block: " + block);
        }

        if (waterlogged != null) {
            joiner.add("waterlogged: " + waterlogged);
        }

        if (pistonBehavior != null) {
            joiner.add("pistonBehavior: " + pistonBehavior);
        }

        if (blastResistance != null) {
            joiner.add("blastResistance: " + blastResistance);
        }

        if (lightLevel != null) {
            joiner.add("lightLevel: " + lightLevel);
        }

        if (biome != null) {
            joiner.add("biome: " + biome);
        }

        if (hasNeighbors()) {
            String neighborsText = neighbors.stream()
                    .map(Neighbor::toString)
                    .collect(Collectors.joining(
                            "," + nl + "    ",
                            "[" + nl + "    ",
                            nl + "  ]"
                    ));

            joiner.add("neighbors: " + neighborsText);
        }

        return joiner.toString();
    }

    public boolean hasNeighbors(){
        return neighbors != null && !neighbors.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        WhitelistItem that = (WhitelistItem) o;
        return Objects.equals(block, that.block) &&
                Objects.equals(waterlogged, that.waterlogged) &&
                Objects.equals(blastResistance, that.blastResistance) &&
                Objects.equals(pistonBehavior, that.pistonBehavior) &&
                Objects.equals(neighbors, that.neighbors);
    }

    @Override
    public int hashCode() {
        Object normalizedNeighbors = (neighbors == null || neighbors.isEmpty())
                ? null
                : neighbors;

        return Objects.hash(
                block,
                waterlogged,
                blastResistance,
                pistonBehavior,
                normalizedNeighbors
        );
    }

    public record Neighbor(Direction direction, WhitelistItem item){    }
}
