package mchorse.bbs_together;

import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.film.Film;
import mchorse.bbs_mod.film.Recorder;
import mchorse.bbs_mod.film.replays.Replay;
import mchorse.bbs_mod.utils.keyframes.KeyframeChannel;
import mchorse.bbs_together.network.TogetherClientNetwork;

public final class RecordingSyncGate {
    private static volatile long lastRecordingSyncAt;

    private RecordingSyncGate() {}

    public static void sendRecordingFinished(Film film, Recorder recorder) {
        if (film == null || recorder == null || recorder.keyframes == null) return;
        MapType data = new MapType();
        collectChannels(data, "keyframes", recorder.keyframes.getChannels(), null);
        sendRecordingFinishedData(film.getId(), recorder.exception, data);
    }

    public static void sendRecordingDelta(Film film, int index, Replay replay, BaseType oldKeys,
                                          BaseType oldProperties, BaseType oldActions) {
        if (film == null || replay == null) return;
        MapType data = new MapType();
        collectChannels(data, "keyframes", replay.keyframes.getChannels(), oldKeys);
        collectChannels(data, "properties", replay.properties.tracks.values(), oldProperties);
        BaseType actions = replay.actions.toData();
        if (!BaseType.equals(actions, oldActions)) data.put("actions", actions);
        sendRecordingFinishedData(film.getId(), index, data);
    }

    private static void collectChannels(MapType data, String group, Iterable<? extends KeyframeChannel> channels, BaseType before) {
        MapType previous = before != null && before.isMap() ? before.asMap() : null;
        MapType changed = new MapType();
        for (KeyframeChannel<?> channel : channels) {
            if (channel.isEmpty()) continue;
            BaseType value = channel.toData();
            if (previous == null || !BaseType.equals(value, previous.get(channel.getId()))) {
                changed.put(channel.getId(), value);
            }
        }
        if (!changed.isEmpty()) data.put(group, changed);
    }

    public static void sendRecordingFinishedData(String filmId, int index, BaseType data) {
        if (filmId == null || index < 0 || data == null || !data.isMap() || data.asMap().isEmpty()) return;
        if (!TogetherClientNetwork.isConnected()) return;
        lastRecordingSyncAt = System.currentTimeMillis();
        TogetherClientNetwork.recordingSessionActive = false;
        TogetherClientNetwork.sendRecordingFinished(filmId, index, data);
    }

    public static boolean shouldSuppressFullFilmSaveAfterRecording() {
        return TogetherClientNetwork.isConnected() && System.currentTimeMillis() - lastRecordingSyncAt < 10000L;
    }
}
