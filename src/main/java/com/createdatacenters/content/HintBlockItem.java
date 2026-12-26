package com.createdatacenters.content;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

import java.util.List;

/** Block item that adds a single usage hint line to its tooltip. */
public class HintBlockItem extends BlockItem {
    private final String hintKey;

    public HintBlockItem(Block block, String hintKey, Properties properties) {
        super(block, properties);
        this.hintKey = hintKey;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(hintKey).withStyle(ChatFormatting.DARK_GRAY));
    }
}
