package mchorse.bbs_together.network;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Only consent-aware peers advertise these channels or receive session traffic. */
public final class TogetherWire {
    static final int SESSION_BYTES = 2 * Long.BYTES;
    private static final Map<ServerPlayNetworkHandler, UUID> SESSIONS = new ConcurrentHashMap<>();

    private TogetherWire() {}

    public static Identifier channel(Identifier id) {
        return Identifier.of(id.getNamespace(), "consent/" + id.getPath());
    }

    public static boolean isHandshake(Identifier id) {
        return id.equals(TogetherServerNetwork.SERVER_HELLO) || id.equals(TogetherServerNetwork.CLIENT_HELLO)
            || id.equals(TogetherServerNetwork.SERVER_CONSENT_REVOKE);
    }

    public static PacketByteBuf envelope(UUID session, PacketByteBuf payload) {
        PacketByteBuf out = PacketByteBufs.create();
        out.writeUuid(session);
        out.writeBytes(payload, payload.readerIndex(), payload.readableBytes());
        return out;
    }

    public static boolean unwrap(PacketByteBuf payload, UUID session) {
        return session != null && payload.isReadable(SESSION_BYTES) && session.equals(payload.readUuid());
    }

    public static synchronized boolean start(ServerPlayerEntity player, UUID session) {
        return SESSIONS.putIfAbsent(player.networkHandler, session) == null;
    }

    public static UUID session(ServerPlayerEntity player) {
        return player.networkHandler == null ? null : SESSIONS.get(player.networkHandler);
    }

    public static boolean active(ServerPlayerEntity player, UUID session) {
        return session != null && session.equals(session(player));
    }

    public static synchronized void clear(ServerPlayerEntity player) {
        if (player.networkHandler != null) {
            SESSIONS.remove(player.networkHandler);
        }
    }

    public static synchronized void reset() {
        SESSIONS.clear();
    }
}
