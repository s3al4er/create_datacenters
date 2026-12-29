package com.createdatacenters.registry;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.isp.OntBlock;
import com.createdatacenters.content.network.CableHolderBlock;
import com.createdatacenters.content.network.FillableHolderBlock;
import com.createdatacenters.content.network.StandaloneSwitchBlock;
import com.createdatacenters.content.network.ManagedSwitchBlock;
import com.createdatacenters.content.rack.ApcRackBlock;
import com.createdatacenters.content.isp.RirBlock;
import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.KeyboardBlock;
import com.createdatacenters.content.pc.MonitorBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.network.RouterBlock;
import com.createdatacenters.content.power.EnergyConverterBlock;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.power.PowerPanelBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.server.ServerBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class CDBlocks {
    private CDBlocks() {}

    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CreateDatacenters.MOD_ID);

    public static final DeferredBlock<ServerBlock> SERVER = BLOCKS.register("server",
            () -> new ServerBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0f, 6.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<ServerRackBlock> SERVER_RACK = BLOCKS.register("server_rack",
            () -> new ServerRackBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(4.0f, 8.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<RouterBlock> ROUTER = BLOCKS.register("router",
            () -> new RouterBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(1.5f, 3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<PowerGeneratorBlock> POWER_GENERATOR = BLOCKS.register("power_generator",
            () -> new PowerGeneratorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.5f, 6.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<EnergyConverterBlock> ENERGY_CONVERTER = BLOCKS.register("energy_converter",
            () -> com.createdatacenters.content.power.PowerCompat.createBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(1.5f, 3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<PowerPanelBlock> POWER_PANEL = BLOCKS.register("power_panel",
            () -> new PowerPanelBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.0f, 4.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<OntBlock> ONT = BLOCKS.register("ont",
            () -> new OntBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(1.5f, 3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<RirBlock> RIR = BLOCKS.register("rir",
            () -> new RirBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.0f, 4.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<LaptopBlock> LAPTOP = BLOCKS.register("laptop",
            () -> new LaptopBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK)
                    .strength(1.2f, 3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(LaptopBlock.OPEN) ? 7 : 0)));

    public static final DeferredBlock<PcBlock> PC_CASE = BLOCKS.register("pc_case",
            () -> new PcBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.0f, 4.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<MonitorBlock> MONITOR = BLOCKS.register("monitor",
            () -> new MonitorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK)
                    .strength(1.5f, 3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()
                    .lightLevel(state -> state.getValue(MonitorBlock.ON) ? 9 : 0)));

    public static final DeferredBlock<KeyboardBlock> KEYBOARD = BLOCKS.register("keyboard",
            () -> new KeyboardBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK)
                    .strength(1.0f, 2.0f)
                    .sound(SoundType.WOOD)
                    .noOcclusion()));

    public static final DeferredBlock<StandaloneSwitchBlock> STANDALONE_SWITCH = BLOCKS.register("standalone_switch",
            () -> new StandaloneSwitchBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(1.2f, 3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<ManagedSwitchBlock> MANAGED_SWITCH = BLOCKS.register("managed_switch",
            () -> new ManagedSwitchBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(1.2f, 3.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<ApcRackBlock> APC_RACK = BLOCKS.register("apc_rack",
            () -> new ApcRackBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK)
                    .strength(4.0f, 8.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<CableHolderBlock> CABLE_HOLDER = BLOCKS.register("cable_holder",
            () -> new CableHolderBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(0.8f, 2.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredBlock<FillableHolderBlock> FILLABLE_HOLDER = BLOCKS.register("fillable_holder",
            () -> new FillableHolderBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(0.8f, 2.0f)
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
    }
}
