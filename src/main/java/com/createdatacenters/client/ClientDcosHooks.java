package com.createdatacenters.client;

import com.createdatacenters.dcos.DcosScreenPayload;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/** Client-side delivery of shared DCOS terminal screen snapshots. */
@OnlyIn(Dist.CLIENT)
public final class ClientDcosHooks {
    private ClientDcosHooks() {}

    public static void handle(DcosScreenPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof LaptopTerminalScreen screen && screen.matches(payload.laptopPos())) {
            screen.applySnapshot(payload);
        }
    }
}
