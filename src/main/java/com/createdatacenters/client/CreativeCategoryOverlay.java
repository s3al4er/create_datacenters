package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.registry.CDItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;

/**
 * Adds a compact vertical subcategory rail to the creative inventory when the Create: Datacenters
 * tab is selected. The rail filters the displayed items without touching the vanilla tab list.
 */
@EventBusSubscriber(modid = CreateDatacenters.MOD_ID, value = Dist.CLIENT)
public final class CreativeCategoryOverlay {
    private CreativeCategoryOverlay() {}

    private static final String TAB_KEY = "itemGroup." + CreateDatacenters.MOD_ID;
    private static final int SIDE_WIDTH = 80;
    private static final int HEADER_HEIGHT = 11;
    private static final int BUTTON_HEIGHT = 11;
    private static final int BUTTON_GAP = 1;

    private static final int COL_BG = 0xD912181D;
    private static final int COL_BORDER = 0xFF2E7383;
    private static final int COL_BORDER_HI = 0xFF7FE6F4;
    private static final int COL_HEADER = 0xFF79C6D8;
    private static final int COL_BTN = 0xFF172127;
    private static final int COL_BTN_HOVER = 0xFF21353D;
    private static final int COL_BTN_SELECTED = 0xFF1C4652;
    private static final int COL_BTN_BORDER = 0xFF243840;
    private static final int COL_BTN_BORDER_HOVER = 0xFF3E8899;
    private static final int COL_BTN_BORDER_SELECTED = 0xFF63D9EC;
    private static final int COL_ACCENT = 0xFFFFB347;
    private static final int COL_TEXT = 0xFFA6C1C9;
    private static final int COL_TEXT_HOVER = 0xFFE8F7FA;
    private static final int COL_TEXT_SELECTED = 0xFFFFFFFF;

    private enum Category {
        ALL("all"),
        GPUS("gpus"),
        CPUS("cpus"),
        MEMORY("memory"),
        BOARDS("boards"),
        CASES("cases"),
        RACKS("racks"),
        SWITCHES("switches"),
        POWER("power"),
        CABLES("cables"),
        PROVIDER("isp");

        final String key;
        final Component label;

        Category(String key) {
            this.key = key;
            this.label = Component.translatable("category.create_datacenters." + key);
        }
    }

    private record Layout(int x, int y, int w, int h) {
        int buttonX() { return x + 4; }
        int buttonW() { return w - 8; }
        int buttonY(int index) { return y + 4 + HEADER_HEIGHT + index * (BUTTON_HEIGHT + BUTTON_GAP); }
    }

    private static final Field SELECTED_TAB_FIELD = findField("selectedTab");
    private static final Field SCROLL_OFFS_FIELD = findField("scrollOffs");
    private static final EnumMap<Category, Set<Item>> CATEGORY_ITEMS = new EnumMap<>(Category.class);

    private static boolean setsBuilt;
    private static boolean sidebarPressed;
    private static Category selected = Category.ALL;
    private static Screen lastScreen;
    private static CreativeModeTab lastTab;
    private static Category lastCategory;
    private static int lastAppliedCount = -1;

    private static Field findField(String name) {
        try {
            Field f = CreativeModeInventoryScreen.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            CreateDatacenters.LOGGER.warn("Creative category overlay disabled: cannot access CreativeModeInventoryScreen.{}", name, e);
            return null;
        }
    }

    @SubscribeEvent
    public static void onInit(ScreenEvent.Init.Post event) {
        sidebarPressed = false;
        if (SELECTED_TAB_FIELD == null) return;
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)) return;
        CreativeModeTab tab = selectedTab();
        if (isOurTab(tab)) ensureApplied(screen, tab);
        else remember(screen, tab, selected);
    }

    @SubscribeEvent
    public static void onRenderPre(ScreenEvent.Render.Pre event) {
        if (SELECTED_TAB_FIELD == null) return;
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)) return;
        CreativeModeTab tab = selectedTab();
        if (isOurTab(tab)) ensureApplied(screen, tab);
        else remember(screen, tab, selected);
    }

    @SubscribeEvent
    public static void onRenderPost(ScreenEvent.Render.Post event) {
        if (SELECTED_TAB_FIELD == null) return;
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)) return;
        if (!isOurTab(selectedTab())) return;
        drawRail(event.getGuiGraphics(), screen, event.getMouseX(), event.getMouseY());
    }

    @SubscribeEvent
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)) return;
        if (!isOurTab(selectedTab())) return;
        if (event.getButton() != 0) {
            if (insideRail(screen, event.getMouseX(), event.getMouseY())) event.setCanceled(true);
            return;
        }
        int hit = buttonAt(screen, event.getMouseX(), event.getMouseY());
        if (hit < 0) return;
        sidebarPressed = true;
        Category chosen = Category.values()[hit];
        if (chosen != selected) {
            selected = chosen;
            CreativeModeTab tab = selectedTab();
            if (tab != null) applyFilter(screen, tab);
            Minecraft.getInstance().getSoundManager().play(
                    SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 0.85F));
        }
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onMouseReleased(ScreenEvent.MouseButtonReleased.Pre event) {
        if (sidebarPressed && event.getButton() == 0) {
            sidebarPressed = false;
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onMouseScrolled(ScreenEvent.MouseScrolled.Pre event) {
        if (!(event.getScreen() instanceof CreativeModeInventoryScreen screen)) return;
        if (!isOurTab(selectedTab())) return;
        if (insideRail(screen, event.getMouseX(), event.getMouseY())) {
            event.setCanceled(true);
        }
    }

    private static CreativeModeTab selectedTab() {
        try {
            return (CreativeModeTab) SELECTED_TAB_FIELD.get(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static boolean isOurTab(CreativeModeTab tab) {
        if (tab == null || tab.getDisplayName() == null) return false;
        return tab.getDisplayName().getContents() instanceof TranslatableContents tc
                && TAB_KEY.equals(tc.getKey());
    }

    private static void remember(Screen screen, CreativeModeTab tab, Category category) {
        lastScreen = screen;
        lastTab = tab;
        lastCategory = category;
        lastAppliedCount = -1;
    }

    private static void ensureApplied(CreativeModeInventoryScreen screen, CreativeModeTab tab) {
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        boolean stale = lastScreen != screen || lastTab != tab || lastCategory != selected;
        if (!stale && selected != Category.ALL && menu.items.size() != lastAppliedCount) {
            // Vanilla refreshed the tab contents (e.g. registry sync) and replaced our filtered list.
            stale = true;
        }
        if (!stale && lastScreen == null) stale = true;
        if (stale) applyFilter(screen, tab);
    }

    private static void applyFilter(CreativeModeInventoryScreen screen, CreativeModeTab tab) {
        ensureSets();
        CreativeModeInventoryScreen.ItemPickerMenu menu = screen.getMenu();
        List<ItemStack> full = new ArrayList<>(tab.getDisplayItems());
        List<ItemStack> filtered;
        if (selected == Category.ALL) {
            filtered = full;
        } else {
            Set<Item> allowed = CATEGORY_ITEMS.getOrDefault(selected, Set.of());
            filtered = new ArrayList<>();
            for (ItemStack stack : full) {
                if (allowed.contains(stack.getItem())) filtered.add(stack);
            }
        }
        menu.items.clear();
        menu.items.addAll(filtered);
        if (SCROLL_OFFS_FIELD != null) {
            try {
                SCROLL_OFFS_FIELD.setFloat(screen, 0.0F);
            } catch (ReflectiveOperationException ignored) {
            }
        }
        menu.scrollTo(0.0F);
        lastScreen = screen;
        lastTab = tab;
        lastCategory = selected;
        lastAppliedCount = menu.items.size();
    }

    private static void ensureSets() {
        if (setsBuilt) return;
        setsBuilt = true;
        add(Category.GPUS, CDItems.GPU.get(), CDItems.PC_GPU.get(), CDItems.PC_H100.get());
        add(Category.CPUS, CDItems.CPU.get(), CDItems.CPU_COOLER.get(),
                CDItems.PC_CPU.get(), CDItems.PC_COOLER.get());
        add(Category.MEMORY, CDItems.RAM.get(), CDItems.SSD.get(),
                CDItems.PC_RAM.get(), CDItems.PC_SSD.get());
        add(Category.BOARDS, CDItems.MOTHERBOARD.get(), CDItems.PSU.get(),
                CDItems.PC_MOTHERBOARD.get(), CDItems.PC_PSU.get());
        add(Category.CASES, CDItems.SERVER_CHASSIS.get(), CDItems.SERVER.get(),
                CDItems.PC_CASE.get(), CDItems.PC.get(), CDItems.LAPTOP.get(),
                CDItems.MONITOR.get(), CDItems.KEYBOARD.get());
        add(Category.RACKS, CDItems.SERVER_RACK.get(), CDItems.APC_RACK.get());
        add(Category.SWITCHES, CDItems.ROUTER.get(), CDItems.STANDALONE_SWITCH.get(),
                CDItems.MANAGED_SWITCH.get(), CDItems.MANAGED_SWITCH_1U.get(),
                CDItems.ETHERNET_SWITCH.get());
        add(Category.POWER, CDItems.POWER_GENERATOR.get(), CDItems.ENERGY_CONVERTER.get(), CDItems.POWER_PANEL.get());
        add(Category.CABLES, CDItems.LAN_CABLE.get(), CDItems.POWER_CABLE.get(),
                CDItems.FIBER_CABLE.get(), CDItems.HDMI_CABLE.get(), CDItems.USB_CABLE.get(),
                CDItems.CABLE_HOLDER.get(), CDItems.FILLABLE_HOLDER.get(), CDItems.CABLE_CUTTER.get());
        add(Category.PROVIDER, CDItems.RIR.get(), CDItems.ONT.get(),
                CDItems.ISP_CORE_ROUTER.get(), CDItems.ISP_EDGE_ROUTER.get(), CDItems.ISP_OLT.get());
    }

    private static void add(Category category, Item... items) {
        CATEGORY_ITEMS.put(category, Set.of(items));
    }

    private static Layout layout(Screen screen) {
        int panelX = screen.width / 2 - 195 / 2;
        int panelY = screen.height / 2 - 136 / 2;
        if (screen instanceof CreativeModeInventoryScreen creative) {
            panelX = creative.getGuiLeft();
            panelY = creative.getGuiTop();
        }
        int count = Category.values().length;
        int h = 4 + HEADER_HEIGHT + count * BUTTON_HEIGHT + (count - 1) * BUTTON_GAP + 4;
        int x = panelX + 195 + 6;
        if (x + SIDE_WIDTH > screen.width - 4) {
            x = Math.max(4, panelX - SIDE_WIDTH - 6);
        }
        int y = panelY - 4;
        if (y + h > screen.height - 2) y = screen.height - 2 - h;
        if (y < 2) y = 2;
        return new Layout(x, y, SIDE_WIDTH, h);
    }

    private static int buttonAt(Screen screen, double mx, double my) {
        Layout l = layout(screen);
        int bx = l.buttonX();
        int bw = l.buttonW();
        if (mx < bx || mx >= bx + bw) return -1;
        Category[] values = Category.values();
        for (int i = 0; i < values.length; i++) {
            int by = l.buttonY(i);
            if (my >= by && my < by + BUTTON_HEIGHT) return i;
        }
        return -1;
    }

    private static boolean insideRail(Screen screen, double mx, double my) {
        Layout l = layout(screen);
        return mx >= l.x() && mx < l.x() + l.w() && my >= l.y() && my < l.y() + l.h();
    }

    private static void drawRail(GuiGraphics g, CreativeModeInventoryScreen screen, int mouseX, int mouseY) {
        Layout l = layout(screen);
        int x = l.x();
        int y = l.y();
        int w = l.w();
        int h = l.h();

        // Dark slate rail with clipped 1px corners and a teal/amber accent.
        g.fill(x + 1, y, x + w - 1, y + h, COL_BG);
        g.fill(x, y + 1, x + 1, y + h - 1, COL_BG);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, COL_BG);
        g.fill(x + 1, y, x + w - 1, y + 1, COL_BORDER);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, COL_BORDER);
        g.fill(x, y + 1, x + 1, y + h - 1, COL_BORDER);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, COL_BORDER);
        g.fill(x + 16, y, x + 50, y + 1, COL_BORDER_HI);
        g.fill(x + 52, y, x + 56, y + 1, COL_ACCENT);

        var font = Minecraft.getInstance().font;
        String header = Component.translatable("category.create_datacenters.header").getString();
        g.drawString(font, header, x + 6, y + 4, COL_HEADER, false);

        Category[] values = Category.values();
        int bx = l.buttonX();
        int bw = l.buttonW();
        for (int i = 0; i < values.length; i++) {
            Category category = values[i];
            int by = l.buttonY(i);
            boolean selectedRow = category == selected;
            boolean hover = mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + BUTTON_HEIGHT;
            int bg = selectedRow ? COL_BTN_SELECTED : hover ? COL_BTN_HOVER : COL_BTN;
            int border = selectedRow ? COL_BTN_BORDER_SELECTED : hover ? COL_BTN_BORDER_HOVER : COL_BTN_BORDER;
            int textColor = selectedRow ? COL_TEXT_SELECTED : hover ? COL_TEXT_HOVER : COL_TEXT;

            g.fill(bx, by, bx + bw, by + BUTTON_HEIGHT, bg);
            g.fill(bx, by, bx + bw, by + 1, border);
            g.fill(bx, by + BUTTON_HEIGHT - 1, bx + bw, by + BUTTON_HEIGHT, border);
            g.fill(bx, by, bx + 1, by + BUTTON_HEIGHT, border);
            g.fill(bx + bw - 1, by, bx + bw, by + BUTTON_HEIGHT, border);
            if (selectedRow) {
                g.fill(bx, by, bx + 3, by + BUTTON_HEIGHT, COL_ACCENT);
                g.fill(bx + bw - 5, by + 4, bx + bw - 3, by + 7, COL_ACCENT);
            } else if (hover) {
                g.fill(bx, by, bx + 3, by + BUTTON_HEIGHT, COL_BTN_BORDER_HOVER);
            }

            String label = font.plainSubstrByWidth(category.label.getString(), bw - 12);
            g.drawString(font, label, bx + 7, by + 1, textColor, false);
        }
    }
}
