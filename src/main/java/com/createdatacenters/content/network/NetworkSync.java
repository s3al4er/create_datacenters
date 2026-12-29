package com.createdatacenters.content.network;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.isp.GuiActionPayload;
import com.createdatacenters.content.isp.GuiSyncPayload;
import com.createdatacenters.dcos.DcosActionPayload;
import com.createdatacenters.dcos.DcosClosePayload;
import com.createdatacenters.dcos.DcosInputPayload;
import com.createdatacenters.dcos.DcosOpenPayload;
import com.createdatacenters.dcos.DcosScreenPayload;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.dcos.ScriptResourceManager;
import com.createdatacenters.dcos.ServerResourceManager;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Registers the link-sync payload and re-sends links when a player joins. */
public final class NetworkSync {
    private NetworkSync() {}

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(NetworkSyncPayload.TYPE, NetworkSyncPayload.STREAM_CODEC, NetworkSync::handle);
        registrar.playToClient(GuiSyncPayload.TYPE, GuiSyncPayload.STREAM_CODEC, NetworkSync::handleGuiSync);
        registrar.playToClient(SshAuthResultPayload.TYPE, SshAuthResultPayload.STREAM_CODEC, NetworkSync::handleSshResult);
        registrar.playToServer(GuiActionPayload.TYPE, GuiActionPayload.STREAM_CODEC, NetworkSync::handleGuiAction);
        registrar.playToServer(SshAuthPayload.TYPE, SshAuthPayload.STREAM_CODEC, NetworkSync::handleSshAuth);
        registrar.playToServer(CutCablePayload.TYPE, CutCablePayload.STREAM_CODEC, NetworkSync::handleCutCable);
        registrar.playToClient(DcosScreenPayload.TYPE, DcosScreenPayload.STREAM_CODEC, NetworkSync::handleDcosScreen);
        registrar.playToServer(DcosOpenPayload.TYPE, DcosOpenPayload.STREAM_CODEC, NetworkSync::handleDcosOpen);
        registrar.playToServer(DcosClosePayload.TYPE, DcosClosePayload.STREAM_CODEC, NetworkSync::handleDcosClose);
        registrar.playToServer(DcosInputPayload.TYPE, DcosInputPayload.STREAM_CODEC, NetworkSync::handleDcosInput);
        registrar.playToServer(DcosActionPayload.TYPE, DcosActionPayload.STREAM_CODEC, NetworkSync::handleDcosAction);
    }

    private static void handle(NetworkSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> com.createdatacenters.client.ClientNetwork.setLinks(payload.flat(), payload.via(),
                payload.onlineLaptops(), payload.onlineServers(), payload.internetLaptops(), payload.internetServers()));
    }

    private static void handleGuiSync(GuiSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> com.createdatacenters.client.ClientGuiHooks.handle(payload));
    }

    private static void handleGuiAction(GuiActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                com.createdatacenters.content.network.NetworkGui.handleAction(payload, player);
            }
        });
    }

    private static void handleSshAuth(SshAuthPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                com.createdatacenters.content.network.NetworkGui.handleSshAuth(payload, player);
            }
        });
    }

    private static void handleSshResult(SshAuthResultPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> com.createdatacenters.client.ClientSshHooks.handle(payload));
    }

    private static void handleCutCable(CutCablePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                com.createdatacenters.content.network.CableCutting.handle(payload, player);
            }
        });
    }

    private static void handleDcosScreen(DcosScreenPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> com.createdatacenters.client.ClientDcosHooks.handle(payload));
    }

    private static void handleDcosOpen(DcosOpenPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                DcosServerSessions.open(player, payload.laptopPos());
            }
        });
    }

    private static void handleDcosClose(DcosClosePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                DcosServerSessions.close(player, payload.laptopPos());
            }
        });
    }

    private static void handleDcosInput(DcosInputPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                DcosServerSessions.input(player, payload.laptopPos(), payload.line());
            }
        });
    }

    private static void handleDcosAction(DcosActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                DcosServerSessions.action(player, payload.laptopPos(), payload.action(), payload.keyCode(),
                        payload.codePoint(), payload.modifiers(), payload.currentInput());
            }
        });
    }

    @EventBusSubscriber(modid = CreateDatacenters.MOD_ID)
    public static final class GameEvents {
        private static int pruneTicker;
        private GameEvents() {}

        @SubscribeEvent
        public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) {
                NetworkData.pruneInvalid(player.server.overworld());
                NetworkData.broadcast(player.serverLevel());
            }
        }

        @SubscribeEvent
        public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) {
                DcosServerSessions.onLogout(player);
            }
        }

        @SubscribeEvent
        public static void onServerTick(ServerTickEvent.Post event) {
            DcosServerSessions.tick(event.getServer());
            ScriptResourceManager.tick(event.getServer());
            if (++pruneTicker >= 20) {
                pruneTicker = 0;
                NetworkData.pruneInvalid(event.getServer().overworld());
            }
        }

        @SubscribeEvent
        public static void onServerStopped(ServerStoppedEvent event) {
            DcosServerSessions.onServerStopped(event.getServer());
        }
    }
}
