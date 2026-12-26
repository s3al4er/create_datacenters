package com.createdatacenters.client;

import com.createdatacenters.content.network.SshAuthResultPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/** Legacy SSH auth result hook (SSH now runs inside the server-side DCOS session). */
@OnlyIn(Dist.CLIENT)
public final class ClientSshHooks {
    private ClientSshHooks() {}

    public static void handle(SshAuthResultPayload payload) {
        // no-op: kept for payload compatibility
    }
}
