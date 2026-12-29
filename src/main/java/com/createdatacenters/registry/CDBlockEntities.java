package com.createdatacenters.registry;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.network.CableRenderBlockEntity;
import com.createdatacenters.content.network.FillableHolderBlockEntity;
import com.createdatacenters.content.network.ManagedSwitchBlockEntity;
import com.createdatacenters.content.pc.PcBlockEntity;
import com.createdatacenters.content.power.EnergyConverterBlockEntity;
import com.createdatacenters.content.power.PowerGeneratorBlockEntity;
import com.createdatacenters.content.power.PowerPanelBlockEntity;
import com.createdatacenters.content.network.RouterBlockEntity;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlockEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class CDBlockEntities {
    private CDBlockEntities() {}

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, CreateDatacenters.MOD_ID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ServerBlockEntity>> SERVER =
            BLOCK_ENTITIES.register("server", () -> BlockEntityType.Builder
                    .of(ServerBlockEntity::new, CDBlocks.SERVER.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ServerRackBlockEntity>> SERVER_RACK =
            BLOCK_ENTITIES.register("server_rack", () -> BlockEntityType.Builder
                    .of(ServerRackBlockEntity::new, CDBlocks.SERVER_RACK.get(), CDBlocks.APC_RACK.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ManagedSwitchBlockEntity>> MANAGED_SWITCH =
            BLOCK_ENTITIES.register("managed_switch", () -> BlockEntityType.Builder
                    .of(ManagedSwitchBlockEntity::new, CDBlocks.MANAGED_SWITCH.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RouterBlockEntity>> ROUTER =
            BLOCK_ENTITIES.register("router", () -> BlockEntityType.Builder
                    .of(RouterBlockEntity::new, CDBlocks.ROUTER.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PowerPanelBlockEntity>> POWER_PANEL =
            BLOCK_ENTITIES.register("power_panel", () -> BlockEntityType.Builder
                    .of(PowerPanelBlockEntity::new, CDBlocks.POWER_PANEL.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PowerGeneratorBlockEntity>> POWER_GENERATOR =
            BLOCK_ENTITIES.register("power_generator", () -> BlockEntityType.Builder
                    .of(PowerGeneratorBlockEntity::new, CDBlocks.POWER_GENERATOR.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EnergyConverterBlockEntity>> ENERGY_CONVERTER =
            BLOCK_ENTITIES.register("energy_converter", () -> BlockEntityType.Builder
                    .of(EnergyConverterBlockEntity::new, CDBlocks.ENERGY_CONVERTER.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PcBlockEntity>> PC =
            BLOCK_ENTITIES.register("pc", () -> BlockEntityType.Builder
                    .of(PcBlockEntity::new, CDBlocks.PC_CASE.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CableRenderBlockEntity>> CABLE_RENDER =
            BLOCK_ENTITIES.register("cable_render", () -> BlockEntityType.Builder
                    .of(CableRenderBlockEntity::new, CDBlocks.LAPTOP.get(), CDBlocks.ONT.get(), CDBlocks.MONITOR.get())
                    .build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FillableHolderBlockEntity>> FILLABLE_HOLDER =
            BLOCK_ENTITIES.register("fillable_holder", () -> BlockEntityType.Builder
                    .of(FillableHolderBlockEntity::new, CDBlocks.FILLABLE_HOLDER.get())
                    .build(null));

    public static void register(IEventBus modBus) {
        BLOCK_ENTITIES.register(modBus);
    }
}
