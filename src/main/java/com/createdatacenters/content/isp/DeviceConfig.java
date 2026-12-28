package com.createdatacenters.content.isp;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

/** Per-device configuration stored in the custom data of a mounted 2U network device item. */
public final class DeviceConfig {
    private DeviceConfig() {}

    private static final String TAG = "DcosDeviceConfig";

    public static int getAsn(ItemStack stack) {
        return root(stack).getInt("asn");
    }

    public static void setAsn(ItemStack stack, int asn) {
        update(stack, tag -> tag.putInt("asn", asn));
    }

    public static String getPrefix(ItemStack stack) {
        return root(stack).getString("prefix");
    }

    public static void setPrefix(ItemStack stack, String prefix) {
        update(stack, tag -> tag.putString("prefix", prefix == null ? "" : prefix.trim()));
    }

    public static String getPool(ItemStack stack) {
        return root(stack).getString("pool");
    }

    public static void setPool(ItemStack stack, String pool) {
        update(stack, tag -> tag.putString("pool", pool == null ? "" : pool.trim()));
    }

    public static String getSharedIp(ItemStack stack) {
        return root(stack).getString("sharedIp");
    }

    public static void setSharedIp(ItemStack stack, String sharedIp) {
        update(stack, tag -> tag.putString("sharedIp", sharedIp == null ? "" : sharedIp.trim()));
    }

    public static String getName(ItemStack stack) {
        return root(stack).getString("name");
    }

    public static void setName(ItemStack stack, String name) {
        update(stack, tag -> tag.putString("name", name == null ? "" : name.trim()));
    }

    /** Core Router uplink to the real Internet (advertised as a default route via BGP); enabled by default. */
    public static boolean getTransit(ItemStack stack) {
        CompoundTag root = root(stack);
        return !root.contains("transit") || root.getBoolean("transit");
    }

    public static void setTransit(ItemStack stack, boolean transit) {
        update(stack, tag -> tag.putBoolean("transit", transit));
    }

    /** OLT fiber port speed limit in Mbps: -1 unlimited, 0 disabled. Default -1. */
    public static int getOltPortLimit(ItemStack stack, int port) {
        if (port < 0 || port >= 4) return -1;
        CompoundTag root = root(stack);
        String key = "oltLimit" + port;
        return root.contains(key) ? root.getInt(key) : -1;
    }

    public static void setOltPortLimit(ItemStack stack, int port, int value) {
        if (port < 0 || port >= 4) return;
        update(stack, tag -> tag.putInt("oltLimit" + port, value));
    }

    public static int[] getOltPortLimits(ItemStack stack) {
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) out[i] = getOltPortLimit(stack, i);
        return out;
    }

    private static CompoundTag root(ItemStack stack) {
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null) return new CompoundTag();
        CompoundTag tag = custom.copyTag();
        return tag.contains(TAG, net.minecraft.nbt.Tag.TAG_COMPOUND) ? tag.getCompound(TAG) : new CompoundTag();
    }

    private static void update(ItemStack stack, java.util.function.Consumer<CompoundTag> mutator) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, root -> {
            CompoundTag tag = root.contains(TAG, net.minecraft.nbt.Tag.TAG_COMPOUND) ? root.getCompound(TAG) : new CompoundTag();
            mutator.accept(tag);
            root.put(TAG, tag);
        });
    }
}
