package com.createdatacenters.registry;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.pc.PcPart;
import com.createdatacenters.content.server.ServerPart;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class CDCreativeTabs {
    private CDCreativeTabs() {}

    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, CreateDatacenters.MOD_ID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MAIN = TABS.register("main", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup." + CreateDatacenters.MOD_ID))
            .icon(() -> new ItemStack(CDItems.SERVER.get()))
            .displayItems((parameters, output) -> {
                output.accept(CDItems.SERVER_RACK.get());
                output.accept(CDItems.SERVER_CHASSIS.get());
                output.accept(CDItems.SERVER.get());
                for (ServerPart part : ServerPart.values()) {
                    if (part == ServerPart.DESKTOP_GPU) continue; // already listed with the PC parts
                    output.accept(CDItems.itemFor(part));
                }
                output.accept(CDItems.PC_CASE.get());
                output.accept(CDItems.PC.get());
                for (PcPart part : PcPart.values()) {
                    output.accept(CDItems.itemFor(part));
                }
                output.accept(CDItems.MONITOR.get());
                output.accept(CDItems.KEYBOARD.get());
                output.accept(CDItems.HDMI_CABLE.get());
                output.accept(CDItems.USB_CABLE.get());
                output.accept(CDItems.ROUTER.get());
                output.accept(CDItems.POWER_GENERATOR.get());
                output.accept(CDItems.ENERGY_CONVERTER.get());
                output.accept(CDItems.POWER_PANEL.get());
                output.accept(CDItems.LAPTOP.get());
                output.accept(CDItems.LAN_CABLE.get());
                output.accept(CDItems.POWER_CABLE.get());
                output.accept(CDItems.RIR.get());
                output.accept(CDItems.ONT.get());
                output.accept(CDItems.ISP_CORE_ROUTER.get());
                output.accept(CDItems.ISP_EDGE_ROUTER.get());
                output.accept(CDItems.ISP_OLT.get());
                output.accept(CDItems.ETHERNET_SWITCH.get());
                output.accept(CDItems.STANDALONE_SWITCH.get());
                output.accept(CDItems.MANAGED_SWITCH.get());
                output.accept(CDItems.MANAGED_SWITCH_1U.get());
                output.accept(CDItems.APC_RACK.get());
                output.accept(CDItems.FIBER_CABLE.get());
                output.accept(CDItems.CABLE_HOLDER.get());
                output.accept(CDItems.FILLABLE_HOLDER.get());
                output.accept(CDItems.CABLE_CUTTER.get());
            })
            .build());

    public static void register(IEventBus modBus) {
        TABS.register(modBus);
    }
}
