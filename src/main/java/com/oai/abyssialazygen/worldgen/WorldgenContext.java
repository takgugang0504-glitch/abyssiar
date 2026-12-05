package com.oai.abyssialazygen.worldgen;

import net.minecraft.server.level.ServerLevel;

/** Context passed from Abyssia's asynchronous worldgen call to the redirect. */
public final class WorldgenContext {
    private static final ThreadLocal<Context> CURRENT = new ThreadLocal<>();

    private WorldgenContext() {}

    public static void enter(ServerLevel level, long seed) {
        CURRENT.set(new Context(level, seed));
    }

    public static void exit() {
        CURRENT.remove();
    }

    public static Context current() {
        return CURRENT.get();
    }

    public record Context(ServerLevel level, long seed) {}
}
