package com.createdatacenters.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/** Client-only entry point used by {@code LaptopBlock} when an open laptop is right-clicked. */
@OnlyIn(Dist.CLIENT)
public final class ClientLaptopHooks {
    private ClientLaptopHooks() {}

    public static void openTerminal(BlockPos laptopPos) {
        DcosSessions.openLaptop(laptopPos);
    }

    /** Lid closed or laptop block removed: reset all terminal processes of this laptop. */
    public static void onLidClosed(BlockPos laptopPos) {
        DcosSessions.reset(laptopPos);
    }

    public static void openServerTerminal(BlockPos serverPos, int slot) {
        Minecraft.getInstance().setScreen(new LaptopTerminalScreen(serverPos));
    }
}
