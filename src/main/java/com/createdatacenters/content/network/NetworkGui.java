package com.createdatacenters.content.network;

import com.createdatacenters.content.isp.DeviceConfig;
import com.createdatacenters.content.isp.GuiActionPayload;
import com.createdatacenters.content.isp.GuiSyncPayload;
import com.createdatacenters.content.isp.IspRegistryData;
import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.content.server.ServerBlockEntity;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.dcos.ServerResourceManager;
import net.minecraft.server.level.ServerLevel;
import com.createdatacenters.util.Ipv4Util;
import com.createdatacenters.util.PasswordHasher;
import com.createdatacenters.util.RackLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/** Server-side builder for configuration screens and handler for their save actions. */
public final class NetworkGui {
    private NetworkGui() {}

    public static void openRirScreen(Player player, Level level) {
        if (!(player instanceof ServerPlayer sp)) return;
        sendRir(sp, level, "", List.of());
    }

    public static void openRouterScreen(Player player, Level level, BlockPos pos) {
        if (!(player instanceof ServerPlayer sp)) return;
        if (!(level.getBlockEntity(pos) instanceof RouterBlockEntity be)) return;
        if (be.owner() == null) {
            be.setOwner(sp.getUUID(), sp.getGameProfile().getName());
            be.markChanged();
        }
        if (!be.canControl(sp.getUUID())) {
            sp.displayClientMessage(Component.translatable("message.create_datacenters.router_access_denied",
                    be.ownerName().isEmpty() ? "another player" : be.ownerName())
                    .withStyle(net.minecraft.ChatFormatting.RED), true);
            return;
        }
        sendRouter(sp, level, pos, "");
    }

    public static void openSwitchScreen(Player player, Level level, BlockPos rackPos, int slot) {
        if (!(player instanceof ServerPlayer sp)) return;
        sendSwitch(sp, level, rackPos, slot, "");
    }

    public static void openStandaloneSwitchScreen(Player player, Level level, BlockPos pos) {
        if (!(player instanceof ServerPlayer sp)) return;
        sendSwitch(sp, level, pos, -1, "");
    }

    private static void sendSwitch(ServerPlayer player, Level level, BlockPos pos, int slot, String message) {
        NetworkData net = NetworkData.get(level);
        List<String> lines = slot < 0 || !(level.getBlockState(pos).getBlock() instanceof ServerRackBlock)
                ? NetworkEngine.standaloneSwitchLines(level, net, pos)
                : NetworkEngine.plainSwitchLines(level, net, pos, slot);
        PacketDistributor.sendToPlayer(player, new GuiSyncPayload(GuiSyncPayload.TYPE_SWITCH, pos, slot, 0, lines, List.of(), message));
    }

    public static void openManagedSwitchScreen(Player player, Level level, BlockPos pos, int slot) {
        if (!(player instanceof ServerPlayer sp)) return;
        sendManagedSwitch(sp, level, pos, slot, "");
    }

    private static void sendManagedSwitch(ServerPlayer player, Level level, BlockPos pos, int slot, String message) {
        NetworkData net = NetworkData.get(level);
        List<String> lines = NetworkEngine.managedSwitchLines(level, net, pos, slot);
        PacketDistributor.sendToPlayer(player,
                new GuiSyncPayload(GuiSyncPayload.TYPE_MANAGED_SWITCH, pos, slot, 0, lines, List.of(), message));
    }

    private static void handleManagedSwitchAction(GuiActionPayload action, ServerPlayer player) {
        Level level = player.level();
        BlockPos pos = action.pos();
        int slot = action.slot();
        ManagedSwitchConfig cfg;
        ItemStack rackStack = null;
        ServerRackBlockEntity rack = null;
        ManagedSwitchBlockEntity be = null;
        if (slot >= 0) {
            rack = ServerRackBlock.getRack(level, pos);
            if (rack == null) return;
            rackStack = rack.getSwitch(slot);
            if (!RackDevices.isManagedSwitch(rackStack)) return;
            cfg = ManagedSwitchConfig.fromStack(rackStack);
        } else {
            be = ManagedSwitchBlock.getBlockEntity(level, pos);
            if (be == null) return;
            cfg = be.getData();
        }
        if (action.action() == 2) {
            sendManagedSwitch(player, level, pos, slot, "");
            return;
        }
        if (action.action() == 0) {
            List<String> v = pad(action.values(), 2);
            String name = v.get(0).trim();
            List<Integer> ports = ManagedSwitchConfig.parsePorts(v.get(1));
            if (!name.matches("[\\p{L}\\p{N}_.-]{1,24}")) {
                sendManagedSwitch(player, level, pos, slot, "Invalid VLAN name (1-24 letters/digits/._- only)");
                return;
            }
            if (ports.isEmpty()) {
                sendManagedSwitch(player, level, pos, slot, "Specify ports 1..8, e.g. 2,5");
                return;
            }
            if (slot >= 0) cfg = ManagedSwitchConfig.fromStack(rackStack);
            cfg.setVlan(name, ports);
            if (slot >= 0) {
                cfg.writeToStack(rackStack);
                rack.markChanged();
            } else {
                be.markChanged();
            }
            NetworkData.broadcast(level);
            sendManagedSwitch(player, level, pos, slot, "Saved VLAN " + name + " (ports " + ManagedSwitchConfig.encodePorts(portsMask(ports)) + ")");
            return;
        }
        if (action.action() == 1) {
            List<String> v = pad(action.values(), 1);
            String name = v.get(0).trim();
            if (name.isEmpty()) {
                sendManagedSwitch(player, level, pos, slot, "Enter VLAN name to remove");
                return;
            }
            boolean removed = cfg.removeVlan(name);
            if (slot >= 0) {
                cfg.writeToStack(rackStack);
                rack.markChanged();
            } else {
                be.markChanged();
            }
            if (removed) NetworkData.broadcast(level);
            sendManagedSwitch(player, level, pos, slot, removed ? "Removed VLAN " + name : "VLAN not found: " + name);
            return;
        }
        sendManagedSwitch(player, level, pos, slot, "");
    }

    private static String limitText(int limit) {
        return limit < 0 ? "unlimited" : (limit == 0 ? "DISABLED" : limit + " Mbps");
    }

    private static int portsMask(List<Integer> ports) {
        int mask = 0;
        for (int p : ports) if (p >= 0 && p < ManagedSwitchConfig.PORTS) mask |= 1 << p;
        return mask;
    }

    public static void openDeviceScreen(Player player, Level level, BlockPos rackPos, int slot, int sub) {
        if (!(player instanceof ServerPlayer sp)) return;
        ServerRackBlockEntity rack = ServerRackBlock.getRack(level, rackPos);
        if (rack == null) return;
        ItemStack stack = rack.getDevice(RackLayout.deviceIndex(slot, sub));
        RackDevices.DeviceKind kind = RackDevices.kindOf(stack);
        int type = switch (kind == null ? RackDevices.DeviceKind.CORE : kind) {
            case CORE -> GuiSyncPayload.TYPE_CORE;
            case EDGE -> GuiSyncPayload.TYPE_EDGE;
            case OLT -> GuiSyncPayload.TYPE_OLT;
        };
        sendDevice(sp, level, type, rackPos, slot, sub, "", null);
    }

    public static void openServerScreen(Player player, Level level, BlockPos pos, int slot) {
        if (!(player instanceof ServerPlayer sp)) return;
        ServerData data = loadServerData(level, pos, slot);
        if (data == null) return;
        if (data.owner() == null) {
            data.setOwner(sp.getUUID(), sp.getGameProfile().getName());
            saveServerData(level, pos, slot, data);
        }
        if (!data.canControl(sp.getUUID())) {
            sp.displayClientMessage(Component.translatable("message.create_datacenters.server_access_denied")
                    .withStyle(net.minecraft.ChatFormatting.RED), true);
            return;
        }
        sendServer(sp, level, pos, slot, "");
    }

    private static ServerData loadServerData(Level level, BlockPos pos, int slot) {
        if (level.getBlockState(pos).getBlock() instanceof ServerRackBlock && slot >= 0) {
            ServerRackBlockEntity rack = ServerRackBlock.getRack(level, pos);
            if (rack == null) return null;
            ItemStack stack = rack.getServer(slot);
            if (stack.isEmpty()) return null;
            ServerData data = ServerData.fromItem(stack);
            if (data.knownDeviceId().isEmpty()) {
                data.deviceId();
                data.writeToItem(stack);
                if (!level.isClientSide) rack.markChanged();
            }
            return data;
        }
        // Always hand out a detached copy: saveServerData() copies it back into the block entity.
        if (level.getBlockEntity(pos) instanceof ServerBlockEntity be) {
            if (be.getData().knownDeviceId().isEmpty()) {
                be.getData().deviceId();
                if (!level.isClientSide) be.setChanged();
            }
            return be.getData().copy();
        }
        return null;
    }

    private static void saveServerData(Level level, BlockPos pos, int slot, ServerData data) {
        if (level.getBlockState(pos).getBlock() instanceof ServerRackBlock && slot >= 0) {
            ServerRackBlockEntity rack = ServerRackBlock.getRack(level, pos);
            if (rack == null) return;
            ItemStack stack = rack.getServer(slot);
            if (stack.isEmpty()) return;
            data.writeToItem(stack);
            rack.markChanged();
        } else if (level.getBlockEntity(pos) instanceof ServerBlockEntity be) {
            be.getData().copyFrom(data);
            be.dataChanged();
        }
    }

    private static void sendServer(ServerPlayer player, Level level, BlockPos pos, int slot, String message) {
        ServerData data = loadServerData(level, pos, slot);
        if (data == null) return;
        NetworkData net = NetworkData.get(level);
        boolean mounted = level.getBlockState(pos).getBlock() instanceof ServerRackBlock;
        boolean online = mounted ? NetworkEngine.isMountedServerOnline(level, net, pos, slot)
                : NetworkEngine.isStandaloneServerOnline(level, net, pos);
        List<String> lines = new ArrayList<>();
        lines.add("Power: " + (data.isOn() ? "ON" : "OFF"));
        lines.add("Network / Internet: " + (online ? "UP" : "DOWN"));
        lines.add("Location: " + (mounted ? "rack slot " + (slot + 1) : "standalone block"));
        lines.add("Owner: " + (data.ownerName().isEmpty() ? "-" : data.ownerName()));
        lines.add("Hardware:");
        lines.add("  Motherboard: " + (data.has(com.createdatacenters.content.server.ServerPart.MOTHERBOARD) ? "installed" : "missing"));
        lines.add("  CPU: " + data.get(com.createdatacenters.content.server.ServerPart.CPU) + " x AMD EPYC 9754");
        lines.add("  Cooler: " + (data.has(com.createdatacenters.content.server.ServerPart.COOLER) ? "installed" : "missing"));
        int ram = data.get(com.createdatacenters.content.server.ServerPart.RAM);
        lines.add("  RAM: " + ram + " x 64GB = " + (ram * 64) + " GB");
        int gpu = data.get(com.createdatacenters.content.server.ServerPart.GPU);
        lines.add("  GPU: " + gpu + " x H100 NVL 94GB = " + (gpu * 94) + " GB");
        int desktopGpu = data.get(com.createdatacenters.content.server.ServerPart.DESKTOP_GPU);
        lines.add("  Desktop GPU: " + desktopGpu + " x GeForce RTX 4090 = " + (desktopGpu * 24) + " GB");
        int psu = data.get(com.createdatacenters.content.server.ServerPart.PSU);
        lines.add("  PSU: " + psu + " x 1600W");
        int ssd = data.get(com.createdatacenters.content.server.ServerPart.SSD);
        lines.add("  SSD: " + ssd + " x NVMe");
        lines.add("SSH: " + (data.hasSshPassword()
                ? "enabled (Argon2id root password set)"
                : "disabled (root password not set)"));
        lines.add("SSH access: LAN :22; WAN :22 closed by default (add router forward)");
        lines.add("Public access: " + (data.isPublicAccess() ? "ON (anyone can control)" : "OFF"));
        List<String> trustedNames = new ArrayList<>(data.trusted().values());
        lines.add("Trusted players: " + (trustedNames.isEmpty() ? "none" : String.join(", ", trustedNames)));
        List<String> values = new ArrayList<>();
        values.add(data.canControl(player.getUUID()) ? "1" : "0");
        values.add(data.isOn() ? "1" : "0");
        values.add(data.isPublicAccess() ? "1" : "0");
        values.add(data.ownerName());
        values.add(String.join(", ", trustedNames));
        values.add(data.hasSshPassword() ? "1" : "0");
        values.add(online ? "1" : "0");
        values.add(mounted ? "1" : "0");
        PacketDistributor.sendToPlayer(player, new GuiSyncPayload(GuiSyncPayload.TYPE_SERVER, pos, slot, 0, lines, values, message));
    }

    public static void handleAction(GuiActionPayload action, ServerPlayer player) {
        Level level = player.level();
        switch (action.screen()) {
            case GuiSyncPayload.TYPE_RIR -> {
                if (action.action() == 2) {
                    sendRir(player, level, "", List.of("", "", "", ""));
                    return;
                }
                if (action.action() == 1) {
                    List<String> v = pad(action.values(), 1);
                    int asn = parseAsn(v.get(0));
                    String error = IspRegistryData.get(level).remove(asn, player.getUUID(), player.hasPermissions(2));
                    if (error != null) {
                        sendRir(player, level, error, List.of("", "", "", ""));
                    } else {
                        NetworkData.broadcast(level);
                        sendRir(player, level, "Removed AS" + asn + " (ASN and prefix freed)", List.of("", "", "", ""));
                    }
                    return;
                }
                List<String> v = pad(action.values(), 3);
                int newAsn = parseAsn(v.get(1));
                String error = IspRegistryData.get(level).add(v.get(0), newAsn, v.get(2).trim(),
                        player.getUUID(), player.getGameProfile().getName());
                if (error != null) {
                    sendRir(player, level, error, v);
                } else {
                    sendRir(player, level, "Registered provider AS" + newAsn + " " + v.get(2).trim(), List.of("", "", "", ""));
                }
            }
            case GuiSyncPayload.TYPE_ROUTER -> handleRouterAction(action, player);
            case GuiSyncPayload.TYPE_SERVER -> handleServerAction(action, player);
            case GuiSyncPayload.TYPE_CORE -> {
                ServerRackBlockEntity rack = ServerRackBlock.getRack(level, action.pos());
                if (rack == null) return;
                int index = RackLayout.deviceIndex(action.slot(), action.sub());
                ItemStack stack = rack.getDevice(index);
                if (RackDevices.kindOf(stack) != RackDevices.DeviceKind.CORE) return;
                if (action.action() == 2) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_CORE, action.pos(), action.slot(), action.sub(), "", null);
                    return;
                }
                if (action.action() == 1) {
                    boolean transit = !DeviceConfig.getTransit(stack);
                    DeviceConfig.setTransit(stack, transit);
                    rack.markChanged();
                    NetworkData.broadcast(level);
                    sendDevice(player, level, GuiSyncPayload.TYPE_CORE, action.pos(), action.slot(), action.sub(),
                            "Internet transit " + (transit ? "enabled (default route advertised via BGP)"
                                    : "disabled (no real-Internet exit via this core)"), null);
                    return;
                }
                List<String> v = pad(action.values(), 2);
                int asn = parseAsn(v.get(0));
                String prefix = v.get(1).trim();
                if (asn <= 0 || !Ipv4Util.isValidCidr(prefix)) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_CORE, action.pos(), action.slot(), action.sub(),
                            "Invalid ASN or IPv4 prefix", v);
                    return;
                }
                if (!Ipv4Util.isAnnounceable(prefix)) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_CORE, action.pos(), action.slot(), action.sub(),
                            "Prefix " + prefix + " cannot be announced (0.0.0.0, /0 and special-use ranges are forbidden)", v);
                    return;
                }
                if (!IspRegistryData.get(level).isValidProvider(asn, prefix)) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_CORE, action.pos(), action.slot(), action.sub(),
                            "AS" + asn + " / " + prefix + " is not registered in RIR", v);
                    return;
                }
                DeviceConfig.setAsn(stack, asn);
                DeviceConfig.setPrefix(stack, prefix);
                rack.markChanged();
                NetworkData.broadcast(level);
                sendDevice(player, level, GuiSyncPayload.TYPE_CORE, action.pos(), action.slot(), action.sub(), "Saved", null);
            }
            case GuiSyncPayload.TYPE_EDGE -> {
                ServerRackBlockEntity rack = ServerRackBlock.getRack(level, action.pos());
                if (rack == null) return;
                int index = RackLayout.deviceIndex(action.slot(), action.sub());
                ItemStack stack = rack.getDevice(index);
                if (RackDevices.kindOf(stack) != RackDevices.DeviceKind.EDGE) return;
                if (action.action() == 2) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(), "", null);
                    return;
                }
                List<String> v = pad(action.values(), 2);
                String pool = v.get(0).trim();
                String sharedIp = v.get(1).trim();
                boolean poolOk = pool.isEmpty() || Ipv4Util.parseCidr(pool) != null;
                boolean sharedOk = sharedIp.isEmpty() || Ipv4Util.parseIp(sharedIp) >= 0;
                if (!poolOk) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(),
                            "Invalid subscriber IPv4 pool (CIDR like 203.114.0.0/24)", v);
                    return;
                }
                if (!sharedOk) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(),
                            "Invalid shared IPv4 address (e.g. 203.114.0.1)", v);
                    return;
                }
                if (pool.isEmpty() && sharedIp.isEmpty()) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(),
                            "Configure an IPv4 pool and/or a shared CGNAT IPv4 address", v);
                    return;
                }
                NetworkData netData = NetworkData.get(level);
                NetworkEndpoint edge = new NetworkEndpoint(Kind.EDGE_FIBER, action.pos(),
                        RackDevices.encodeFiberPort(RackLayout.deviceIndex(action.slot(), action.sub()), 0));
                List<NetworkEndpoint> cores = NetworkEngine.coresForEdge(level, netData, edge);
                if (cores.isEmpty()) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(),
                            "Link this Edge Router to a configured Core Router with a fiber cable first (BGP uplink)", v);
                    return;
                }
                if (!pool.isEmpty()) {
                    Ipv4Util.Cidr poolCidr = Ipv4Util.parseCidr(pool);
                    if (!NetworkEngine.edgeCoversPrefix(level, netData, edge, poolCidr)) {
                        sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(),
                                "Pool " + pool + " is outside every prefix routed via BGP at this Edge's Core Router "
                                        + "(use the AS prefix registered in RIR or a BGP-learned prefix)", v);
                        return;
                    }
                }
                if (!sharedIp.isEmpty()) {
                    long ip = Ipv4Util.parseIp(sharedIp);
                    if (!NetworkEngine.edgeCoversIp(level, netData, edge, ip)) {
                        sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(),
                                "Shared IP " + sharedIp + " is outside every prefix routed via BGP at this Edge's Core Router", v);
                        return;
                    }
                }
                DeviceConfig.setPool(stack, pool);
                DeviceConfig.setSharedIp(stack, sharedIp);
                rack.markChanged();
                NetworkData.broadcast(level);
                sendDevice(player, level, GuiSyncPayload.TYPE_EDGE, action.pos(), action.slot(), action.sub(), "Saved", null);
            }
            case GuiSyncPayload.TYPE_OLT -> {
                ServerRackBlockEntity rack = ServerRackBlock.getRack(level, action.pos());
                if (rack == null) return;
                int index = RackLayout.deviceIndex(action.slot(), action.sub());
                ItemStack stack = rack.getDevice(index);
                if (RackDevices.kindOf(stack) != RackDevices.DeviceKind.OLT) return;
                if (action.action() == 1) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_OLT, action.pos(), action.slot(), action.sub(), "", null);
                    return;
                }
                if (action.action() != 0) {
                    sendDevice(player, level, GuiSyncPayload.TYPE_OLT, action.pos(), action.slot(), action.sub(), "", null);
                    return;
                }
                List<String> v = pad(action.values(), 4);
                int[] parsed = new int[4];
                for (int i = 0; i < 4; i++) {
                    try {
                        parsed[i] = Integer.parseInt(v.get(i).trim());
                    } catch (NumberFormatException e) {
                        sendDevice(player, level, GuiSyncPayload.TYPE_OLT, action.pos(), action.slot(), action.sub(),
                                "Invalid number for port " + (i + 1) + " (use -1, 0 or Mbps)", v);
                        return;
                    }
                    if (parsed[i] < -1 || parsed[i] > 10_000_000) {
                        sendDevice(player, level, GuiSyncPayload.TYPE_OLT, action.pos(), action.slot(), action.sub(),
                                "Port " + (i + 1) + ": value must be -1 (unlimited), 0 (disabled) or positive Mbps", v);
                        return;
                    }
                }
                for (int i = 0; i < 4; i++) DeviceConfig.setOltPortLimit(stack, i, parsed[i]);
                rack.markChanged();
                NetworkData.broadcast(level);
                sendDevice(player, level, GuiSyncPayload.TYPE_OLT, action.pos(), action.slot(), action.sub(), "Saved", null);
            }
            case GuiSyncPayload.TYPE_SWITCH -> sendSwitch(player, level, action.pos(), action.slot(), "");
            case GuiSyncPayload.TYPE_MANAGED_SWITCH -> handleManagedSwitchAction(action, player);
        }
    }

    private static void sendRir(ServerPlayer player, Level level, String message, List<String> values) {
        List<String> lines = new ArrayList<>();
        List<IspRegistryData.IspEntry> entries = IspRegistryData.get(level).entries();
        if (entries.isEmpty()) {
            lines.add("No providers registered yet.");
        } else {
            for (IspRegistryData.IspEntry e : entries) {
                String owner = e.ownerName() == null || e.ownerName().isEmpty() ? "" : "  (owner: " + e.ownerName() + ")";
                lines.add(String.format("%-6s %-18s %s%s", "AS" + e.asn(), e.prefix(), e.name(), owner));
            }
        }
        PacketDistributor.sendToPlayer(player, new GuiSyncPayload(GuiSyncPayload.TYPE_RIR, BlockPos.ZERO, 0, 0,
                lines, values, message));
    }

    private static void sendRouter(ServerPlayer player, Level level, BlockPos pos, String message) {
        List<String> lines = new ArrayList<>();
        NetworkData net = NetworkData.get(level);
        BlockPos ontPos = NetworkEngine.routerOnt(net, pos);
        boolean online = false;
        String wanIp = null;
        if (ontPos != null) {
            online = NetworkEngine.ontOnline(level, net, ontPos);
            wanIp = NetworkEngine.ontLease(level, net, ontPos);
        }
        int wanLimit = ontPos != null ? NetworkEngine.ontSpeedLimitMbps(level, net, ontPos) : -1;
        lines.add("WAN: " + (ontPos != null ? "ONT " + ontPos.toShortString() : "no link")
                + " | Public IP: " + (wanIp == null ? "none" : wanIp) + " | Internet: " + (online ? "UP" : "DOWN")
                + (ontPos != null ? " | Speed: " + limitText(wanLimit) : ""));
        RouterBlockEntity be = level.getBlockEntity(pos) instanceof RouterBlockEntity router ? router : null;
        String subnet = be != null ? be.getLanSubnet() : "192.168.1.1/24";
        List<NetworkEngine.LanDevice> devices = NetworkEngine.routerLanDevices(level, net, pos);
        List<RouterBlockEntity.PortForward> forwards = be != null ? be.getForwards() : List.of();
        lines.add("LAN devices: " + devices.size() + " | Port forwards: " + forwards.size());
        List<String> trustedNames = be != null ? new ArrayList<>(be.trusted().values()) : List.of();
        lines.add("Owner: " + (be == null || be.ownerName().isEmpty() ? "unclaimed" : be.ownerName())
                + " | Trusted: " + (trustedNames.isEmpty() ? "none" : String.join(", ", trustedNames)));
        lines.add("WiFi: " + (be != null ? be.wifiSsid() : "-") + " | Radius: 64 blocks | Security: "
                + (be != null && be.hasWifiPassword() ? "WPA2/Argon2id" : "OPEN (no password)"));
        lines.add("WiFi clients: " + net.wifiDevicesFor(pos).size());
        RouterBlockEntity.PortForward sshForward = null;
        for (RouterBlockEntity.PortForward f : forwards) {
            if (f.lanPort() != 22) continue;
            for (NetworkEngine.LanDevice d : devices) {
                if (d.key().equals(f.deviceKey()) && d.endpoint().kind() == Kind.SERVER) {
                    sshForward = f;
                    break;
                }
            }
            if (sshForward != null) break;
        }
        if (sshForward != null && wanIp != null) {
            String sshCmd = "ssh " + (sshForward.wanPort() == 22 ? "" : "-p " + sshForward.wanPort() + " ") + "root@" + wanIp;
            lines.add("Connect: " + sshCmd + " (WAN " + sshForward.wanPort() + " -> " + sshForward.deviceLabel()
                    + ":" + sshForward.lanPort() + ")");
        } else if (forwards.isEmpty()) {
            lines.add("Default: WAN closed; SSH 22 is NOT exposed unless a forward rule is added");
        } else if (wanIp == null) {
            lines.add("Forward needs a WAN IP (link ONT/Edge/Core ISP uplink first)");
        } else {
            lines.add("No SSH forward to a server: add WAN 22 -> LAN 22 -> Server");
        }
        List<String> values = new ArrayList<>();
        values.add(subnet);
        values.add(String.valueOf(devices.size()));
        for (int i = 0; i < devices.size(); i++) {
            NetworkEngine.LanDevice d = devices.get(i);
            values.add((i + 1) + "|" + d.label() + "|" + d.ipv4() + "|" + String.join("; ", d.services()));
        }
        values.add(String.valueOf(forwards.size()));
        for (RouterBlockEntity.PortForward f : forwards) {
            String targetIp = "";
            for (NetworkEngine.LanDevice d : devices) {
                if (d.key().equals(f.deviceKey())) {
                    targetIp = d.ipv4();
                    break;
                }
            }
            values.add(f.wanPort() + "|" + f.deviceLabel() + "|" + f.lanPort() + "|"
                    + (wanIp == null ? "" : wanIp) + "|" + targetIp);
        }
        values.add(be != null ? be.ownerName() : "");
        values.add(be != null && be.hasWifiPassword() ? "1" : "0");
        values.add(be != null ? be.wifiSsid() : "");
        PacketDistributor.sendToPlayer(player, new GuiSyncPayload(GuiSyncPayload.TYPE_ROUTER, pos, 0, 0, lines, values, message));
    }

    private static void sendDevice(ServerPlayer player, Level level, int type, BlockPos rackPos, int slot, int sub,
                                   String message, List<String> overrideValues) {
        ServerRackBlockEntity rack = ServerRackBlock.getRack(level, rackPos);
        if (rack == null) return;
        ItemStack stack = rack.getDevice(RackLayout.deviceIndex(slot, sub));
        RackDevices.DeviceKind kind = RackDevices.kindOf(stack);
        if (kind == null) return;
        NetworkData net = NetworkData.get(level);
        int port = RackDevices.encodeFiberPort(RackLayout.deviceIndex(slot, sub), 0);
        List<String> lines = new ArrayList<>();
        List<String> values = new ArrayList<>();
        switch (kind) {
            case CORE -> {
                NetworkEndpoint core = new NetworkEndpoint(Kind.CORE_FIBER, rackPos, port);
                int asn = DeviceConfig.getAsn(stack);
                String prefix = DeviceConfig.getPrefix(stack);
                boolean transit = DeviceConfig.getTransit(stack);
                boolean valid = asn > 0 && IspRegistryData.get(level).isValidProvider(asn, prefix);
                lines.add("Configured: " + (valid ? "AS" + asn + " " + prefix : "not registered in RIR"));
                lines.add("Internet transit (real Internet uplink): " + (transit ? "ON" : "OFF")
                        + " (BGP default route 0.0.0.0/0)");
                lines.add("Uplink to Edge: " + NetworkEngine.coreUplinks(level, net, core).size() + " fiber link(s)");
                List<BgpRouting.CoreInfo> peers = BgpRouting.peers(level, net, core);
                lines.add("BGP peers (Core Router fiber links): " + (peers.isEmpty() ? "none" : peers.size()));
                for (BgpRouting.CoreInfo peer : peers) {
                    boolean up = valid && peer.valid();
                    lines.add("  peer @" + peer.pos().toShortString() + " bay " + (peer.deviceIndex() + 1)
                            + (peer.valid() ? " AS" + peer.asn() + " " + peer.prefix() : " (not configured)")
                            + " - session " + (up ? "UP" : "DOWN"));
                }
                lines.add("BGP RIB:");
                if (!valid) {
                    lines.add("  (configure ASN + prefix registered in RIR first)");
                } else {
                    for (BgpRouting.Route route : BgpRouting.routes(level, net, core)) {
                        lines.add("  " + route.origin().prefix() + " via " + BgpRouting.formatAsPath(route.asPath())
                                + (route.isLocal() ? "" : " next-hop @" + route.nextHop().pos().toShortString())
                                + (route.origin().transit() ? " [transit]" : ""));
                    }
                }
                BgpRouting.CoreInfo transitCore = valid ? BgpRouting.transitCore(level, net, core) : null;
                lines.add("Real Internet exit: " + (transitCore == null ? "DOWN" : "UP via AS" + transitCore.asn()));
                List<String> base = overrideValues != null ? new ArrayList<>(overrideValues)
                        : new ArrayList<>(List.of(asn > 0 ? String.valueOf(asn) : "", prefix));
                while (base.size() < 2) base.add("");
                base.add(transit ? "1" : "0");
                while (base.size() < 3) base.add("0");
                values = base;
            }
            case EDGE -> {
                NetworkEndpoint edge = new NetworkEndpoint(Kind.EDGE_FIBER, rackPos, port);
                boolean coreUp = NetworkEngine.edgeHasCoreUplink(level, net, edge);
                Ipv4Util.Cidr pool = NetworkEngine.edgePool(level, edge);
                String sharedIp = NetworkEngine.edgeSharedIp(level, edge);
                List<NetworkEndpoint> cores = NetworkEngine.coresForEdge(level, net, edge);
                lines.add("Core uplink: " + (coreUp ? "UP" : "no link to a configured Core Router"));
                if (!cores.isEmpty()) {
                    StringBuilder coreDesc = new StringBuilder();
                    for (NetworkEndpoint c : cores) {
                        BgpRouting.CoreInfo info = BgpRouting.coreInfo(level, c);
                        if (info == null) continue;
                        if (coreDesc.length() > 0) coreDesc.append(", ");
                        coreDesc.append("AS").append(info.asn()).append(" ").append(info.prefix())
                                .append(info.valid() ? "" : " (invalid)");
                    }
                    lines.add("BGP uplink: " + (coreDesc.length() == 0 ? "none" : coreDesc));
                    if (pool != null) {
                        Ipv4Util.Cidr pc = pool;
                        boolean ok = NetworkEngine.edgeCoversPrefix(level, net, edge, pc);
                        lines.add("Pool in BGP table: " + (ok ? "yes (routed)" : "NO - outside every routed prefix"));
                    }
                }
                lines.add("Subscriber pool: " + (pool == null ? "not configured" : stackPool(stack)));
                lines.add("Shared IPv4 (CGNAT): " + (sharedIp == null ? "disabled" : sharedIp));
                lines.add("Status: " + (coreUp && (pool != null || sharedIp != null) ? "ACTIVE" : "DOWN"));
                lines.add("");
                lines.add("Subscriber leases:");
                lines.addAll(NetworkEngine.edgeLeases(level, net, edge));
                values = overrideValues != null ? overrideValues : List.of(DeviceConfig.getPool(stack), DeviceConfig.getSharedIp(stack));
            }
            case OLT -> {
                NetworkEndpoint olt = new NetworkEndpoint(Kind.OLT_FIBER, rackPos, port);
                NetworkEndpoint edge = NetworkEngine.findEdgeForOlt(level, net, olt);
                lines.add("Edge uplink: " + (edge == null ? "none" : edge.pos().toShortString()));
                lines.add("Edge status: " + (edge != null && NetworkEngine.edgeOnline(level, net, edge) ? "UP" : "DOWN"));
                int[] limits = DeviceConfig.getOltPortLimits(stack);
                lines.add("");
                lines.add("Port speed limits (Mbps; -1 = unlimited, 0 = disabled):");
                for (int fp = 0; fp < 4; fp++) {
                    String lim = limits[fp] < 0 ? "unlimited" : (limits[fp] == 0 ? "DISABLED" : limits[fp] + " Mbps");
                    lines.add("  port " + (fp + 1) + ": " + lim);
                }
                lines.add("");
                lines.add("Connected ONTs:");
                int deviceIndex = RackLayout.deviceIndex(slot, sub);
                boolean anyOnt = false;
                for (int fp = 0; fp < 4; fp++) {
                    NetworkEndpoint portEp = new NetworkEndpoint(Kind.OLT_FIBER, rackPos,
                            RackDevices.encodeFiberPort(deviceIndex, fp));
                    for (NetworkEndpoint ont : net.partnersOf(portEp)) {
                        if (ont.kind() != Kind.ONT_FIBER) continue;
                        anyOnt = true;
                        boolean up = limits[fp] != 0 && NetworkEngine.ontOnline(level, net, ont.pos());
                        lines.add("  port " + (fp + 1) + " -> ONT at " + ont.pos().toShortString() + " -> " + (up ? "UP" : "DOWN"));
                    }
                }
                if (!anyOnt) lines.add("No ONTs connected");
                if (overrideValues != null) {
                    values = overrideValues;
                } else {
                    values = new ArrayList<>();
                    for (int limit : limits) values.add(String.valueOf(limit));
                }
            }
        }
        PacketDistributor.sendToPlayer(player, new GuiSyncPayload(type, rackPos, slot, sub, lines, values, message));
    }

    private static String stackPool(ItemStack stack) {
        return DeviceConfig.getPool(stack);
    }

    private static void handleRouterAction(GuiActionPayload action, ServerPlayer player) {
        Level level = player.level();
        if (!(level.getBlockEntity(action.pos()) instanceof RouterBlockEntity be)) return;
        if (be.owner() == null) {
            be.setOwner(player.getUUID(), player.getGameProfile().getName());
            be.markChanged();
        }
        if (!be.canControl(player.getUUID())) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.router_access_denied",
                    be.ownerName().isEmpty() ? "another player" : be.ownerName())
                    .withStyle(net.minecraft.ChatFormatting.RED), true);
            return;
        }
        switch (action.action()) {
            case 0 -> {
                List<String> v = pad(action.values(), 1);
                String subnet = v.get(0).trim();
                if (Ipv4Util.parseCidr(subnet) == null) {
                    sendRouter(player, level, action.pos(), "Invalid LAN subnet (use CIDR like 192.168.1.1/24)");
                    return;
                }
                be.setLanSubnet(subnet);
                NetworkData.broadcast(level);
                sendRouter(player, level, action.pos(), "Saved");
            }
            case 1 -> {
                List<String> v = pad(action.values(), 3);
                int wanPort = parseInt(v.get(0));
                int deviceNum = parseInt(v.get(1));
                int lanPort = parseInt(v.get(2));
                List<NetworkEngine.LanDevice> devices = NetworkEngine.routerLanDevices(level, NetworkData.get(level), action.pos());
                if (deviceNum < 1 || deviceNum > devices.size()) {
                    sendRouter(player, level, action.pos(), "Invalid device number (see device list)");
                    return;
                }
                if (wanPort < 1 || wanPort > 65535 || lanPort < 1 || lanPort > 65535) {
                    sendRouter(player, level, action.pos(), "Ports must be 1..65535");
                    return;
                }
                NetworkEngine.LanDevice target = devices.get(deviceNum - 1);
                if (lanPort == 22 && target.endpoint().kind() == Kind.SERVER) {
                    ServerData sd = NetworkEngine.serverDataAt(level, target.endpoint());
                    if (sd == null || !sd.hasSshPassword()) {
                        sendRouter(player, level, action.pos(), "SSH root password is not set on this server");
                        return;
                    }
                }
                String error = be.addForward(wanPort, target.key(), target.label(), lanPort);
                if (error != null) {
                    sendRouter(player, level, action.pos(), error);
                    return;
                }
                sendRouter(player, level, action.pos(), "Forward added: WAN " + wanPort + " -> " + target.label() + ":" + lanPort);
            }
            case 2 -> {
                List<String> v = pad(action.values(), 1);
                int wanPort = parseInt(v.get(0));
                boolean removed = be.removeForward(wanPort);
                sendRouter(player, level, action.pos(), removed ? "Forward removed for WAN port " + wanPort : "No forward on WAN port " + wanPort);
            }
            case 3 -> sendRouter(player, level, action.pos(), "");
            case 4 -> {
                List<String> v = pad(action.values(), 1);
                String name = v.get(0).trim();
                if (name.isEmpty()) {
                    sendRouter(player, level, action.pos(), "Enter a player name");
                    return;
                }
                ServerPlayer online = player.server.getPlayerList().getPlayerByName(name);
                java.util.UUID uuid = null;
                String resolved = name;
                if (online != null) {
                    uuid = online.getUUID();
                    resolved = online.getGameProfile().getName();
                } else {
                    var profile = player.server.getProfileCache().get(name);
                    if (profile.isPresent()) {
                        GameProfile gp = profile.get();
                        uuid = gp.getId();
                        resolved = gp.getName();
                    }
                }
                if (uuid == null) {
                    sendRouter(player, level, action.pos(), "Player not found: " + name);
                    return;
                }
                be.trust(uuid, resolved);
                be.markChanged();
                sendRouter(player, level, action.pos(), "Trusted " + resolved);
            }
            case 5 -> {
                List<String> v = pad(action.values(), 1);
                String name = v.get(0).trim();
                boolean removed = be.untrustByName(name);
                if (removed) be.markChanged();
                sendRouter(player, level, action.pos(), removed ? "Removed " + name + " from trust" : "Not trusted: " + name);
            }
            case 6 -> {
                List<String> v = pad(action.values(), 1);
                String password = v.get(0);
                if (password.isEmpty()) {
                    be.setWifiPasswordHash("");
                    be.markChanged();
                    NetworkData.disconnectWifiRouter(level, action.pos());
                    sendRouter(player, level, action.pos(), "WiFi password cleared (open network)");
                } else {
                    be.setWifiPasswordHash(PasswordHasher.hash(password));
                    be.markChanged();
                    NetworkData.disconnectWifiRouter(level, action.pos());
                    sendRouter(player, level, action.pos(),
                            "WiFi password hashed with Argon2id (" + PasswordHasher.algorithmLabel() + ")");
                }
            }
            default -> sendRouter(player, level, action.pos(), "");
        }
    }

    private static void handleServerAction(GuiActionPayload action, ServerPlayer player) {
        Level level = player.level();
        ServerData data = loadServerData(level, action.pos(), action.slot());
        if (data == null) return;
        if (data.owner() == null) {
            data.setOwner(player.getUUID(), player.getGameProfile().getName());
            saveServerData(level, action.pos(), action.slot(), data);
        }
        if (!data.canControl(player.getUUID())) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.server_access_denied")
                    .withStyle(net.minecraft.ChatFormatting.RED), true);
            return;
        }
        boolean mounted = level.getBlockState(action.pos()).getBlock() instanceof ServerRackBlock;
        switch (action.action()) {
            case 0 -> sendServer(player, level, action.pos(), action.slot(), "");
            case 1 -> {
                NetworkData netData = NetworkData.get(level);
                if (data.isOn()) {
                    data.setOn(false);
                    saveServerData(level, action.pos(), action.slot(), data);
                    ServerResourceManager.leave(level, action.pos(), action.slot());
                    level.playSound(null, action.pos(), net.minecraft.sounds.SoundEvents.LEVER_CLICK,
                            net.minecraft.sounds.SoundSource.BLOCKS, 0.7f, 0.6f);
                    player.displayClientMessage(Component.translatable("message.create_datacenters.powered_off"), true);
                    sendServer(player, level, action.pos(), action.slot(), "Server powered off");
                } else {
                    if (mounted && !netData.isRackPowered(level, action.pos())) {
                        player.displayClientMessage(Component.translatable("message.create_datacenters.no_power")
                                .withStyle(net.minecraft.ChatFormatting.RED), false);
                        level.playSound(null, action.pos(), net.minecraft.sounds.SoundEvents.DISPENSER_FAIL,
                                net.minecraft.sounds.SoundSource.BLOCKS, 0.6f, 1.2f);
                        sendServer(player, level, action.pos(), action.slot(), "No power - connect rack to generator");
                        return;
                    }
                    data.setOn(true);
                    saveServerData(level, action.pos(), action.slot(), data);
                    if (level instanceof ServerLevel sl) {
                        ServerResourceManager.Result rr = ServerResourceManager.registerAndEnforce(sl, action.pos(), action.slot(), data);
                        if (rr.culpritKilled()) {
                            level.playSound(null, action.pos(), net.minecraft.sounds.SoundEvents.LEVER_CLICK,
                                    net.minecraft.sounds.SoundSource.BLOCKS, 0.7f, 0.6f);
                            player.displayClientMessage(Component.translatable("message.create_datacenters.powered_off"), true);
                            sendServer(player, level, action.pos(), action.slot(), "Server powered off");
                            return;
                        }
                    }
                    level.playSound(null, action.pos(), net.minecraft.sounds.SoundEvents.LEVER_CLICK,
                            net.minecraft.sounds.SoundSource.BLOCKS, 0.7f, 1.0f);
                    boolean online = mounted ? netData.isServerMountedOnline(level, action.pos(), action.slot())
                            : netData.isStandaloneServerOnline(level, action.pos());
                    player.displayClientMessage(Component.translatable(online
                                    ? "message.create_datacenters.powered_on_net"
                                    : "message.create_datacenters.powered_on_nonet")
                            .withStyle(online ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.YELLOW), true);
                    sendServer(player, level, action.pos(), action.slot(), "Server powered on");
                }
            }
            case 2 -> {
                data.setPublicAccess(!data.isPublicAccess());
                saveServerData(level, action.pos(), action.slot(), data);
                sendServer(player, level, action.pos(), action.slot(),
                        data.isPublicAccess() ? "Public access enabled" : "Public access disabled");
            }
            case 3 -> {
                List<String> v = pad(action.values(), 1);
                String name = v.get(0).trim();
                if (name.isEmpty()) {
                    sendServer(player, level, action.pos(), action.slot(), "Enter a player name");
                    return;
                }
                ServerPlayer online = player.server.getPlayerList().getPlayerByName(name);
                java.util.UUID uuid = null;
                String resolved = name;
                if (online != null) {
                    uuid = online.getUUID();
                    resolved = online.getGameProfile().getName();
                } else {
                    var profile = player.server.getProfileCache().get(name);
                    if (profile.isPresent()) {
                        GameProfile gp = profile.get();
                        uuid = gp.getId();
                        resolved = gp.getName();
                    }
                }
                if (uuid == null) {
                    sendServer(player, level, action.pos(), action.slot(), "Player not found: " + name);
                    return;
                }
                data.trust(uuid, resolved);
                saveServerData(level, action.pos(), action.slot(), data);
                sendServer(player, level, action.pos(), action.slot(), "Trusted " + resolved);
            }
            case 4 -> {
                List<String> v = pad(action.values(), 1);
                String name = v.get(0).trim();
                boolean removed = data.untrustByName(name);
                if (removed) saveServerData(level, action.pos(), action.slot(), data);
                sendServer(player, level, action.pos(), action.slot(), removed ? "Removed " + name + " from trust" : "Not trusted: " + name);
            }
            case 6 -> {
                if (mounted) {
                    sendServer(player, level, action.pos(), action.slot(), "Lid can only be opened on a standalone server");
                    return;
                }
                boolean opened = ServerBlock.openStandaloneLid(level, action.pos(), player);
                sendServer(player, level, action.pos(), action.slot(), opened ? "Lid opened" : "Lid is already open");
            }
            case 5 -> {
                List<String> v = pad(action.values(), 1);
                String password = v.get(0);
                if (password.isEmpty()) {
                    data.setSshPasswordHash("");
                    saveServerData(level, action.pos(), action.slot(), data);
                    sendServer(player, level, action.pos(), action.slot(), "SSH root password cleared");
                } else {
                    data.setSshPasswordHash(PasswordHasher.hash(password));
                    saveServerData(level, action.pos(), action.slot(), data);
                    sendServer(player, level, action.pos(), action.slot(),
                            "SSH root password hashed with Argon2id (" + PasswordHasher.algorithmLabel() + ")");
                }
            }
            default -> sendServer(player, level, action.pos(), action.slot(), "");
        }
    }

    private static List<String> pad(List<String> in, int n) {
        List<String> out = new ArrayList<>(in);
        while (out.size() < n) out.add("");
        return out;
    }

    /** Handles an SSH login attempt from a laptop terminal: resolves the target, checks power and Argon2 hash. */
    public record SshAuthOutcome(boolean success, BlockPos serverPos, int serverSlot, String message,
                                 com.createdatacenters.util.HardwareProfile hardware, ServerData data) {}

    /**
     * Server-side SSH login check. No physical distance restriction is applied: reachability is
     * decided purely by the simulated network (same LAN via a CPE router, or WAN port 22 exposed
     * through a router forward with correct BGP routing / same-AS destination).
     */
    public static SshAuthOutcome authenticateSsh(Level level, BlockPos laptopPos, String host, int port,
                                                 String user, String password) {
        if (laptopPos == null) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1, "ssh: computer not found", null, null);
        }
        net.minecraft.world.level.block.Block sourceBlock = level.getBlockState(laptopPos).getBlock();
        if (!(sourceBlock instanceof LaptopBlock || sourceBlock instanceof PcBlock)) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1, "ssh: computer not found", null, null);
        }
        if (!"root".equals(user)) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1, "Permission denied (only root can log in).", null, null);
        }
        NetworkData net = NetworkData.get(level);
        NetworkEngine.SshResolution resolution = NetworkEngine.resolveSshTarget(level, net, laptopPos, host, port);
        if (resolution.target() == null) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1,
                    resolution.error() == null ? "ssh: connection failed" : resolution.error(), null, null);
        }
        NetworkEngine.SshTarget target = resolution.target();
        ServerData data = loadServerData(level, target.pos(), target.slot());
        if (data == null) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1, "ssh: server not found at destination", null, null);
        }
        if (!data.isOn()) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1,
                    "ssh: connect to host " + host + " port " + port + ": Connection refused (server is powered off)", null, null);
        }
        if (!data.hasSshPassword()) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1,
                    "Permission denied (SSH is disabled: root password is not set on this server).", null, null);
        }
        if (!PasswordHasher.verify(password, data.sshPasswordHash())) {
            return new SshAuthOutcome(false, BlockPos.ZERO, -1, "Permission denied, please try again.", null, null);
        }
        String msg = "root@" + host + " via " + target.via() + " [" + target.label() + "]";
        return new SshAuthOutcome(true, target.pos(), target.slot(), msg,
                com.createdatacenters.util.HardwareProfile.server(data), data);
    }

    public static void handleSshAuth(SshAuthPayload payload, ServerPlayer player) {
        SshAuthOutcome outcome = authenticateSsh(player.level(), payload.laptopPos(), payload.host(),
                payload.port(), payload.user(), payload.password());
        sendSshResult(player, outcome.serverPos(), outcome.serverSlot(), outcome.success(), outcome.message(),
                outcome.hardware() == null ? com.createdatacenters.util.HardwareProfile.laptop() : outcome.hardware());
    }

    private static void sendSshResult(ServerPlayer player, BlockPos serverPos, int serverSlot, boolean success, String message) {
        sendSshResult(player, serverPos, serverSlot, success, message, com.createdatacenters.util.HardwareProfile.laptop());
    }

    private static void sendSshResult(ServerPlayer player, BlockPos serverPos, int serverSlot, boolean success, String message,
                                      com.createdatacenters.util.HardwareProfile hardware) {
        PacketDistributor.sendToPlayer(player, new SshAuthResultPayload(serverPos, serverSlot, success, message, hardware));
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Accepts both "64512" and "AS64512". */
    private static int parseAsn(String s) {
        if (s == null) return -1;
        String t = s.trim();
        if (t.length() > 2 && (t.startsWith("AS") || t.startsWith("as") || t.startsWith("As"))) t = t.substring(2);
        return parseInt(t);
    }

    /** Optional helper used by ONT right-click status. */
    public static Component ontStatus(Level level, BlockPos pos) {
        NetworkData net = NetworkData.get(level);
        boolean fiber = !net.partnersOf(new NetworkEndpoint(Kind.ONT_FIBER, pos, 0)).isEmpty();
        boolean lan = !net.partnersOf(new NetworkEndpoint(Kind.ONT_LAN, pos, 0)).isEmpty();
        String ip = NetworkEngine.ontLease(level, net, pos);
        boolean up = NetworkEngine.ontOnline(level, net, pos);
        int limit = NetworkEngine.ontSpeedLimitMbps(level, net, pos);
        return Component.translatable("message.create_datacenters.ont_status",
                fiber ? "UP" : "down", lan ? "UP" : "down", ip == null ? "-" : ip, up ? "UP" : "DOWN")
                .copy().append(Component.literal(" | Speed: " + limitText(limit)));
    }
}
