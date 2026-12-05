package com.oai.abyssialazygen.mixin;

import com.abyssia.worldgen.cave.CaveNetwork;
import com.oai.abyssialazygen.worldgen.GenerationSlice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = CaveNetwork.class, remap = false)
public abstract class CaveNetworkMixin {
    @Inject(method = "minY", at = @At("RETURN"), cancellable = true, remap = false)
    private void abyssialazygen$limitMinY(CallbackInfoReturnable<Integer> cir) {
        GenerationSlice.Range range = GenerationSlice.current();
        if (range != null) {
            cir.setReturnValue(Math.max(cir.getReturnValue(), range.expandedMinY()));
        }
    }

    @Inject(method = "maxY", at = @At("RETURN"), cancellable = true, remap = false)
    private void abyssialazygen$limitMaxY(CallbackInfoReturnable<Integer> cir) {
        GenerationSlice.Range range = GenerationSlice.current();
        if (range != null) {
            cir.setReturnValue(Math.min(cir.getReturnValue(), range.expandedMaxY()));
        }
    }

    @Inject(method = "carveTopY", at = @At("RETURN"), cancellable = true, remap = false)
    private void abyssialazygen$limitCarveTop(CallbackInfoReturnable<Integer> cir) {
        GenerationSlice.Range range = GenerationSlice.current();
        if (range != null) {
            cir.setReturnValue(Math.min(cir.getReturnValue(), range.expandedMaxY()));
        }
    }
}
