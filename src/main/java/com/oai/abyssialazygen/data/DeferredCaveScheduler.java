package com.oai.abyssialazygen.data;

import com.abyssia.Config;
import com.abyssia.worldgen.OceanChunkGenerator;
import com.abyssia.worldgen.cave.CaveGenerator;
import com.abyssia.worldgen.cave.CaveNetwork;
import com.abyssia.worldgen.terrain.VanillaTerrainFallback;
import com.mojang.logging.LogUtils;
import com.oai.abyssialazygen.worldgen.GenerationSlice;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.levelgen.RandomState;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;

/**
 * Defers Abyssia's expensive custom cave pass below the bedrock band.
 * Only already-loaded LevelChunks inside the player's effective render distance are touched.
 */
public final class DeferredCaveScheduler {
    /** Bottom edge of Abyssia's bedrock band. The band is generated around Y=-64..-59. */
    public static final int BEDROCK_BOTTOM_Y = -64;
    /** Upper edge used to begin preloading while the player is still above the band. */
    public static final int BEDROCK_TOP_Y = -59;

    private static final Logger LOGGER = LogUtils.getLogger();

    // Player starts preloading when within 20 blocks above the top of the bedrock band.
    private static final int APPROACH_DISTANCE = 20;
    private static final int APPROACH_PRELOAD_DEPTH = 50;

    // Once the player's feet are below the bedrock band, load 200 blocks plus 1:1 descent depth.
    private static final int INITIAL_BELOW_BEDROCK_DEPTH = 200;

    // Chunk sections are 16 blocks tall. The exact target is recalculated every server tick,
    // but the expensive cave pass is applied in these bounded vertical slices.
    private static final int SLICE_HEIGHT = 16;
    private static final int LIGHT_CHECKS_PER_TICK = 1024;
    private static final long RETRY_DELAY_TICKS = 200L;

    private static final ConcurrentMap<ServerLevel, ConcurrentLinkedQueue<PendingChunk>> INCOMING =
            new ConcurrentHashMap<>();
    private static final Map<ServerLevel, RelightJob> RELIGHT_JOBS = new ConcurrentHashMap<>();

    private DeferredCaveScheduler() {}

    /** Called from the asynchronous worldgen thread; does not access SavedData. */
    public static void enqueue(ServerLevel level, ChunkPos pos, long seed, int firstTopY) {
        INCOMING.computeIfAbsent(level, ignored -> new ConcurrentLinkedQueue<>())
                .add(new PendingChunk(pos.toLong(), seed, firstTopY));
    }

    public static void tick(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) tickLevel(level);
        INCOMING.keySet().removeIf(level -> level.getServer() != server);
        RELIGHT_JOBS.keySet().removeIf(level -> level.getServer() != server);
    }

    /** Pure policy helper. Returns Integer.MAX_VALUE when the player is too far away. */
    public static int targetBottomForPlayer(int playerY, int worldMinY) {
        int preloadStartY = BEDROCK_TOP_Y + APPROACH_DISTANCE;
        if (playerY > preloadStartY) return Integer.MAX_VALUE;

        // Above or inside the bedrock band: prepare a 50-block buffer below its lower edge.
        if (playerY >= BEDROCK_BOTTOM_Y) {
            return Math.max(worldMinY, BEDROCK_BOTTOM_Y - APPROACH_PRELOAD_DEPTH);
        }

        // Below the band: base 200 blocks, then extend one extra block per block descended.
        int additionalDepth = BEDROCK_BOTTOM_Y - playerY;
        int target = BEDROCK_BOTTOM_Y - INITIAL_BELOW_BEDROCK_DEPTH - additionalDepth;
        return Math.max(worldMinY, target);
    }

    private static void tickLevel(ServerLevel level) {
        drainIncoming(level);

        RelightJob relightJob = RELIGHT_JOBS.get(level);
        if (relightJob != null) {
            tickRelight(level, relightJob);
            return;
        }

        if (!Config.CAVES_ENABLED.get()) return;
        if (!(level.getChunkSource().getGenerator() instanceof OceanChunkGenerator generator)) return;

        DeferredCaveData data = DeferredCaveData.get(level);
        if (data.snapshot().isEmpty()) return;

        Candidate candidate = findNextCandidate(level, data);
        if (candidate != null) processSlice(level, generator, data, candidate);
    }

    private static void drainIncoming(ServerLevel level) {
        // Keep the queue object in the map: removing an empty queue here can race an async enqueue.
        ConcurrentLinkedQueue<PendingChunk> queue = INCOMING.get(level);
        if (queue == null) return;

        DeferredCaveData data = null;
        PendingChunk pending;
        while ((pending = queue.poll()) != null) {
            if (data == null) data = DeferredCaveData.get(level);
            data.addChunkIfAbsent(pending.packedPos(), pending.seed(), pending.firstTopY());
        }
    }

    private static Candidate findNextCandidate(ServerLevel level, DeferredCaveData data) {
        Candidate best = null;
        Map<Long, DeferredCaveData.ChunkProgress> snapshot = data.snapshot();
        if (snapshot.isEmpty()) return null;

        int serverDistance = Math.max(2, level.getServer().getPlayerList().getViewDistance());

        for (ServerPlayer player : level.players()) {
            int playerY = Mth.floor(player.getY());
            int targetBottom = targetBottomForPlayer(playerY, level.getMinBuildHeight());
            if (targetBottom == Integer.MAX_VALUE) continue;

            // The first approach to the band is persisted. Ascending never deletes progress.
            if (playerY <= BEDROCK_TOP_Y + APPROACH_DISTANCE) data.arm(player.getUUID());
            if (!data.isArmed(player.getUUID())) continue;

            int clientDistance = Math.max(2, player.clientInformation().viewDistance());
            int radius = Math.min(clientDistance, serverDistance);
            ChunkPos playerChunk = player.chunkPosition();

            for (Map.Entry<Long, DeferredCaveData.ChunkProgress> entry : snapshot.entrySet()) {
                long packedPos = entry.getKey();
                DeferredCaveData.ChunkProgress progress = entry.getValue();
                if (progress.nextY() <= targetBottom || level.getGameTime() < progress.retryAfter()) continue;

                ChunkPos pos = new ChunkPos(packedPos);
                int dx = Math.abs(pos.x - playerChunk.x);
                int dz = Math.abs(pos.z - playerChunk.z);
                if (dx > radius || dz > radius) continue;

                // Never force-load: a chunk is eligible only if it is already a LevelChunk.
                LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
                if (chunk == null) continue;

                double distanceSquared = (double) dx * dx + (double) dz * dz;
                Candidate candidate = new Candidate(packedPos, progress, chunk, targetBottom, distanceSquared);
                if (isBetter(candidate, best)) best = candidate;
            }
        }
        return best;
    }

    /** Breadth-first across nearby columns: finish the current 16-block layer before going deeper. */
    private static boolean isBetter(Candidate candidate, Candidate current) {
        if (current == null) return true;
        if (candidate.progress().nextY() != current.progress().nextY()) {
            return candidate.progress().nextY() > current.progress().nextY();
        }
        if (candidate.targetBottom() != current.targetBottom()) {
            return candidate.targetBottom() < current.targetBottom();
        }
        return candidate.distanceSquared() < current.distanceSquared();
    }

    private static boolean processSlice(
            ServerLevel level,
            OceanChunkGenerator generator,
            DeferredCaveData data,
            Candidate candidate
    ) {
        int sliceMax = candidate.progress().nextY();
        int sliceMin = Math.max(candidate.targetBottom(), sliceMax - SLICE_HEIGHT);
        if (sliceMin >= sliceMax) return false;

        GenerationSlice.Range range = new GenerationSlice.Range(sliceMin, sliceMax);
        int captureMin = Math.max(level.getMinBuildHeight(), range.expandedMinY());
        int captureMax = Math.min(level.getMaxBuildHeight(), range.expandedMaxY());
        LevelChunk chunk = candidate.chunk();
        int height = captureMax - captureMin;
        if (height <= 0) {
            advanceOrComplete(level, data, candidate, sliceMin);
            return true;
        }

        BlockState[] before = snapshotBlocks(chunk, captureMin, captureMax);
        try {
            RandomState randomState = level.getChunkSource().randomState();
            CaveNetwork network = generator.caveNetwork(
                    randomState,
                    level.registryAccess(),
                    candidate.progress().seed()
            );

            GenerationSlice.run(sliceMin, sliceMax, () -> {
                CaveGenerator.generate(network, chunk);
                if (!Config.CUSTOM_BLOCKS_ONLY.get()) {
                    VanillaTerrainFallback.apply(chunk);
                }
            });

            List<Long> changed = findChangedBlocks(chunk, captureMin, captureMax, before);
            chunk.setUnsaved(true);
            advanceOrComplete(level, data, candidate, sliceMin);

            LOGGER.debug("Abyssia LazyGen: generated y=[{}, {}) in chunk {} ({} changed blocks)",
                    sliceMin, sliceMax, chunk.getPos(), changed.size());

            if (!changed.isEmpty()) RELIGHT_JOBS.put(level, new RelightJob(chunk, changed));
            return true;
        } catch (Throwable throwable) {
            data.setRetryAfter(candidate.packedPos(), level.getGameTime() + RETRY_DELAY_TICKS);
            LOGGER.error("Abyssia LazyGen failed generating y=[{}, {}) in chunk {}. Retrying later.",
                    sliceMin, sliceMax, chunk.getPos(), throwable);
            return false;
        }
    }

    private static void advanceOrComplete(
            ServerLevel level,
            DeferredCaveData data,
            Candidate candidate,
            int nextY
    ) {
        if (nextY <= level.getMinBuildHeight()) data.removeChunk(candidate.packedPos());
        else data.setNextY(candidate.packedPos(), nextY);
    }

    private static BlockState[] snapshotBlocks(LevelChunk chunk, int minY, int maxY) {
        BlockState[] result = new BlockState[(maxY - minY) * 256];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int index = 0;
        for (int y = minY; y < maxY; y++) {
            for (int z = chunk.getPos().getMinBlockZ(); z <= chunk.getPos().getMaxBlockZ(); z++) {
                for (int x = chunk.getPos().getMinBlockX(); x <= chunk.getPos().getMaxBlockX(); x++) {
                    pos.set(x, y, z);
                    result[index++] = chunk.getBlockState(pos);
                }
            }
        }
        return result;
    }

    private static List<Long> findChangedBlocks(LevelChunk chunk, int minY, int maxY, BlockState[] before) {
        List<Long> changed = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int index = 0;
        for (int y = minY; y < maxY; y++) {
            for (int z = chunk.getPos().getMinBlockZ(); z <= chunk.getPos().getMaxBlockZ(); z++) {
                for (int x = chunk.getPos().getMinBlockX(); x <= chunk.getPos().getMaxBlockX(); x++) {
                    pos.set(x, y, z);
                    if (!before[index].equals(chunk.getBlockState(pos))) changed.add(BlockPos.asLong(x, y, z));
                    index++;
                }
            }
        }
        return changed;
    }

    private static void tickRelight(ServerLevel level, RelightJob job) {
        LevelLightEngine lightEngine = level.getLightEngine();
        int end = Math.min(job.changedPositions().size(), job.cursor() + LIGHT_CHECKS_PER_TICK);
        for (int i = job.cursor(); i < end; i++) {
            lightEngine.checkBlock(BlockPos.of(job.changedPositions().get(i)));
        }
        job.setCursor(end);
        lightEngine.runLightUpdates();

        if (job.cursor() < job.changedPositions().size() || lightEngine.hasLightWork()) return;

        job.chunk().setUnsaved(true);
        ClientboundLevelChunkWithLightPacket packet =
                new ClientboundLevelChunkWithLightPacket(job.chunk(), lightEngine, null, null);
        int serverDistance = Math.max(2, level.getServer().getPlayerList().getViewDistance());
        int cx = job.chunk().getPos().x;
        int cz = job.chunk().getPos().z;
        for (ServerPlayer player : level.players()) {
            int clientDistance = Math.max(2, player.clientInformation().viewDistance());
            int radius = Math.min(clientDistance, serverDistance);
            ChunkPos playerChunk = player.chunkPosition();
            if (Math.abs(cx - playerChunk.x) <= radius && Math.abs(cz - playerChunk.z) <= radius) {
                player.connection.send(packet);
            }
        }
        RELIGHT_JOBS.remove(level);
    }

    private record PendingChunk(long packedPos, long seed, int firstTopY) {}
    private record Candidate(
            long packedPos,
            DeferredCaveData.ChunkProgress progress,
            LevelChunk chunk,
            int targetBottom,
            double distanceSquared
    ) {}

    private static final class RelightJob {
        private final LevelChunk chunk;
        private final List<Long> changedPositions;
        private int cursor;

        private RelightJob(LevelChunk chunk, List<Long> changedPositions) {
            this.chunk = chunk;
            this.changedPositions = changedPositions;
        }

        private LevelChunk chunk() { return chunk; }
        private List<Long> changedPositions() { return changedPositions; }
        private int cursor() { return cursor; }
        private void setCursor(int cursor) { this.cursor = cursor; }
    }
}
