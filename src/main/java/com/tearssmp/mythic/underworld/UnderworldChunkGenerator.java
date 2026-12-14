package com.tearssmp.mythic.underworld;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Random;

/**
 * Generates an atmospheric Unstable-style Abyssal Underworld around the central sanctuary:
 * floating blackstone & deepslate ruin islands, crying obsidian monoliths, and basalt spires
 * suspended over the dark void, with a guaranteed safe fixed spawn point on the Arrival Courtyard.
 */
public final class UnderworldChunkGenerator extends ChunkGenerator {

    @Override
    public @Nullable Location getFixedSpawnLocation(@NotNull World world, @NotNull Random random) {
        return new Location(world, 0.5, 66.0, 42.5, 180f, 0f);
    }

    @Override
    public void generateNoise(@NotNull WorldInfo worldInfo, @NotNull Random random, int chunkX, int chunkZ, @NotNull ChunkGenerator.ChunkData chunkData) {
        // Reserve central sanctuary chunks cleanly for the Sealed Forge Temple & Arrival Fortress
        if (Math.abs(chunkX) <= 4 && Math.abs(chunkZ) <= 4) {
            return;
        }

        int roll = random.nextInt(16);

        if (roll == 0) {
            int cx = 8;
            int cz = 8;
            int topY = 54 + random.nextInt(24);
            int maxR = 4 + random.nextInt(3);

            for (int dy = 0; dy <= 7; dy++) {
                int r = Math.max(1, maxR - (dy * maxR) / 7);
                int y = topY - dy;
                if (y <= worldInfo.getMinHeight() + 2) continue;
                for (int dx = -r; dx <= r; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        int d2 = dx * dx + dz * dz;
                        if (d2 <= r * r + random.nextInt(2)) {
                            Material mat;
                            if (dy == 0) {
                                mat = (random.nextInt(6) == 0) ? Material.CRACKED_POLISHED_BLACKSTONE_BRICKS
                                        : (random.nextInt(3) == 0 ? Material.DEEPSLATE_TILES : Material.POLISHED_BLACKSTONE_BRICKS);
                            } else if (dy == 1 && random.nextInt(8) == 0) {
                                mat = Material.CRYING_OBSIDIAN;
                            } else {
                                mat = (random.nextInt(3) == 0) ? Material.COBBLED_DEEPSLATE : Material.BLACKSTONE;
                            }
                            chunkData.setBlock(cx + dx, y, cz + dz, mat);
                        }
                    }
                }
            }

            int pillarH = 4 + random.nextInt(5);
            for (int py = 1; py <= pillarH; py++) {
                chunkData.setBlock(cx + 2, topY + py, cz - 2, py == pillarH ? Material.SOUL_LANTERN : Material.OBSIDIAN);
            }
            if (random.nextBoolean()) {
                chunkData.setBlock(cx - 2, topY + 1, cz + 2, Material.SOUL_SOIL);
                chunkData.setBlock(cx - 2, topY + 2, cz + 2, Material.SOUL_FIRE);
            }
            return;
        }

        if (roll == 1 || roll == 2) {
            int cx = 4 + random.nextInt(8);
            int cz = 4 + random.nextInt(8);
            int baseY = 26 + random.nextInt(34);
            int height = 22 + random.nextInt(34);
            int radius = 1 + random.nextInt(2);

            for (int y = baseY; y < baseY + height && y < worldInfo.getMaxHeight() - 6; y++) {
                int taper = (y > baseY + height - 6) ? Math.max(0, radius - 1) : radius;
                for (int dx = -taper; dx <= taper; dx++) {
                    for (int dz = -taper; dz <= taper; dz++) {
                        if (dx * dx + dz * dz <= taper * taper) {
                            Material mat = (random.nextInt(7) == 0) ? Material.CRYING_OBSIDIAN
                                    : (random.nextInt(4) == 0 ? Material.OBSIDIAN
                                    : (random.nextInt(2) == 0 ? Material.BLACKSTONE : Material.BASALT));
                            chunkData.setBlock(cx + dx, y, cz + dz, mat);
                        }
                    }
                }
            }
        }
    }
}
