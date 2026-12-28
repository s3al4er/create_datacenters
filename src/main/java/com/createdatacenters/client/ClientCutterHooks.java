package com.createdatacenters.client;

import com.createdatacenters.content.network.CutCablePayload;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/** Client-side responsibility of the cable cutters: find the cable (or port) under the crosshair and send a cut request. */
@OnlyIn(Dist.CLIENT)
public final class ClientCutterHooks {
    private ClientCutterHooks() {}

    private static final double REACH = 5.0;
    private static final double CABLE_HIT_RADIUS = 0.18;

    public static boolean tryCut() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        Level level = mc.level;
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 look = mc.player.getLookAngle();
        if (look.lengthSqr() < 1e-8) return false;
        look = look.normalize();

        ClientNetwork.LinkView bestLink = null;
        Vec3 bestPoint = null;
        double bestRayDist = REACH;

        for (ClientNetwork.LinkView link : ClientNetwork.links()) {
            List<Vec3> path = CablePathCache.get(level, link);
            if (path == null || path.size() < 2) continue;
            for (int i = 0; i + 1 < path.size(); i++) {
                Vec3 p0 = path.get(i);
                Vec3 p1 = path.get(i + 1);
                Vec3 v = p1.subtract(p0);
                double c = v.lengthSqr();
                if (c < 1e-9) continue;
                Vec3 w0 = p0.subtract(eye);
                double b = look.dot(v);
                double d = look.dot(w0);
                double e = v.dot(w0);
                double denom = c - b * b;
                double t = denom < 1e-6 ? 0.0 : (e - b * d) / denom;
                t = Math.max(0.0, Math.min(1.0, t));
                Vec3 q = p0.add(v.scale(t));
                double s = Math.max(0.0, Math.min(REACH, q.subtract(eye).dot(look)));
                if (s < 0.05) continue;
                Vec3 r = eye.add(look.scale(s));
                double dist = r.distanceTo(q);
                if (dist <= CABLE_HIT_RADIUS && s < bestRayDist) {
                    bestRayDist = s;
                    bestLink = link;
                    bestPoint = q;
                }
            }
        }

        double blockDist = mc.hitResult instanceof BlockHitResult bhr ? bhr.getLocation().distanceTo(eye) : Double.MAX_VALUE;

        if (bestLink != null && bestRayDist <= blockDist + 0.25) {
            PacketDistributor.sendToServer(new CutCablePayload(bestLink.a(), bestLink.b(), bestPoint));
            return true;
        }

        // Fall back to clicking the port itself (useful when the cable is hidden or too close to the device).
        if (mc.hitResult instanceof BlockHitResult bhr && mc.hitResult.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = bhr.getBlockPos();
            BlockState state = level.getBlockState(pos);
            NetworkEndpoint endpoint = NetworkHelper.resolveLanEndpoint(level, state, pos, bhr.getDirection(), bhr.getLocation());
            if (endpoint == null) {
                endpoint = NetworkHelper.resolveFiberEndpoint(level, state, pos, bhr.getDirection(), bhr.getLocation());
            }
            if (endpoint == null) {
                endpoint = NetworkHelper.resolveHdmiEndpoint(level, state, pos, bhr.getDirection(), bhr.getLocation());
            }
            if (endpoint == null) {
                endpoint = NetworkHelper.resolveUsbEndpoint(level, state, pos, bhr.getDirection(), bhr.getLocation());
            }
            if (endpoint == null) {
                endpoint = NetworkHelper.resolvePowerEndpoint(level, state, pos, bhr.getDirection(), bhr.getLocation());
            }
            if (endpoint != null) {
                for (ClientNetwork.LinkView link : ClientNetwork.links()) {
                    if (link.a().equals(endpoint) || link.b().equals(endpoint)) {
                        PacketDistributor.sendToServer(new CutCablePayload(link.a(), link.b(), bhr.getLocation()));
                        return true;
                    }
                }
            }
        }

        mc.player.displayClientMessage(Component.translatable("message.create_datacenters.no_cable_to_cut"), true);
        return false;
    }
}
