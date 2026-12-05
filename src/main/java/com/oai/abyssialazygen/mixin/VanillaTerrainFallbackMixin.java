package com.oai.abyssialazygen.mixin;

import com.oai.abyssialazygen.worldgen.GenerationSlice;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Arrays;

/** Restrict optional fallback block conversion to the active vertical slice. */
@Mixin(targets = "com.abyssia.worldgen.terrain.VanillaTerrainFallback", remap = false)
public abstract class VanillaTerrainFallbackMixin {
    @Redirect(
            method = "apply",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/chunk/ChunkAccess;getSections()[Lnet/minecraft/world/level/chunk/LevelChunkSection;"
            ),
            require = 1
    )
    private static LevelChunkSection[] abyssialazygen$onlyActiveSections(ChunkAccess chunk) {
        LevelChunkSection[] sections = chunk.getSections();
        GenerationSlice.Range range = GenerationSlice.current();
        if (range == null || sections.length == 0) return sections;

        int firstWorldSection = Math.floorDiv(range.expandedMinY(), 16);
        int lastWorldSectionExclusive = Math.floorDiv(range.expandedMaxY() - 1, 16) + 1;
        int chunkFirstSection = Math.floorDiv(chunk.getMinBuildHeight(), 16);
        int from = Math.max(0, firstWorldSection - chunkFirstSection);
        int to = Math.min(sections.length, lastWorldSectionExclusive - chunkFirstSection);
        if (from >= to) return new LevelChunkSection[0];
        return Arrays.copyOfRange(sections, from, to);
    }
}
