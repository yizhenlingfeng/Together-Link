package mchorse.bbs_together.network;

import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.utils.PermissionUtils;
import mchorse.bbs_together.compat.PlayerCompat;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Server-side offers live on the server thread and hold the bytes the player reviewed. */
public final class FilmTransferServer {
    private static final int MAX_PENDING = 64;
    private static final long MAX_PENDING_BYTES = 128L * 1024 * 1024;
    private static final int CHUNKS_PER_TRANSFER = 4;
    private static final int CHUNKS_PER_TICK = 16;
    private static final Map<UUID, Pending> PENDING = new LinkedHashMap<>();
    private static LocalReceiver localReceiver;

    private FilmTransferServer() {}

    interface LocalReceiver {
        void receive(UUID session, FilmTransferOffer offer, MapType data);
    }

    static void setLocalReceiver(LocalReceiver receiver) {
        localReceiver = receiver;
    }

    public static boolean isLocal(MinecraftServer server, ServerPlayerEntity player) {
        return !server.isDedicated() && PlayerCompat.isHost(server, player.getGameProfile());
    }

    static void register() {
        TogetherServerNetworking.register(TogetherServerNetwork.SERVER_FILM_DOWNLOAD_REQUEST, (server, player, handler, buf, reply) -> {
            UUID session = TogetherWire.session(player);
            UUID request = buf.readUuid();
            String film = buf.readString(512);
            boolean copy = buf.readBoolean();
            server.execute(() -> {
                if (TogetherWire.active(player, session)) {
                    TogetherServerNetwork.offerFilmOpen(server, player, film, request, copy);
                }
            });
        });
        TogetherServerNetworking.register(TogetherServerNetwork.SERVER_FILM_DOWNLOAD_DECISION, (server, player, handler, buf, reply) -> {
            UUID session = TogetherWire.session(player);
            UUID id = buf.readUuid();
            boolean approved = buf.readBoolean();
            String digest = approved ? buf.readString(64) : "";
            server.execute(() -> decide(server, player, session, id, approved, digest));
        });
        TogetherServerNetworking.register(TogetherServerNetwork.SERVER_COOP_READY, (server, player, handler, buf, reply) -> {
            UUID session = TogetherWire.session(player);
            long room = buf.readLong();
            UUID request = buf.readUuid();
            server.execute(() -> {
                if (TogetherWire.active(player, session)) CoopSessionManager.filmReady(server, player, room, request);
            });
        });
    }

    static void offer(MinecraftServer server, ServerPlayerEntity player, FilmTransferOffer.Purpose purpose,
                      String film, String branch, String revision, UUID request, MapType data,
                      BooleanSupplier authorize, Runnable sent) {
        offer(server, player, purpose, film, branch, revision, request, data, authorize, () -> true, sent);
    }

    static void offer(MinecraftServer server, ServerPlayerEntity player, FilmTransferOffer.Purpose purpose,
                      String film, String branch, String revision, UUID request, MapType data,
                      BooleanSupplier authorize, BooleanSupplier beforeLastChunk, Runnable sent) {
        UUID session = TogetherWire.session(player);
        if (session == null) return;

        if (data == null || !PermissionUtils.arePanelsAllowed(server, player)) {
            if (request != null) cancel(player, request, true);
            return;
        }

        UUID id = UUID.randomUUID();
        if (isLocal(server, player) && localReceiver != null) {
            if (authorize.getAsBoolean() && beforeLastChunk.getAsBoolean()) {
                sent.run();
                localReceiver.receive(session, new FilmTransferOffer(id, purpose, film, branch, revision, request, 0, ""), data.copy().asMap());
            } else if (request != null) {
                cancel(player, request, true);
            }
            return;
        }

        byte[] payload = PacketCompression.encode(DataStorageUtils.writeToBytes(data));
        if (payload.length == 0 || payload.length > FilmTransferOffer.MAX_BYTES) {
            player.sendMessage(Text.translatable("bbs_together.consent.film_too_large", film,
                FilmTransferOffer.MAX_BYTES / (1024 * 1024)), false);
            if (request != null) cancel(player, request, true);
            return;
        }
        String digest = FilmTransferOffer.digest(payload);
        FilmTransferOffer offer = new FilmTransferOffer(id, purpose, film, branch, revision, request, payload.length, digest);
        List<Pending> replaced = new ArrayList<>();
        for (Pending pending : PENDING.values()) {
            if (pending.player != player || !sameSlot(pending.offer, offer)) continue;
            if (pending.offer.digest().equals(digest) && pending.offer.revision().equals(revision)
                && pending.offer.branch().equals(branch) && request == null) return;
            replaced.add(pending);
        }
        for (Pending pending : replaced) {
            PENDING.remove(pending.offer.id());
            cancel(player, pending.offer.id(), false);
        }
        long pendingBytes = PENDING.values().stream().mapToLong(pending -> pending.offer.bytes()).sum();
        long own = PENDING.values().stream().filter(pending -> pending.player == player).count();
        if (own >= MAX_PENDING / 2 || PENDING.size() >= MAX_PENDING || pendingBytes + payload.length > MAX_PENDING_BYTES) {
            player.sendMessage(Text.translatable("bbs_together.consent.film_queue_full", film), false);
            if (request != null) cancel(player, request, true);
            return;
        }
        PENDING.put(id, new Pending(player, session, offer, payload, authorize, beforeLastChunk, sent));
        PacketByteBuf buf = PacketByteBufs.create();
        offer.write(buf);
        TogetherServerNetworking.send(player, TogetherServerNetwork.CLIENT_FILM_DOWNLOAD_OFFER, buf);
    }

    private static boolean sameSlot(FilmTransferOffer first, FilmTransferOffer second) {
        if (first.purpose().isOpen() && second.purpose().isOpen()) return true;
        return first.purpose() == second.purpose() && first.film().equals(second.film());
    }

    private static void decide(MinecraftServer server, ServerPlayerEntity player, UUID session,
                               UUID id, boolean approved, String digest) {
        Pending pending = PENDING.get(id);
        if (pending == null || pending.player != player || !pending.session.equals(session)
            || !TogetherWire.active(player, session)) return;
        if (!approved) {
            PENDING.remove(id);
            return;
        }
        if (pending.approved) return;

        if (!pending.offer.digest().equals(digest) || !pending.allowed(server, System.currentTimeMillis())) {
            PENDING.remove(id);
            cancel(player, id, false);
            return;
        }
        pending.approved = true;
        pending.expiresAt = System.currentTimeMillis() + FilmTransferOffer.REVIEW_MS;
    }

    static void tick(MinecraftServer server) {
        long now = System.currentTimeMillis();
        PENDING.values().removeIf(pending -> {
            if (!TogetherWire.active(pending.player, pending.session)) return true;
            if (pending.expiresAt > now && (pending.offer.purpose() != FilmTransferOffer.Purpose.COOP
                || pending.authorize.getAsBoolean())) return false;
            cancel(pending.player, pending.offer.id(), false);
            return true;
        });

        int remaining = CHUNKS_PER_TICK;
        for (Pending pending : List.copyOf(PENDING.values())) {
            if (remaining == 0) return;
            UUID id = pending.offer.id();
            if (!pending.approved || PENDING.get(id) != pending) continue;
            if (!pending.allowed(server, now)) {
                PENDING.remove(id);
                cancel(pending.player, id, false);
                continue;
            }

            for (int i = 0; i < CHUNKS_PER_TRANSFER && remaining > 0; i++) {
                int length = Math.min(FilmTransferOffer.CHUNK_BYTES, pending.payload.length - pending.offset);
                boolean last = pending.offset + length == pending.payload.length;
                if (last && !pending.beforeLastChunk.getAsBoolean()) {
                    PENDING.remove(id);
                    cancel(pending.player, id, false);
                    break;
                }
                PacketByteBuf buf = PacketByteBufs.create();
                buf.writeUuid(id);
                buf.writeInt(pending.offset);
                buf.writeBytes(pending.payload, pending.offset, length);
                TogetherServerNetworking.send(pending.player, TogetherServerNetwork.CLIENT_FILM_DOWNLOAD_CHUNK, buf);
                pending.offset += length;
                remaining--;
                if (last) {
                    PENDING.remove(id);
                    pending.sent.run();
                    break;
                }
            }
            if (PENDING.remove(id, pending)) PENDING.put(id, pending);
        }
    }

    static void cancel(ServerPlayerEntity player, UUID id, boolean request) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(id);
        buf.writeBoolean(request);
        TogetherServerNetworking.send(player, TogetherServerNetwork.CLIENT_FILM_DOWNLOAD_CANCEL, buf);
    }

    static void clear(ServerPlayerEntity player) {
        PENDING.values().removeIf(pending -> pending.player == player);
    }

    static void reset() {
        PENDING.clear();
    }

    private static final class Pending {
        final ServerPlayerEntity player;
        final UUID session;
        final FilmTransferOffer offer;
        final byte[] payload;
        final BooleanSupplier authorize;
        final BooleanSupplier beforeLastChunk;
        final Runnable sent;
        long expiresAt = System.currentTimeMillis() + FilmTransferOffer.REVIEW_MS;
        boolean approved;
        int offset;

        Pending(ServerPlayerEntity player, UUID session, FilmTransferOffer offer, byte[] payload,
                BooleanSupplier authorize, BooleanSupplier beforeLastChunk, Runnable sent) {
            this.player = player;
            this.session = session;
            this.offer = offer;
            this.payload = payload;
            this.authorize = authorize;
            this.beforeLastChunk = beforeLastChunk;
            this.sent = sent;
        }

        boolean allowed(MinecraftServer server, long now) {
            return expiresAt > now && TogetherWire.active(player, session)
                && PermissionUtils.arePanelsAllowed(server, player) && authorize.getAsBoolean();
        }
    }
}
