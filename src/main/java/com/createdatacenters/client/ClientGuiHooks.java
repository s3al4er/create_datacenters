package com.createdatacenters.client;

import com.createdatacenters.content.isp.GuiSyncPayload;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/** Opens or updates the configuration screen when the server sends a GUI snapshot. */
@OnlyIn(Dist.CLIENT)
public final class ClientGuiHooks {
    private ClientGuiHooks() {}

    public static void handle(GuiSyncPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof DeviceConfigScreen screen && screen.matches(payload)) {
            screen.applySync(payload);
        } else {
            mc.setScreen(new DeviceConfigScreen(payload));
        }
    }
}
