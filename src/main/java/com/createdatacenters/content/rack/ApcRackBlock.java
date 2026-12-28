package com.createdatacenters.content.rack;

import com.createdatacenters.registry.CDItems;
import com.mojang.serialization.MapCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BaseEntityBlock;

/** APC NetShelter SX 42U cabinet: same 42U rack interior, but no built-in network switch. */
public class ApcRackBlock extends ServerRackBlock {
    public ApcRackBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(ApcRackBlock::new);
    }

    @Override
    public boolean hasBuiltInSwitch() {
        return false;
    }

    @Override
    protected ItemStack rackDropItem() {
        return new ItemStack(CDItems.APC_RACK.get());
    }
}
