package com.createdatacenters.client;

import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.pc.PcBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Client-side cache of laptop terminal screens. The actual terminal session lives on the server. */
public final class DcosSessions {
    private DcosSessions() {}

    private static final Map<String, LaptopTerminalScreen> SCREENS = new HashMap<>();

    private static String key(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    public static LaptopTerminalScreen openLaptop(BlockPos pos) {
        LaptopTerminalScreen screen = SCREENS.get(key(pos));
        if (screen == null || screen.isDisposed()) {
            screen = new LaptopTerminalScreen(pos);
            SCREENS.put(key(pos), screen);
        }
        Minecraft.getInstance().setScreen(screen);
        return screen;
    }

    public static void reset(BlockPos pos) {
        LaptopTerminalScreen screen = SCREENS.remove(key(pos));
        if (screen == null) return;
        screen.disposeLocal();
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen == screen) mc.setScreen(null);
    }

    public static void resetAll() {
        for (String k : new ArrayList<>(SCREENS.keySet())) {
            LaptopTerminalScreen screen = SCREENS.remove(k);
            if (screen == null) continue;
            screen.disposeLocal();
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.screen == screen) mc.setScreen(null);
        }
    }

    /** Client tick guard: if the laptop block/lid is gone, close and drop the cached screen. */
    public static void tick(Minecraft mc) {
        if (SCREENS.isEmpty()) return;
        if (mc.level == null) {
            resetAll();
            return;
        }
        for (String k : new ArrayList<>(SCREENS.keySet())) {
            LaptopTerminalScreen screen = SCREENS.get(k);
            if (screen == null) continue;
            BlockPos pos = screen.laptopPos();
            if (!mc.level.isLoaded(pos)) continue;
            BlockState state = mc.level.getBlockState(pos);
            boolean usable;
            if (state.getBlock() instanceof LaptopBlock) {
                usable = state.getValue(LaptopBlock.OPEN);
            } else if (state.getBlock() instanceof PcBlock) {
                PcBlockEntity be = PcBlock.getBlockEntity(mc.level, pos);
                usable = state.getValue(PcBlock.CLOSED) && be != null && be.getData().isOn();
            } else {
                usable = false;
            }
            if (!usable) {
                reset(pos);
            }
        }
    }
}
