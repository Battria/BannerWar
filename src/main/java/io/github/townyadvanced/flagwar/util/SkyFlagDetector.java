package io.github.townyadvanced.flagwar.util;

import org.bukkit.World;
import org.bukkit.block.Block;

/** Detects a broad, continuous drop below a flag's placement. */
public final class SkyFlagDetector {
    private static final int RADIUS = 8;
    private static final int DIAMETER = RADIUS * 2 + 1;
    private static final int DEPTH = 32;
    private static final int GAP_HEIGHT = 11;
    private static final int MIN_GAP_COLUMNS = 109; // At least 55% of the 197 columns in the circle.
    private static final int SUPPORT_RADIUS = 2;

    private SkyFlagDetector() {}

    public static boolean hasSubstantialGap(Block flagBase) {
        World world = flagBase.getWorld();
        int baseX = flagBase.getX();
        int baseY = flagBase.getY();
        int baseZ = flagBase.getZ();
        int depth = Math.min(DEPTH, baseY - world.getMinHeight());
        if (depth < GAP_HEIGHT) return false;

        int maxChunkX = (baseX + RADIUS) >> 4;
        int maxChunkZ = (baseZ + RADIUS) >> 4;
        for (int chunkX = (baseX - RADIUS) >> 4; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = (baseZ - RADIUS) >> 4; chunkZ <= maxChunkZ; chunkZ++) {
                if (!world.isChunkLoaded(chunkX, chunkZ)) return false;
            }
        }

        int[] air = new int[DIAMETER * DIAMETER];
        for (int z = -RADIUS; z <= RADIUS; z++) {
            for (int x = -RADIUS; x <= RADIUS; x++) {
                if (x * x + z * z > RADIUS * RADIUS) continue;
                int column = (z + RADIUS) * DIAMETER + x + RADIUS;
                for (int layer = 0; layer < depth; layer++) {
                    if (world.getBlockAt(baseX + x, baseY - layer - 1, baseZ + z).getType().isAir()) {
                        air[column] |= 1 << layer;
                    }
                }
            }
        }
        return hasSubstantialGap(air, depth);
    }

    static boolean hasSubstantialGap(int[] air, int depth) {
        boolean[] open = new boolean[air.length];
        int[] queue = new int[air.length];
        // A window can begin below the blocks supporting the flag. Every counted column
        // must be open throughout the same window, so isolated pockets cannot add up.
        for (int top = 0; top <= depth - GAP_HEIGHT; top++) {
            int mask = ((1 << GAP_HEIGHT) - 1) << top;
            int openColumns = 0;
            for (int column = 0; column < air.length; column++) {
                open[column] = (air[column] & mask) == mask;
                if (open[column]) openColumns++;
            }
            if (openColumns < MIN_GAP_COLUMNS) continue;

            for (int z = RADIUS - SUPPORT_RADIUS; z <= RADIUS + SUPPORT_RADIUS; z++) {
                for (int x = RADIUS - SUPPORT_RADIUS; x <= RADIUS + SUPPORT_RADIUS; x++) {
                    int seed = z * DIAMETER + x;
                    if (open[seed] && reachesOpenEdges(seed, open, queue)) return true;
                }
            }
        }
        return false;
    }

    private static boolean reachesOpenEdges(int seed, boolean[] open, int[] queue) {
        int tail = enqueue(seed, open, queue, 0);
        int edges = 0;
        for (int head = 0; head < tail; head++) {
            int column = queue[head];
            int x = column % DIAMETER;
            int z = column / DIAMETER;
            edges |= edgeDirection(x - RADIUS, z - RADIUS);

            if (x > 0) tail = enqueue(column - 1, open, queue, tail);
            if (x < DIAMETER - 1) tail = enqueue(column + 1, open, queue, tail);
            if (z > 0) tail = enqueue(column - DIAMETER, open, queue, tail);
            if (z < DIAMETER - 1) tail = enqueue(column + DIAMETER, open, queue, tail);
        }
        return tail >= MIN_GAP_COLUMNS && Integer.bitCount(edges) >= 3;
    }

    private static int enqueue(int column, boolean[] open, int[] queue, int tail) {
        if (!open[column]) return tail;
        open[column] = false;
        queue[tail] = column;
        return tail + 1;
    }

    private static int edgeDirection(int x, int z) {
        if (x * x + z * z <= (RADIUS - 1) * (RADIUS - 1)) return 0;
        if (Math.abs(x) >= Math.abs(z)) return x > 0 ? 1 : 2;
        return z > 0 ? 4 : 8;
    }
}
