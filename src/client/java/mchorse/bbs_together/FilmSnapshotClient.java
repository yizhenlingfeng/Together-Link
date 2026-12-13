package mchorse.bbs_together;

import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.ui.dashboard.UIDashboard;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.framework.UIScreen;
import mchorse.bbs_together.network.TogetherClientConsent;
import mchorse.bbs_together.network.TogetherClientNetwork;
import mchorse.bbs_together.network.TogetherClientNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.PacketByteBuf;

/** Keeps editor membership and the last local snapshot in sync when the dashboard is hidden. */
public final class FilmSnapshotClient {
    private static String closeSuppressFilmId = "";
    private static long closeSuppressUntil;
    private static String lastLeaveSnapshotFilmId = "";
    private static long lastLeaveSnapshotAt;
    private static String reenterFilmId = "";
    private static long reenterUntil;

    private FilmSnapshotClient() {}

    public static void resetState() {
        closeSuppressFilmId = "";
        closeSuppressUntil = 0L;
        lastLeaveSnapshotFilmId = "";
        lastLeaveSnapshotAt = 0L;
        reenterFilmId = "";
        reenterUntil = 0L;
    }

    public static void sendFilmJoinRequest(String filmId) {
        if (!TogetherClientNetwork.isConnected()) return;
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeString(filmId == null ? "" : filmId);
        TogetherClientNetworking.send(FilmChannels.SERVER_FILM_JOIN_REQUEST, buf);
    }

    public static void sendRecordingBaselineSnapshot(String filmId, Film film) {
        TogetherClientNetwork.sendFilmSnapshot(FilmChannels.SERVER_RECORDING_BASELINE_SNAPSHOT, filmId, film);
    }

    public static void sendCachedFilmSmallExit() {
        UIFilmPanel panel = getOpenFilmPanel();
        if (panel == null || panel.getData() == null || !TogetherClientNetwork.isConnected()) return;
        Film film = (Film)panel.getData();
        String id = film.getId();
        if (id == null || id.isEmpty()) return;

        long now = System.currentTimeMillis();
        if (!id.equals(lastLeaveSnapshotFilmId) || now - lastLeaveSnapshotAt >= 500L) {
            if (TogetherClientNetwork.sendFilmSnapshot(FilmChannels.SERVER_FILM_LEAVE_SNAPSHOT, id, film)) {
                lastLeaveSnapshotFilmId = id;
                lastLeaveSnapshotAt = now;
            }
        }
        if (id.equals(lastLeaveSnapshotFilmId) && now - lastLeaveSnapshotAt < 500L) {
            closeSuppressFilmId = id;
            closeSuppressUntil = now + 5000L;
        }
        sendFilmJoinRequest("");
        TogetherClientNetwork.sendReplaySelection(id, -1);
        TogetherClientNetwork.sendCursorPosition(id, -1, -1.0f, -1.0f, Collections.emptyList(), panel.getCursor());
        TogetherClientNetwork.sendFilmSelection("");
    }

    public static void sendCachedFilmSmallReenter() {
        UIFilmPanel panel = getOpenFilmPanel();
        var session = TogetherClientConsent.session();
        if (session == null || panel == null || !panel.isVisible() || panel.getData() == null) return;
        Film film = (Film)panel.getData();
        String id = film.getId();
        if (id == null || id.isEmpty()) return;

        TogetherClientNetwork.playerCursors.clear();
        TogetherClientNetwork.sendFilmSelection(id);
        TogetherClientNetwork.sendReplaySelection(id, selectedReplay(panel, film));
        sendFilmJoinRequest(id);
        // The dashboard may rebuild its replay selection across several ticks.
        for (int delay : new int[]{150, 450, 900}) {
            CompletableFuture.delayedExecutor(delay, TimeUnit.MILLISECONDS, MinecraftClient.getInstance()).execute(() -> {
                if (session.active() && panel.isVisible() && panel.getData() == film && id.equals(film.getId())) {
                    TogetherClientNetwork.sendReplaySelection(id, selectedReplay(panel, film));
                }
            });
        }
    }

    public static void markSmallReenterAppearJoinSuppressed() {
        UIFilmPanel panel = getOpenFilmPanel();
        if (panel == null || panel.getData() == null) return;
        reenterFilmId = panel.getData().getId();
        reenterUntil = System.currentTimeMillis() + 1500L;
    }

    public static boolean consumeSmallReenterAppearJoinSuppressed(String filmId) {
        if (filmId == null || filmId.isEmpty() || !filmId.equals(reenterFilmId)) return false;
        reenterFilmId = "";
        return System.currentTimeMillis() <= reenterUntil;
    }

    public static boolean consumeCloseSaveBroadcastSuppressed(String filmId) {
        if (filmId == null || filmId.isEmpty() || !filmId.equals(closeSuppressFilmId)) return false;
        closeSuppressFilmId = "";
        return System.currentTimeMillis() <= closeSuppressUntil;
    }

    private static UIFilmPanel getOpenFilmPanel() {
        UIDashboard dashboard = UIScreen.getCurrentMenu() instanceof UIDashboard open ? open : BBSModClient.getDashboardIfCreated();
        return dashboard == null ? null : (UIFilmPanel)dashboard.getPanel(UIFilmPanel.class);
    }

    private static int selectedReplay(UIFilmPanel panel, Film film) {
        Replay replay = panel.replayEditor == null ? null : panel.replayEditor.getReplay();
        return replay == null ? -1 : ReplayIndexes.identityReplayIndex(film.replays.getList(), replay);
    }
}
