package mchorse.bbs_together;

import java.util.List;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.replays.FormProperties;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.film.replays.ReplayKeyframes;
import mchorse.bbs_mod.film.replays.tracks.TrackId;
import mchorse.bbs_mod.settings.values.base.BaseValue;
import mchorse.bbs_mod.utils.clips.Clips;
import mchorse.bbs_mod.utils.keyframes.KeyframeChannel;
import mchorse.bbs_mod.utils.keyframes.KeyframeLoop;
import mchorse.bbs_together.commits.FilmBranchStore;
import mchorse.bbs_together.locks.KeyframeLockData;
import mchorse.bbs_together.network.TogetherServerNetwork;
import net.minecraft.server.MinecraftServer;

public final class ReplayMerge {
    private ReplayMerge() {
    }

    public static void mergeRecordingFinished(String filmId, int replayIndex, BaseType data, MinecraftServer server) {
        mergeRecordingFinished(filmId, replayIndex, data, server, FilmBranchStore.defaultBranch(filmId));
    }

    public static void mergeRecordingFinished(String filmId, int replayIndex, BaseType data, MinecraftServer server, String branch) {
        Film film = FilmBranchStore.working(filmId, branch);
        if (film == null || data == null || !data.isMap()) {
            return;
        }
        List<Replay> replays = film.replays.getList();
        if (replayIndex < 0 || replayIndex >= replays.size()) {
            return;
        }
        mergeReplayData(replays.get(replayIndex), data.asMap());
        MapType updated = (MapType) film.toData();
        FilmBranchStore.setWorking(filmId, branch, updated);
        FilmBranchStore.save(filmId, branch);
        TogetherServerNetwork.broadcastFilmSaved(server, filmId, branch, updated);
    }

    public static void mergeReplayData(Replay replay, MapType data) {
        if (replay == null || data == null) {
            return;
        }
        if (data.has("keyframes")) {
            MapType keys = data.getMap("keyframes");
            MapType unlocked = new MapType();
            for (String key : keys.keys()) {
                if (!KeyframeLockData.locksChannel(replay, key)) unlocked.put(key, keys.get(key));
            }
            mergeReplayKeyframes(replay.keyframes, unlocked);
        }
        if (data.has("properties")) {
            mergeFormProperties(replay.properties, data.get("properties"));
        }
        if (data.has("actions")) {
            mergeActions(replay.actions, data.get("actions"));
        }
    }

    private static void mergeReplayKeyframes(ReplayKeyframes keyframes, MapType data) {
        if (keyframes == null) return;
        ReplayKeyframes recorded = new ReplayKeyframes("keyframes");
        recorded.fromData(data);
        keyframes.copyOver(recorded, 0);
        for (String key : data.keys()) {
            if (!PovData.track(key)) continue;
            BaseValue target = PovData.resolve(keyframes, key);
            if (target instanceof KeyframeChannel<?>) continue;
            target.fromData(mergeTrack(target.toData(), data.get(key)));
        }
    }

    /** Mirrors KeyframeChannel.copyOver for client-only channel factories. */
    public static BaseType mergeTrack(BaseType previous, BaseType take) {
        if (previous == null || !previous.isMap() || !take.isMap()
            || !take.asMap().has("keyframes")) return take;
        ListType recorded = take.asMap().getList("keyframes");
        if (recorded.isEmpty()) return previous;
        float start = recorded.getMap(0).getFloat("tick");
        ListType keys = new ListType();
        for (BaseType earlier : previous.asMap().getList("keyframes")) {
            if (earlier.isMap() && earlier.asMap().getDouble("tick") < start) keys.add(earlier.copy());
        }
        for (BaseType entry : recorded) keys.add(entry.copy());
        MapType result = (MapType) take.copy();
        result.put("keyframes", keys);
        ListType loops = new ListType();
        for (BaseType entry : previous.asMap().getList("loops")) {
            if (!entry.isMap()) continue;
            KeyframeLoop loop = KeyframeLoop.fromData(entry.asMap());
            if (loop.sourceEnd() < start) loops.add(loop.withEnd(Math.min(start, loop.end())).toData());
        }
        for (BaseType entry : take.asMap().getList("loops")) loops.add(entry.copy());
        if (!loops.isEmpty()) result.put("loops", loops);
        return result;
    }

    private static void mergeFormProperties(FormProperties properties, BaseType data) {
        if (properties == null || data == null || !data.isMap()) {
            return;
        }
        FormProperties recorded = new FormProperties("properties");
        recorded.fromData(data);
        for (KeyframeChannel<?> source : recorded.tracks.values()) {
            if (source.isEmpty()) continue;
            TrackId trackId = TrackId.parse(source.getId());
            if (trackId == null) continue;
            KeyframeChannel<?> target = properties.get(trackId);
            if (target != null && target.getFactory() == source.getFactory()) {
                target.copyOver(source, 0);
            } else {
                if (target != null) properties.remove(trackId);
                properties.put(trackId, copyChannel(source));
            }
        }
    }

    private static <T> KeyframeChannel<T> copyChannel(KeyframeChannel<T> source) {
        KeyframeChannel<T> copy = new KeyframeChannel<>(source.getId(), source.getFactory());
        copy.copyKeyframes(source);
        return copy;
    }

    private static void mergeActions(Clips actions, BaseType data) {
        if (actions == null || data == null || !data.isList()) {
            return;
        }
        Clips recorded = new Clips("actions", BBSMod.getFactoryActionClips());
        recorded.fromData(data);
        actions.copyOver(recorded, 0);
    }
}

