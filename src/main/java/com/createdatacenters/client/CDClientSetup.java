package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.registry.CDBlockEntities;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = CreateDatacenters.MOD_ID, value = Dist.CLIENT)
public final class CDClientSetup {
    private CDClientSetup() {}

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(CDBlockEntities.SERVER.get(), ServerBlockRenderer::new);
        event.registerBlockEntityRenderer(CDBlockEntities.PC.get(), PcBlockRenderer::new);
        event.registerBlockEntityRenderer(CDBlockEntities.SERVER_RACK.get(), ServerRackRenderer::new);
        event.registerBlockEntityRenderer(CDBlockEntities.ROUTER.get(), CableBlockRenderer::new);
        event.registerBlockEntityRenderer(CDBlockEntities.CABLE_RENDER.get(), CableBlockRenderer::new);
        event.registerBlockEntityRenderer(CDBlockEntities.POWER_PANEL.get(), PowerPanelRenderer::new);
        event.registerBlockEntityRenderer(CDBlockEntities.POWER_GENERATOR.get(), PowerGeneratorRenderer::new);
        event.registerBlockEntityRenderer(CDBlockEntities.FILLABLE_HOLDER.get(), FillableHolderRenderer::new);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        DcosSessions.tick(Minecraft.getInstance());
        CablePathCache.tick();
    }
}
