package com.oai.abyssialazygen.worldgen;

/**
 * Thread-local vertical window used only while invoking Abyssia's own cave pipeline.
 * Bounds are [minY, maxY). A small overlap is exposed through the network mixins so
 * Abyssia's internal edge margins do not leave ungenerated seams between slices.
 */
public final class GenerationSlice {
    public static final int EDGE_OVERLAP = 8;
    private static final ThreadLocal<Range> CURRENT = new ThreadLocal<>();

    private GenerationSlice() {}

    public static Range current() {
        return CURRENT.get();
    }

    public static void run(int minY, int maxY, Runnable task) {
        Range previous = CURRENT.get();
        CURRENT.set(new Range(minY, maxY));
        try {
            task.run();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    public record Range(int minY, int maxY) {
        public int expandedMinY() { return minY - EDGE_OVERLAP; }
        public int expandedMaxY() { return maxY + EDGE_OVERLAP; }
    }
}
