package mchorse.bbs_together.network;

import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.ui.framework.UIScreen;
import mchorse.bbs_together.ui.TransferConsentUi;
import mchorse.bbs_together.ui.UICoopRoomMenu;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.PacketByteBuf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Reviews film metadata on the client thread and discards unapproved chunks before buffering. */
public final class FilmTransferClient {
    private static final Map<UUID, Download> DOWNLOADS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> COPY = new ThreadLocal<>();
    private static OpenRequest openRequest;

    private FilmTransferClient() {}

    static void register() {
        FilmTransferServer.setLocalReceiver(FilmTransferClient::receiveLocal);
        TogetherClientNetworking.register(TogetherServerNetwork.CLIENT_FILM_DOWNLOAD_OFFER, (client, handler, buf, reply) -> {
            TogetherClientConsent.Session session = TogetherClientConsent.session();
            if (session == null) return;
            FilmTransferOffer offer = FilmTransferOffer.read(buf);
            client.execute(() -> review(session, offer));
        });
        TogetherClientNetworking.register(TogetherServerNetwork.CLIENT_FILM_DOWNLOAD_CHUNK, (client, handler, buf, reply) -> receiveChunk(client, buf));
        TogetherClientNetworking.register(TogetherServerNetwork.CLIENT_FILM_DOWNLOAD_CANCEL, (client, handler, buf, reply) -> {
            TogetherClientConsent.Session session = TogetherClientConsent.session();
            UUID id = buf.readUuid();
            boolean request = buf.readBoolean();
            client.execute(() -> {
                if (session != null && session.active()) cancel(id, request);
            });
        });
    }

    public static void readback(Runnable request) {
        COPY.set(true);
        try {
            request.run();
        } finally {
            COPY.remove();
        }
    }

    public static boolean open(String film, Consumer<MapType> callback) {
        TogetherClientConsent.Session session = TogetherClientConsent.session();
        if (session == null || film == null || film.isEmpty() || film.length() > 512) return false;
        boolean copy = Boolean.TRUE.equals(COPY.get());
        OpenRequest request = new OpenRequest(session, UUID.randomUUID(), film, copy, callback);
        OpenRequest previous = openRequest;
        openRequest = request;
        if (previous != null) {
            for (Download transfer : DOWNLOADS.values()) {
                if (previous.id.equals(transfer.offer.request())) discard(transfer);
            }
        }
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(request.id);
        buf.writeString(film, 512);
        buf.writeBoolean(copy);
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_FILM_DOWNLOAD_REQUEST, buf);
        return true;
    }

    static void reset() {
        DOWNLOADS.clear();
        openRequest = null;
    }

    static void cancelCoop() {
        for (Download transfer : DOWNLOADS.values()) {
            if (transfer.offer.purpose() == FilmTransferOffer.Purpose.COOP) discard(transfer);
        }
    }

    private static boolean isCurrent(TogetherClientConsent.Session session, FilmTransferOffer offer) {
        if (!session.active()) return false;
        if (offer.purpose() == FilmTransferOffer.Purpose.COOP) return CoopClient.awaitingFilm(offer);
        if (offer.purpose() == FilmTransferOffer.Purpose.CHECKOUT) return TogetherClientNetwork.isPendingCheckout(offer);
        if (!offer.purpose().isOpen()) return true;
        OpenRequest request = openRequest;
        return request != null && request.session == session && request.id.equals(offer.request())
            && request.film.equals(offer.film()) && request.copy == (offer.purpose() == FilmTransferOffer.Purpose.COPY);
    }

    private static void review(TogetherClientConsent.Session session, FilmTransferOffer offer) {
        if (!isCurrent(session, offer) || offer.bytes() <= 0 || offer.bytes() > FilmTransferOffer.MAX_BYTES
            || !offer.digest().matches("[a-f0-9]{64}")) return;
        Download transfer = new Download(session, offer);
        if (DOWNLOADS.putIfAbsent(offer.id(), transfer) != null) return;

        String key = key(offer.id());
        IKey title = TransferConsentUi.text("film_" + offer.purpose().name().toLowerCase(java.util.Locale.ROOT));
        TransferConsentUi.offer(key, title, () -> details(offer), () -> {
            if (DOWNLOADS.get(offer.id()) != transfer || !isCurrent(session, offer)) return;
            transfer.approved = true;
            decide(offer, true);
        }, () -> discard(transfer));
        // The picking room is itself an overlay, outside the dashboard.
        if (offer.purpose() == FilmTransferOffer.Purpose.COOP && UIScreen.getCurrentMenu() instanceof UICoopRoomMenu menu) {
            TransferConsentUi.showPrompt(menu.context, key);
        }
    }

    private static List<IKey> details(FilmTransferOffer offer) {
        var details = new ArrayList<IKey>();
        details.add(TransferConsentUi.text("source_server").format(TransferConsentUi.serverAddress()));
        details.add(TransferConsentUi.text("film_name").format(offer.film()));
        if (!offer.branch().isEmpty()) details.add(TransferConsentUi.text("branch").format(offer.branch()));
        if (!offer.revision().isEmpty()) details.add(TransferConsentUi.text("revision").format(offer.revision()));
        details.add(TransferConsentUi.text("bytes").format(offer.bytes()));
        details.add(TransferConsentUi.text("sha256").format(offer.digest()));
        if (offer.purpose() == FilmTransferOffer.Purpose.BRANCH || offer.purpose() == FilmTransferOffer.Purpose.SAVE
            || offer.purpose() == FilmTransferOffer.Purpose.CHECKOUT || offer.purpose() == FilmTransferOffer.Purpose.COOP) {
            details.add(TransferConsentUi.text("film_replace"));
        }
        return details;
    }

    private static void discard(Download transfer) {
        FilmTransferOffer offer = transfer.offer;
        if (!DOWNLOADS.remove(offer.id(), transfer)) return;
        TransferConsentUi.remove(key(offer.id()));
        if (transfer.session.active()) decide(offer, false);
        finishWithoutContent(offer);
    }

    private static void decide(FilmTransferOffer offer, boolean approved) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeUuid(offer.id());
        buf.writeBoolean(approved);
        if (approved) buf.writeString(offer.digest(), 64);
        TogetherClientNetworking.send(TogetherServerNetwork.SERVER_FILM_DOWNLOAD_DECISION, buf);
    }

    private static void receiveChunk(MinecraftClient client, PacketByteBuf buf) {
        if (!buf.isReadable(21)) return;
        UUID id = buf.readUuid();
        Download transfer = DOWNLOADS.get(id);
        if (transfer == null || !transfer.active()) return;
        byte[] payload;
        synchronized (transfer) {
            if (!transfer.active() || transfer.complete) return;
            int offset = buf.readInt();
            int length = buf.readableBytes();
            if (offset != transfer.received || length > FilmTransferOffer.CHUNK_BYTES
                || length > transfer.offer.bytes() - offset) {
                transfer.complete = true;
                client.execute(() -> discard(transfer));
                return;
            }
            if (transfer.payload == null) transfer.payload = new byte[transfer.offer.bytes()];
            buf.readBytes(transfer.payload, offset, length);
            transfer.received += length;
            if (transfer.received != transfer.offer.bytes()) return;
            transfer.complete = true;
            payload = transfer.payload;
            transfer.payload = null;
        }
        TogetherClientNetwork.parseFilmTransfer(() -> parse(client, transfer, payload));
    }

    private static void parse(MinecraftClient client, Download transfer, byte[] payload) {
        if (!transfer.active()) return;
        MapType data = null;
        try {
            if (transfer.offer.matches(payload)) {
                BaseType value = DataStorageUtils.readFromBytes(PacketCompression.decode(payload));
                if (value != null && value.isMap()) data = value.asMap();
            }
        } catch (RuntimeException ignored) {
            // Invalid encoded content must never be applied.
        }
        MapType parsed = data;
        var references = parsed != null && transfer.offer.purpose().isOpen()
            ? FilmAssets.references(parsed) : java.util.Map.<String, String>of();
        client.execute(() -> {
            if (!transfer.active()) return;
            if (parsed == null) {
                discard(transfer);
            } else if (DOWNLOADS.remove(transfer.offer.id(), transfer)) {
                if (transfer.offer.purpose().isOpen() && isCurrent(transfer.session, transfer.offer)) {
                    FilmAssets.review(transfer.session, transfer.offer.film(), references);
                }
                apply(transfer.session, transfer.offer, parsed);
            }
        });
    }

    private static void receiveLocal(UUID id, FilmTransferOffer offer, MapType data) {
        var session = TogetherClientConsent.session();
        if (session != null && session.id.equals(id)) {
            MinecraftClient.getInstance().execute(() -> apply(session, offer, data));
        }
    }

    private static void apply(TogetherClientConsent.Session session, FilmTransferOffer offer, MapType data) {
        if (!isCurrent(session, offer)) return;
        var player = MinecraftClient.getInstance().player;
        if (player != null && !net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("bbs_pov")
            && mchorse.bbs_together.PovData.containsPov(data)) {
            player.sendMessage(net.minecraft.text.Text.translatable("bbs_together.consent.pov_missing", offer.film()), false);
        }
        if (offer.purpose() == FilmTransferOffer.Purpose.COOP) {
            CoopClient.prepareFilm(offer, data);
        } else if (offer.purpose().isOpen()) {
            var request = openRequest;
            openRequest = null;
            TogetherClientNetwork.setFilmBranch(offer.film(), offer.branch());
            TogetherClientNetwork.cacheFilmData(offer.film(), offer.branch(), data);
            request.callback.accept(data);
        } else {
            TogetherClientNetwork.applyFilmTransfer(offer, data);
        }
    }

    private static String key(UUID id) {
        return "film/" + id;
    }

    private static void cancel(UUID id, boolean request) {
        if (!request) {
            Download transfer = DOWNLOADS.remove(id);
            TransferConsentUi.remove(key(id));
            if (transfer != null) finishWithoutContent(transfer.offer);
        } else if (openRequest != null && openRequest.id.equals(id)) {
            var pending = openRequest;
            openRequest = null;
            pending.callback.accept(null);
        } else {
            TogetherClientNetwork.cancelPendingCheckout(id);
        }
    }

    private static void finishWithoutContent(FilmTransferOffer offer) {
        if (offer.purpose().isOpen() && openRequest != null && openRequest.id.equals(offer.request())) {
            openRequest = null;
        } else if (offer.purpose() == FilmTransferOffer.Purpose.CHECKOUT) {
            TogetherClientNetwork.cancelPendingCheckout(offer.request());
        }
    }

    private record OpenRequest(TogetherClientConsent.Session session, UUID id, String film, boolean copy,
                               Consumer<MapType> callback) {}

    private static final class Download {
        private final TogetherClientConsent.Session session;
        private final FilmTransferOffer offer;
        private volatile boolean approved;
        private byte[] payload;
        private int received;
        private boolean complete;

        private Download(TogetherClientConsent.Session session, FilmTransferOffer offer) {
            this.session = session;
            this.offer = offer;
        }

        private boolean active() {
            return approved && session.active() && DOWNLOADS.get(offer.id()) == this;
        }
    }
}
