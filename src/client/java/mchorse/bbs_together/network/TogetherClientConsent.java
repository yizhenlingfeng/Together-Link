package mchorse.bbs_together.network;

import mchorse.bbs_together.TogetherSettings;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Each connection needs its own handshake, even when the checkboxes are preselected. */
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
        MinecraftClient client = MinecraftClient.getInstance();
        // The integrated server advertises Together even before the host opens it to LAN.
        return connection != null && connection == client.getNetworkHandler()
            && !client.isConnectedToLocalServer()
            && TogetherClientNetworking.canSend(TogetherServerNetwork.SERVER_HELLO);
    }

    public static boolean shouldPrompt() {
        return !prompted && choice == null && available();
    }

    public static void markPrompted() {
        prompted = true;
    }

    public static boolean requested() {
        return choice != null;
    }

    public static void enable() {
        if (!available() || choice != null || !TogetherSettings.hasRequiredConsent()) {
            return;
        }
        Session selected = new Session(connection);
        choice = selected;
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(TogetherServerNetwork.PROTOCOL_VERSION);
        buf.writeUuid(selected.id);
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_HELLO, buf);
        // Protocol 10 servers silently ignore an incompatible HELLO.
        MinecraftClient client = MinecraftClient.getInstance();
        CompletableFuture.delayedExecutor(15, TimeUnit.SECONDS)
            .execute(() -> client.execute(() -> {
                if (choice != selected || selected.accepted || connection != selected.handler) return;
                revoke();
                if (client.player != null) {
                    client.player.sendMessage(Text.translatable(
                        "bbs_together.consent.protocol_timeout", TogetherServerNetwork.PROTOCOL_VERSION), false);
                }
            }));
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
        // Revoking from settings bypasses dashboard close. Release BBS damage control before reset.
        try {
            TogetherClientNetwork.sendFilmScreen("");
        } finally {
            TogetherClientNetwork.reset();
        }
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
        final AssetTransferClient.SyncGuard syncGuard = new AssetTransferClient.SyncGuard();
        final ConcurrentHashMap<String, String> sharedDigests = new ConcurrentHashMap<>();
        final Set<String> uploadingFolders = new HashSet<>();
        boolean autoSyncScheduled;
        long lastAutoSyncMs;
        private volatile boolean accepted;

        private Session(ClientPlayNetworkHandler handler) {
            this.handler = handler;
        }

        public boolean active() {
            return accepted && choice == this && connection == this.handler;
        }
    }
}
