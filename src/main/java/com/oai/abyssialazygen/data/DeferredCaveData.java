package com.oai.abyssialazygen.data;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Persistent per-dimension progress for Abyssia's deferred vertical cave slices. */
public final class DeferredCaveData extends SavedData {
    public static final String DATA_NAME = "abyssialazygen_vertical_caves_v2";
    public static final Factory<DeferredCaveData> FACTORY =
            new Factory<>(DeferredCaveData::new, DeferredCaveData::load);

    private final Map<Long, ChunkProgress> chunks = new LinkedHashMap<>();
    private final Set<UUID> armedPlayers = new LinkedHashSet<>();

    public static DeferredCaveData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public static DeferredCaveData load(CompoundTag tag, HolderLookup.Provider registries) {
        DeferredCaveData data = new DeferredCaveData();
        ListTag chunkList = tag.getList("chunks", Tag.TAG_COMPOUND);
        for (int i = 0; i < chunkList.size(); i++) {
            CompoundTag entry = chunkList.getCompound(i);
            long pos = entry.getLong("pos");
            data.chunks.put(pos, new ChunkProgress(
                    entry.getLong("seed"),
                    entry.getInt("next_y"),
                    entry.getLong("retry_after")
            ));
        }

        ListTag players = tag.getList("armed_players", Tag.TAG_STRING);
        for (int i = 0; i < players.size(); i++) {
            try {
                data.armedPlayers.add(UUID.fromString(players.getString(i)));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed legacy entries rather than preventing the world from loading.
            }
        }
        return data;
    }

    public boolean addChunkIfAbsent(long packedPos, long seed, int firstTopY) {
        if (chunks.containsKey(packedPos)) return false;
        chunks.put(packedPos, new ChunkProgress(seed, firstTopY, 0L));
        setDirty();
        return true;
    }

    public Map<Long, ChunkProgress> snapshot() {
        return new LinkedHashMap<>(chunks);
    }

    public void setNextY(long packedPos, int nextY) {
        ChunkProgress old = chunks.get(packedPos);
        if (old == null || old.nextY() == nextY) return;
        chunks.put(packedPos, new ChunkProgress(old.seed(), nextY, old.retryAfter()));
        setDirty();
    }


    public void removeChunk(long packedPos) {
        if (chunks.remove(packedPos) != null) setDirty();
    }

    public void setRetryAfter(long packedPos, long retryAfter) {
        ChunkProgress old = chunks.get(packedPos);
        if (old == null) return;
        chunks.put(packedPos, new ChunkProgress(old.seed(), old.nextY(), retryAfter));
        setDirty();
    }

    public boolean isArmed(UUID player) {
        return armedPlayers.contains(player);
    }

    public void arm(UUID player) {
        if (armedPlayers.add(player)) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag chunkList = new ListTag();
        for (Map.Entry<Long, ChunkProgress> mapEntry : chunks.entrySet()) {
            CompoundTag entry = new CompoundTag();
            entry.putLong("pos", mapEntry.getKey());
            entry.putLong("seed", mapEntry.getValue().seed());
            entry.putInt("next_y", mapEntry.getValue().nextY());
            entry.putLong("retry_after", mapEntry.getValue().retryAfter());
            chunkList.add(entry);
        }
        tag.put("chunks", chunkList);

        ListTag players = new ListTag();
        for (UUID uuid : armedPlayers) players.add(StringTag.valueOf(uuid.toString()));
        tag.put("armed_players", players);
        return tag;
    }

    public record ChunkProgress(long seed, int nextY, long retryAfter) {}
}
