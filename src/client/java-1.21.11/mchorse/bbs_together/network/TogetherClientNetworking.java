package mchorse.bbs_together.network;

import mchorse.bbs_together.FilmChannels;
import mchorse.bbs_together.ReplayStructureRecovery;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/**
 * 1.21.11 payload networking facade. The receiver intentionally keeps the old
 * 1.20 handler lambda shape, so the 100+ business handlers remain unchanged.
 */
public final class TogetherClientNetworking
{
    private TogetherClientNetworking()
    {}

    @FunctionalInterface
    public interface Receiver
    {
        void receive(MinecraftClient client, ClientPlayNetworkHandler handler, PacketByteBuf buf, PacketSender responseSender);
    }

    public static void preRegister()
    {
        TogetherPayloads.registerAll(TogetherServerNetwork.class);
        TogetherPayloads.registerAll(FilmChannels.class);
        TogetherPayloads.ensureRegistered(ReplayStructureRecovery.getServerReplayStructureChannel());
        TogetherPayloads.ensureRegistered(ReplayStructureRecovery.getClientReplayStructureChannel());
    }

    public static void register(Identifier id, Receiver receiver)
    {
        TogetherPayloads.ensureRegistered(id);

        ClientPlayNetworking.registerGlobalReceiver(TogetherPayloads.idFor(id), (payload, context) -> {
            MinecraftClient client = context.client();
            ClientPlayNetworkHandler handler = client.getNetworkHandler();
            PacketSender responseSender = context.responseSender();
            PacketByteBuf buf = payload.asPacketByteBuf();
            try {
                TogetherClientConsent.Session session = TogetherClientConsent.session();
                if (TogetherWire.isHandshake(id) || session != null && session.handler == handler && TogetherWire.unwrap(buf, session.id)) {
                    receiver.receive(client, handler, buf, responseSender);
                }
            } finally {
                buf.release();
            }
        });
    }

    public static void send(Identifier id, PacketByteBuf buf)
    {
        TogetherPayloads.ensureRegistered(id);

        boolean handshake = TogetherWire.isHandshake(id);
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (!canSend(id) || !handshake && (session == null || session.handler != MinecraftClient.getInstance().getNetworkHandler())) {
            return;
        }
        if (!PacketSizeGuard.allow(id, buf.readableBytes())) return;
        PacketByteBuf out = handshake ? buf : TogetherWire.envelope(session.id, buf);
        try {
            ClientPlayNetworking.send(TogetherPayload.from(out, TogetherPayloads.idFor(id)));
        } finally {
            if (out != buf) out.release();
        }
    }

    public static boolean canSend(Identifier id)
    {
        return ClientPlayNetworking.canSend(TogetherWire.channel(id));
    }
}
