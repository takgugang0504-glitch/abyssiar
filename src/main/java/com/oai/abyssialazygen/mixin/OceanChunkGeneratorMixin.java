package com.oai.abyssialazygen.mixin;

import com.abyssia.Config;
import com.abyssia.worldgen.OceanChunkGenerator;
import com.abyssia.worldgen.cave.CaveGenerator;
import com.abyssia.worldgen.cave.CaveNetwork;
import com.abyssia.worldgen.terrain.VanillaTerrainFallback;
import com.oai.abyssialazygen.data.DeferredCaveScheduler;
import com.oai.abyssialazygen.worldgen.GenerationSlice;
import com.oai.abyssialazygen.worldgen.WorldgenContext;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = OceanChunkGenerator.class, remap = false)
public abstract class OceanChunkGeneratorMixin {
    @Inject(method = "applyCarvers", at = @At("HEAD"), remap = false)
    private void abyssialazygen$beginContext(
            WorldGenRegion region,
            long seed,
            RandomState randomState,
            BiomeManager biomeManager,
            StructureManager structureManager,
            ChunkAccess chunk,
            GenerationStep.Carving step,
            CallbackInfo ci
    ) {
        WorldgenContext.exit();
        WorldgenContext.enter(region.getLevel(), seed);
    }

    @Inject(method = "applyCarvers", at = @At("RETURN"), remap = false)
    private void abyssialazygen$endContext(
            WorldGenRegion region,
            long seed,
            RandomState randomState,
            BiomeManager biomeManager,
            StructureManager structureManager,
            ChunkAccess chunk,
            GenerationStep.Carving step,
            CallbackInfo ci
    ) {
        WorldgenContext.exit();
    }

    /** Run the upper-world part now; queue everything below Abyssia’s -64..-59 bedrock band. */
    @Redirect(
            method = "applyCarvers",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/abyssia/worldgen/cave/CaveGenerator;generate(Lcom/abyssia/worldgen/cave/CaveNetwork;Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
                    remap = false
            ),
            remap = false,
            require = 1
    )
    private static void abyssialazygen$splitInitialCaves(CaveNetwork network, ChunkAccess chunk) {
        WorldgenContext.Context context = WorldgenContext.current();
        if (context == null || !Config.CAVES_ENABLED.get()) {
            CaveGenerator.generate(network, chunk);
            return;
        }

        int transitionY = DeferredCaveScheduler.BEDROCK_BOTTOM_Y;
        int worldTop = chunk.getMaxBuildHeight();

        // The range helper exposes an 8-block overlap. Offset the requested lower edge so
        // its expanded minimum is exactly the underside of the bedrock band: no deep cave
        // work is accidentally performed while the player is still at the surface.
        GenerationSlice.run(transitionY + GenerationSlice.EDGE_OVERLAP, worldTop,
                () -> CaveGenerator.generate(network, chunk));

        if (context.level().getMinBuildHeight() < transitionY) {
            DeferredCaveScheduler.enqueue(context.level(), chunk.getPos(), context.seed(), transitionY);
        }
    }

    /** Apply Abyssia's optional vanilla-block replacement only to the upper range at worldgen. */
    @Redirect(
            method = "applyCarvers",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/abyssia/worldgen/terrain/VanillaTerrainFallback;apply(Lnet/minecraft/world/level/chunk/ChunkAccess;)V",
                    remap = false
            ),
            remap = false,
            require = 1
    )
    private static void abyssialazygen$upperFallbackOnly(ChunkAccess chunk) {
        WorldgenContext.Context context = WorldgenContext.current();
        if (context == null || !Config.CAVES_ENABLED.get()) {
            VanillaTerrainFallback.apply(chunk);
            return;
        }
        GenerationSlice.run(
                DeferredCaveScheduler.BEDROCK_BOTTOM_Y + GenerationSlice.EDGE_OVERLAP,
                chunk.getMaxBuildHeight(),
                () -> VanillaTerrainFallback.apply(chunk)
        );
    }
}
