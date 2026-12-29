package com.createdatacenters;

import com.createdatacenters.content.network.NetworkSync;
import com.createdatacenters.content.power.EnergyConverterBlock;
import com.createdatacenters.dcos.DcosConfig;
import com.createdatacenters.registry.CDBlockEntities;
import com.createdatacenters.registry.CDBlocks;
import com.createdatacenters.registry.CDCreativeTabs;
import com.createdatacenters.registry.CDItems;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(CreateDatacenters.MOD_ID)
public class CreateDatacenters {
    public static final String MOD_ID = "create_datacenters";
    public static final Logger LOGGER = LoggerFactory.getLogger("Create: Datacenters");

    public CreateDatacenters(IEventBus modBus, ModContainer modContainer) {
        CDBlocks.register(modBus);
        CDItems.register(modBus);
        CDBlockEntities.register(modBus);
        CDCreativeTabs.register(modBus);
        modBus.addListener(NetworkSync::registerPayloads);
        modBus.addListener(EnergyConverterBlock::registerCapabilities);
        com.createdatacenters.content.power.PowerCompat.register(modBus);
        modContainer.registerConfig(ModConfig.Type.SERVER, DcosConfig.SPEC);
        LOGGER.info("Create: Datacenters loaded");
    }
}
