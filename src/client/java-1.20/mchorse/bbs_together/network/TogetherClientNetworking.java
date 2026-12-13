package mchorse.bbs_together.network;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/**
 * Thin 1.20 networking facade. The 1.21.11 build replaces this class with a
 * payload-based overlay, keeping the same handler lambda shape so the business
 * handlers can stay on {@link PacketByteBuf}.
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
        /* 1.20's networking API registers channels on first use. */
    }

    public static void register(Identifier id, Receiver receiver)
    {
        ClientPlayNetworking.registerGlobalReceiver(TogetherWire.channel(id), (client, handler, buf, responseSender) -> {
            TogetherClientConsent.Session session = TogetherClientConsent.session();
            if (TogetherWire.isHandshake(id) || session != null && session.handler == handler && TogetherWire.unwrap(buf, session.id)) {
                receiver.receive(client, handler, buf, responseSender);
            }
        });
    }

    public static void send(Identifier id, PacketByteBuf buf)
    {
        boolean handshake = TogetherWire.isHandshake(id);
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (!canSend(id) || !handshake && (session == null || session.handler != MinecraftClient.getInstance().getNetworkHandler())) {
            return;
        }
        if (!PacketSizeGuard.allow(id, buf.readableBytes())) return;
        PacketByteBuf out = handshake ? buf : TogetherWire.envelope(session.id, buf);
        ClientPlayNetworking.send(TogetherWire.channel(id), out);
    }

    public static boolean canSend(Identifier id)
    {
        return ClientPlayNetworking.canSend(TogetherWire.channel(id));
    }
}
