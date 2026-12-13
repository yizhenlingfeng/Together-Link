package mchorse.bbs_together.network;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.PacketByteBuf;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** The player's choice and all transfer permissions belong to one play connection. */
public final class TogetherClientConsent {
    private static volatile ClientPlayNetworkHandler connection;
    private static volatile Session choice;
    private static boolean prompted;

    private TogetherClientConsent() {}

    static void join(ClientPlayNetworkHandler handler) {
        connection = handler;
        prompted = false;
    }

    public static boolean available() {
        return connection != null && connection == MinecraftClient.getInstance().getNetworkHandler()
            && TogetherClientNetworking.canSend(TogetherServerNetwork.SERVER_HELLO);
    }

    public static boolean firstPrompt() {
        if (prompted || !available()) {
            return false;
        }
        prompted = true;
        return true;
    }

    public static boolean requested() {
        return choice != null;
    }

    public static void enable() {
        if (!available() || choice != null) {
            return;
        }
        Session selected = new Session(connection);
        choice = selected;
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(TogetherServerNetwork.PROTOCOL_VERSION);
        buf.writeUuid(selected.id);
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_HELLO, buf);
    }

    static Session accept(ClientPlayNetworkHandler handler, UUID id) {
        Session selected = choice;
        if (selected == null || selected.handler != handler || !selected.id.equals(id)) {
            return null;
        }
        synchronized (selected) {
            if (choice != selected || selected.accepted) {
                return null;
            }
            selected.accepted = true;
        }
        return selected;
    }

    public static Session session() {
        Session selected = choice;
        return selected != null && selected.active() ? selected : null;
    }

    public static void revoke() {
        Session selected = choice;
        if (selected == null) {
            return;
        }
        TogetherClientNetwork.reset();
        if (connection == MinecraftClient.getInstance().getNetworkHandler()) {
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeUuid(selected.id);
            TogetherClientNetworking.send(TogetherServerNetwork.SERVER_CONSENT_REVOKE, buf);
        }
    }

    static void clearChoice() {
        Session selected = choice;
        if (selected != null) {
            synchronized (selected) {
                choice = null;
            }
        }
    }

    static void disconnect() {
        connection = null;
        TogetherClientNetwork.reset();
    }

    public static final class Session {
        final UUID id = UUID.randomUUID();
        final ClientPlayNetworkHandler handler;
        final AtomicBoolean inventoryInFlight = new AtomicBoolean();
        final AtomicBoolean inventoryDirty = new AtomicBoolean();
        final AtomicBoolean filmInventoryInFlight = new AtomicBoolean();
        private volatile boolean accepted;

        private Session(ClientPlayNetworkHandler handler) {
            this.handler = handler;
        }

        public boolean active() {
            return accepted && choice == this && connection == this.handler;
        }
    }
}
