package com.oai.abyssialazygen;

import com.oai.abyssialazygen.data.DeferredCaveScheduler;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod(AbyssiaLazyGen.MOD_ID)
public final class AbyssiaLazyGen {
    public static final String MOD_ID = "abyssialazygen";

    public AbyssiaLazyGen(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
    }

    private void onServerTick(ServerTickEvent.Post event) {
        DeferredCaveScheduler.tick(event.getServer());
    }
}
