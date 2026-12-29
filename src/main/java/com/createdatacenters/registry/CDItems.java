package com.createdatacenters.registry;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.HintBlockItem;
import com.createdatacenters.content.isp.RackDeviceItem;
import com.createdatacenters.content.network.ManagedSwitchBlock;
import com.createdatacenters.content.network.CableCutterItem;
import com.createdatacenters.content.network.FiberCableItem;
import com.createdatacenters.content.network.HdmiCableItem;
import com.createdatacenters.content.network.LanCableItem;
import com.createdatacenters.content.network.PowerCableItem;
import com.createdatacenters.content.network.UsbCableItem;
import com.createdatacenters.content.pc.PcItem;
import com.createdatacenters.content.pc.PcPart;
import com.createdatacenters.content.pc.PcPartItem;
import com.createdatacenters.content.server.PartItem;
import com.createdatacenters.content.server.ServerItem;
import com.createdatacenters.content.server.ServerPart;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumMap;
import java.util.Map;

public final class CDItems {
    private CDItems() {}

    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CreateDatacenters.MOD_ID);

    public static final DeferredItem<HintBlockItem> SERVER_CHASSIS = ITEMS.registerItem("server_chassis",
            props -> new HintBlockItem(CDBlocks.SERVER.get(), "tooltip.create_datacenters.chassis.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<ServerItem> SERVER = ITEMS.registerItem("server",
            props -> new ServerItem(CDBlocks.SERVER.get(), props), new Item.Properties().stacksTo(1));

    public static final DeferredItem<HintBlockItem> SERVER_RACK = ITEMS.registerItem("server_rack",
            props -> new HintBlockItem(CDBlocks.SERVER_RACK.get(), "tooltip.create_datacenters.rack.hint", props),
            new Item.Properties().stacksTo(4));

    public static final DeferredItem<HintBlockItem> ROUTER = ITEMS.registerItem("router",
            props -> new HintBlockItem(CDBlocks.ROUTER.get(), "tooltip.create_datacenters.router.hint", props),
            new Item.Properties().stacksTo(8));

    public static final DeferredItem<HintBlockItem> POWER_GENERATOR = ITEMS.registerItem("power_generator",
            props -> new HintBlockItem(CDBlocks.POWER_GENERATOR.get(), "tooltip.create_datacenters.generator.hint", props),
            new Item.Properties().stacksTo(8));

    public static final DeferredItem<HintBlockItem> LAPTOP = ITEMS.registerItem("laptop",
            props -> new HintBlockItem(CDBlocks.LAPTOP.get(), "tooltip.create_datacenters.laptop.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> ONT = ITEMS.registerItem("ont",
            props -> new HintBlockItem(CDBlocks.ONT.get(), "tooltip.create_datacenters.ont.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> RIR = ITEMS.registerItem("rir",
            props -> new HintBlockItem(CDBlocks.RIR.get(), "tooltip.create_datacenters.rir.hint", props),
            new Item.Properties().stacksTo(8));

    public static final DeferredItem<RackDeviceItem> ISP_CORE_ROUTER = ITEMS.registerItem("isp_core_router",
            props -> new RackDeviceItem(props, "tooltip.create_datacenters.core_router.hint"),
            new Item.Properties().stacksTo(4));

    public static final DeferredItem<RackDeviceItem> ISP_EDGE_ROUTER = ITEMS.registerItem("isp_edge_router",
            props -> new RackDeviceItem(props, "tooltip.create_datacenters.edge_router.hint"),
            new Item.Properties().stacksTo(4));

    public static final DeferredItem<RackDeviceItem> ISP_OLT = ITEMS.registerItem("isp_olt",
            props -> new RackDeviceItem(props, "tooltip.create_datacenters.olt.hint"),
            new Item.Properties().stacksTo(4));

    public static final DeferredItem<RackDeviceItem> ETHERNET_SWITCH = ITEMS.registerItem("ethernet_switch",
            props -> new RackDeviceItem(props, "tooltip.create_datacenters.ethernet_switch.hint"),
            new Item.Properties().stacksTo(8));

    public static final DeferredItem<HintBlockItem> ENERGY_CONVERTER = ITEMS.registerItem("energy_converter",
            props -> new HintBlockItem(CDBlocks.ENERGY_CONVERTER.get(), "tooltip.create_datacenters.energy_converter.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> POWER_PANEL = ITEMS.registerItem("power_panel",
            props -> new HintBlockItem(CDBlocks.POWER_PANEL.get(), "tooltip.create_datacenters.power_panel.hint", props),
            new Item.Properties().stacksTo(8));

    public static final DeferredItem<HintBlockItem> STANDALONE_SWITCH = ITEMS.registerItem("standalone_switch",
            props -> new HintBlockItem(CDBlocks.STANDALONE_SWITCH.get(), "tooltip.create_datacenters.standalone_switch.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> PC_CASE = ITEMS.registerItem("pc_case",
            props -> new HintBlockItem(CDBlocks.PC_CASE.get(), "tooltip.create_datacenters.pc_case.hint", props),
            new Item.Properties().stacksTo(8));

    public static final DeferredItem<PcItem> PC = ITEMS.registerItem("pc",
            props -> new PcItem(CDBlocks.PC_CASE.get(), props), new Item.Properties().stacksTo(1));

    public static final DeferredItem<HintBlockItem> MONITOR = ITEMS.registerItem("monitor",
            props -> new HintBlockItem(CDBlocks.MONITOR.get(), "tooltip.create_datacenters.monitor.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> KEYBOARD = ITEMS.registerItem("keyboard",
            props -> new HintBlockItem(CDBlocks.KEYBOARD.get(), "tooltip.create_datacenters.keyboard.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<HdmiCableItem> HDMI_CABLE = ITEMS.registerItem("hdmi_cable",
            HdmiCableItem::new, new Item.Properties().stacksTo(16));

    public static final DeferredItem<UsbCableItem> USB_CABLE = ITEMS.registerItem("usb_cable",
            UsbCableItem::new, new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> MANAGED_SWITCH = ITEMS.registerItem("managed_switch",
            props -> new HintBlockItem(CDBlocks.MANAGED_SWITCH.get(), "tooltip.create_datacenters.managed_switch.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<RackDeviceItem> MANAGED_SWITCH_1U = ITEMS.registerItem("managed_switch_1u",
            props -> new RackDeviceItem(props, "tooltip.create_datacenters.managed_switch_1u.hint"),
            new Item.Properties().stacksTo(8));

    public static final DeferredItem<HintBlockItem> APC_RACK = ITEMS.registerItem("apc_rack",
            props -> new HintBlockItem(CDBlocks.APC_RACK.get(), "tooltip.create_datacenters.apc_rack.hint", props),
            new Item.Properties().stacksTo(4));

    public static final DeferredItem<FiberCableItem> FIBER_CABLE = ITEMS.registerItem("fiber_cable",
            FiberCableItem::new, new Item.Properties().stacksTo(16));

    public static final DeferredItem<LanCableItem> LAN_CABLE = ITEMS.registerItem("lan_cable",
            LanCableItem::new, new Item.Properties().stacksTo(16));

    public static final DeferredItem<PowerCableItem> POWER_CABLE = ITEMS.registerItem("power_cable",
            PowerCableItem::new, new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> CABLE_HOLDER = ITEMS.registerItem("cable_holder",
            props -> new HintBlockItem(CDBlocks.CABLE_HOLDER.get(), "tooltip.create_datacenters.cable_holder.hint", props),
            new Item.Properties().stacksTo(16));

    public static final DeferredItem<HintBlockItem> FILLABLE_HOLDER = ITEMS.registerItem("fillable_holder",
            props -> new HintBlockItem(CDBlocks.FILLABLE_HOLDER.get(), "tooltip.create_datacenters.fillable_holder.hint", props),
            new Item.Properties().stacksTo(64));

    public static final DeferredItem<CableCutterItem> CABLE_CUTTER = ITEMS.registerItem("cable_cutter",
            CableCutterItem::new, new Item.Properties().stacksTo(1));

    private static final Map<ServerPart, DeferredItem<PartItem>> PARTS = new EnumMap<>(ServerPart.class);

    public static final DeferredItem<PartItem> MOTHERBOARD = part(ServerPart.MOTHERBOARD);
    public static final DeferredItem<PartItem> CPU = part(ServerPart.CPU);
    public static final DeferredItem<PartItem> CPU_COOLER = part(ServerPart.COOLER);
    public static final DeferredItem<PartItem> RAM = part(ServerPart.RAM);
    public static final DeferredItem<PartItem> GPU = part(ServerPart.GPU);
    public static final DeferredItem<PartItem> PSU = part(ServerPart.PSU);
    public static final DeferredItem<PartItem> SSD = part(ServerPart.SSD);

    private static DeferredItem<PartItem> part(ServerPart part) {
        DeferredItem<PartItem> item = ITEMS.registerItem(part.key(),
                props -> new PartItem(part, props), new Item.Properties());
        PARTS.put(part, item);
        return item;
    }

    /** Registry item for a server component. */
    public static Item itemFor(ServerPart part) {
        if (part == ServerPart.DESKTOP_GPU) return PC_GPU.get();
        return PARTS.get(part).get();
    }

    private static final Map<PcPart, DeferredItem<PcPartItem>> PC_PARTS = new EnumMap<>(PcPart.class);

    public static final DeferredItem<PcPartItem> PC_MOTHERBOARD = pcPart(PcPart.MOTHERBOARD);
    public static final DeferredItem<PcPartItem> PC_CPU = pcPart(PcPart.CPU);
    public static final DeferredItem<PcPartItem> PC_COOLER = pcPart(PcPart.COOLER);
    public static final DeferredItem<PcPartItem> PC_RAM = pcPart(PcPart.RAM);
    public static final DeferredItem<PcPartItem> PC_GPU = pcPart(PcPart.GPU);
    public static final DeferredItem<PcPartItem> PC_H100 = pcPart(PcPart.H100);
    public static final DeferredItem<PcPartItem> PC_PSU = pcPart(PcPart.PSU);
    public static final DeferredItem<PcPartItem> PC_SSD = pcPart(PcPart.SSD);

    private static DeferredItem<PcPartItem> pcPart(PcPart part) {
        DeferredItem<PcPartItem> item = ITEMS.registerItem(part.key(),
                props -> new PcPartItem(part, props), new Item.Properties());
        PC_PARTS.put(part, item);
        return item;
    }

    /** Registry item for a desktop PC component. */
    public static Item itemFor(PcPart part) {
        return PC_PARTS.get(part).get();
    }

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
    }
}
