package mchorse.bbs_together.network;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import mchorse.bbs_mod.camera.clips.ClipFactoryData;
import mchorse.bbs_mod.camera.clips.overwrite.IdleClip;
import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.resources.Link;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_mod.utils.clips.Clips;
import mchorse.bbs_mod.utils.factory.MapFactory;
import mchorse.bbs_mod.utils.keyframes.factories.KeyframeFactories;
import mchorse.bbs_together.ReplayStructureRecovery;
import mchorse.bbs_together.locks.AssetLockMode;
import mchorse.bbs_together.locks.ClipLockData;
import mchorse.bbs_together.locks.ClipLockGuard;
import mchorse.bbs_together.locks.KeyframeLockData;
import mchorse.bbs_together.ui.TransferConsentUi;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Run with the film_sync.gradle init script. No running world or network required. */
public final class FilmSyncCheck {
    private static final String FILM = "test/镜头01";
    private static final String ACTOR = "abcdef01";
    private static final String BRANCH = "main";

    public static void main(String[] args) {
        checkPacketLimit();
        checkFilmPrompts();
        checkAdd(0);
        checkAdd(60000);
        for (String axis : List.of("x", "y", "z")) {
            checkMove(List.of(FILM, "replays", ACTOR, "keyframes", axis));
            checkMove(List.of("replays", ACTOR, "keyframes", axis));
        }
        checkBrokenMetadata();
        checkCamera();
        checkSaveMerge();
        System.out.println("PASS film edits: packet limits, replay chunks, position paths, malformed metadata, camera list edits, locks and save merging");
    }

    private static void checkFilmPrompts() {
        for (var purpose : List.of(FilmTransferOffer.Purpose.COMMIT_DIFF, FilmTransferOffer.Purpose.COMMIT_HEAD,
            FilmTransferOffer.Purpose.SAVE, FilmTransferOffer.Purpose.BRANCH)) {
            require(FilmTransferClient.promptFor(purpose) == TransferConsentUi.Prompt.CHANGE_NOTIFICATION,
                purpose + " must respect the change notification setting");
        }
        for (var purpose : List.of(FilmTransferOffer.Purpose.OPEN, FilmTransferOffer.Purpose.COPY,
            FilmTransferOffer.Purpose.CHECKOUT, FilmTransferOffer.Purpose.COOP)) {
            require(FilmTransferClient.promptFor(purpose) == TransferConsentUi.Prompt.ALWAYS,
                purpose + " needs an explicit download decision");
        }
        System.out.println("PASS film prompts: commit comparisons and snapshots follow the notification setting");
    }

    private static void checkSaveMerge() {
        var base = mergeBaseFilm();
        var incoming = (MapType) base.copy();
        incoming.putString("description", "saver");
        incoming.getList("camera").getMap(0).putDouble("x", 9);
        incoming.getList("replays").getMap(0).getMap("keyframes").getMap("x")
            .getList("keyframes").getMap(0).putDouble("value", 10);
        var stored = (MapType) base.copy();
        var storedClips = stored.getList("camera");
        storedClips.getMap(1).putDouble("x", 6);
        storedClips.add(clip("C", 1));
        var storedKeyframes = stored.getList("replays").getMap(0).getMap("keyframes");
        storedKeyframes.getMap("y").getList("keyframes").getMap(0).putDouble("value", 30);
        storedKeyframes.getMap("z").getList("keyframes").getMap(0).putDouble("value", 40);
        var storedTrack = stored.getList("replays").getMap(0).getMap("properties")
            .getList("tracks").getMap(0).getMap("channel").getList("keyframes").getMap(0);
        storedTrack.putDouble("value", 50);
        stored.putDouble("time_spent_active", 15);
        stored.putString("description", "stored");

        var saver = UUID.randomUUID();
        var merged = FilmSaveMerge.merge(base, incoming, stored, false, saver);
        require(merged.getString("description").equals("saver"), "saver field kept");
        var mergedClips = merged.getList("camera");
        require(mergedClips.size() == 3, "clips retained");
        require(clipX(mergedClips, "A") == 9 && clipX(mergedClips, "B") == 6 && clipX(mergedClips, "C") == 1,
            "collaborator camera clip and saver clip merged");
        var replayed = merged.getList("replays").getMap(0);
        var mergedKeyframes = replayed.getMap("keyframes");
        require(keyframeValue(mergedKeyframes.getMap("x"), 0) == 10, "saver keyframe kept");
        require(keyframeValue(mergedKeyframes.getMap("y"), 0) == 30, "collaborator channel kept");
        require(keyframeValue(mergedKeyframes.getMap("z"), 0) == 40, "collaborator channel added");
        require(keyframeValue(mergedKeyframes.getMap("x"), 20) == 2, "untouched keyframe kept");
        require(keyframeValue(replayed.getMap("properties").getList("tracks").getMap(0).getMap("channel"), 0) == 50,
            "collaborator track kept");
        require(merged.getDouble("time_spent_active") == 15, "longer play time kept");

        /* Keyframes and tracks are merged by identity rather than by list length. */
        var basedOnReplay = (MapType) base.copy();
        var incReplay = basedOnReplay.getList("replays").getMap(0);
        incReplay.getMap("keyframes").getMap("x").getList("keyframes").add(keyframe(60, 60));
        incReplay.getMap("properties").getList("tracks").add(track("body", "arm", channel("x", 7)));
        var stReplay = (MapType) base.copy();
        stReplay.getList("replays").getMap(0).getMap("keyframes").getMap("x")
            .getList("keyframes").add(keyframe(80, 80));
        var mergedReplay = FilmSaveMerge.merge(base, basedOnReplay, stReplay, false, saver);
        var channels = mergedReplay.getList("replays").getMap(0).getMap("keyframes").getMap("x");
        require(keyframeValue(channels, 60) == 60 && keyframeValue(channels, 80) == 80, "keyframes by tick");
        require(mergedReplay.getList("replays").getMap(0).getMap("properties")
            .getList("tracks").size() == 2, "tracks by identity");

        /* Locked channels, locked camera clips and namespaced lock keys stay on the server copy. */
        var lockEditor = UUID.randomUUID();
        var lock = new KeyframeLockData("range", List.of(new KeyframeLockData.Range("locked", 0, 10)), lockEditor);
        var lockedBase = (MapType) base.copy();
        var lockedReplay = lockedBase.getList("replays").getMap(0);
        lockedReplay.getMap("keyframes").put("locked", channel("x", 5));
        var locks = new ListType();
        locks.add(lock.toData());
        lockedReplay.put(KeyframeLockData.KEY, locks);
        var lockedIncoming = (MapType) lockedBase.copy();
        var incLockedReplay = lockedIncoming.getList("replays").getMap(0);
        incLockedReplay.getMap("keyframes").getMap("locked").getList("keyframes").getMap(0).putDouble("value", 99);
        incLockedReplay.getMap("keyframes").getMap("x").getList("keyframes").getMap(0).putDouble("value", 11);
        incLockedReplay.remove(KeyframeLockData.KEY);
        var newReplay = replay("bbbbbbbb", new MapType(false), new MapType(false), new ListType());
        newReplay.put(KeyframeLockData.KEY, locks.copy());
        lockedIncoming.getList("replays").add(newReplay);
        var lockedMerged = FilmSaveMerge.merge(lockedBase, lockedIncoming, lockedBase, false, saver);
        var lockedMergedReplay = lockedMerged.getList("replays").getMap(0);
        require(keyframeValue(lockedMergedReplay.getMap("keyframes").getMap("locked"), 0) == 5, "locked channel kept");
        require(keyframeValue(lockedMergedReplay.getMap("keyframes").getMap("x"), 0) == 11, "unlocked channel saved");
        require(lockedMergedReplay.has(KeyframeLockData.KEY), "lock key kept for non manager");
        var addedReplay = lockedMerged.getList("replays").getMap(1);
        require(addedReplay.getString("id").equals("bbbbbbbb") && !addedReplay.has(KeyframeLockData.KEY),
            "new replay loses lock for non manager");
        var managerMerged = FilmSaveMerge.merge(lockedBase, lockedIncoming, lockedBase, true, saver);
        require(!managerMerged.getList("replays").getMap(0).has(KeyframeLockData.KEY),
            "manager can remove lock");

        var clipLock = new ClipLockData(ClipLockData.newId());
        clipLock.owner = lockEditor;
        clipLock.mode = AssetLockMode.ALL;
        var cBase = (MapType) base.copy();
        cBase.getList("camera").getMap(0).put(ClipLockData.KEY, clipLock.toData());
        var cIncoming = (MapType) cBase.copy();
        cIncoming.getList("camera").getMap(0).putDouble("x", 77);
        cIncoming.getList("camera").remove(0);
        var cMerged = FilmSaveMerge.merge(cBase, cIncoming, cBase, false, saver);
        require(clipX(cMerged.getList("camera"), "A") == 1, "locked camera clip restored");
        require(cMerged.getList("camera").size() == 2, "locked camera clip not dropped");

        /* No base: conflicting values protect the stored copy; deletions with a base are respected only when stored is untouched. */
        var noBase = FilmSaveMerge.merge(null, incoming, stored, false, saver);
        require(noBase.getString("description").equals("stored"), "no base protects stored scalar");
        require(clipX(noBase.getList("camera"), "A") == 1
            && clipX(noBase.getList("camera"), "B") == 6 && clipX(noBase.getList("camera"), "C") == 1,
            "no base merges clip lists and protects stored conflicts");
        var baseConflict = FilmSaveMerge.merge(base, incoming, stored, true, saver);
        require(clipX(baseConflict.getList("camera"), "A") == 9, "known base lets saver win conflicts");
        var delIncoming = (MapType) base.copy();
        delIncoming.getList("camera").remove(1);
        var delStored = (MapType) base.copy();
        delStored.getList("camera").getMap(0).putDouble("x", 7);
        var delMerged = FilmSaveMerge.merge(base, delIncoming, delStored, false, saver);
        require(delMerged.getList("camera").size() == 1
            && clipX(delMerged.getList("camera"), "A") == 7, "clean deletion and other edit merged");
        var delStoredChanged = (MapType) base.copy();
        delStoredChanged.getList("camera").getMap(1).putDouble("x", 8);
        var delKept = FilmSaveMerge.merge(base, delIncoming, delStoredChanged, false, saver);
        require(delKept.getList("camera").size() == 2
            && clipX(delKept.getList("camera"), "B") == 8, "deletion conflict keeps edited clip");

        var emptyCreated = (MapType) base.copy();
        emptyCreated.putString("created_at", "");
        emptyCreated.putDouble("time_spent_active", 5);
        var createdStored = (MapType) base.copy();
        createdStored.putString("created_at", "2026-01-01T00:00:00Z");
        createdStored.putDouble("time_spent_active", 12);
        var metaMerged = FilmSaveMerge.merge(base, emptyCreated, createdStored, false, saver);
        require(metaMerged.getString("created_at").equals("2026-01-01T00:00:00Z"), "created_at not emptied");
        require(metaMerged.getDouble("time_spent_active") == 12, "time_spent_active max");
    }

    private static MapType mergeBaseFilm() {
        var film = new MapType(false);
        var clips = new ListType();
        clips.add(clip("A", 1));
        clips.add(clip("B", 1));
        film.put("camera", clips);
        var items = new ListType();
        var keyframes = new MapType(false);
        keyframes.put("x", channel("x", 1, 2, 3));
        keyframes.put("y", channel("x", 10, 20, 30));
        keyframes.put("z", channel("x", 40, 50, 60));
        var tracks = new ListType();
        tracks.add(track("body", "body", channel("x", 2)));
        items.add(replay(ACTOR, new MapType(false), keyframes, tracks));
        film.put("replays", items);
        film.putString("description", "base");
        film.putString("created_at", "2020-01-01T00:00:00Z");
        film.putDouble("time_spent_active", 10);
        return film;
    }

    private static MapType clip(String title, double x) {
        var clip = new MapType(false);
        clip.putString("type", "bbs:idle");
        clip.putString("title", title);
        clip.putInt("layer", 1);
        clip.putInt("tick", 0);
        clip.putDouble("x", x);
        return clip;
    }

    private static double clipX(ListType clips, String title) {
        for (int i = 0; i < clips.size(); i++) {
            var clip = clips.getMap(i);
            if (title.equals(clip.getString("title"))) return clip.getDouble("x");
        }
        return Double.NaN;
    }

    private static MapType keyframe(double tick, double value) {
        var kf = new MapType(false);
        kf.putDouble("tick", tick);
        kf.putDouble("value", value);
        return kf;
    }

    private static MapType channel(String type, double... values) {
        var channel = new MapType(false);
        channel.putString("type", type);
        var keyframes = new ListType();
        for (int i = 0; i < values.length; i++) keyframes.add(keyframe(i * 20, values[i]));
        channel.put("keyframes", keyframes);
        return channel;
    }

    private static MapType track(String subject, String prop, MapType channel) {
        var track = new MapType(false);
        track.putString("kind", "body");
        track.putString("form", "");
        track.putString("subject", subject);
        track.putString("prop", prop);
        track.put("channel", channel);
        return track;
    }

    private static MapType replay(String id, MapType form, MapType keyframes, ListType tracks) {
        var replay = new MapType(false);
        replay.putString("id", id);
        replay.put("form", form);
        replay.put("keyframes", keyframes);
        var properties = new MapType(false);
        properties.put("tracks", tracks);
        replay.put("properties", properties);
        return replay;
    }

    private static double keyframeValue(MapType channel, double tick) {
        var keyframes = channel.getList("keyframes");
        for (int i = 0; i < keyframes.size(); i++) {
            var kf = keyframes.getMap(i);
            if (Double.compare(kf.getDouble("tick"), tick) == 0) return kf.getDouble("value");
        }
        return Double.NaN;
    }

    private static void checkCamera() {
        KeyframeFactories.setup();
        var factory = new MapFactory<Clip, ClipFactoryData>().register(Link.bbs("idle"), IdleClip.class);
        var film = new ValueGroup(FILM);
        var local = new Clips("camera", factory);
        var stored = new Clips("camera", factory);
        film.add(local);
        var editor = UUID.randomUUID();
        var path = FilmSyncMetadata.relativePath(FILM, local.getPath().strings);
        require(FilmSyncMetadata.cameraTrack(path) && FilmSyncMetadata.tracked(path), "list path");
        require(FilmSyncMetadata.tracked(List.of("camera", "0", "tick")), "indexed path");
        require(!FilmSyncMetadata.tracked(List.of("replays")), "replay structure has its own channel");
        for (int i = 0; i < 2; i++) {
            var clip = new IdleClip();
            clip.tick.set(i * 40);
            local.addClip(clip);
            BaseType delta = DataStorageUtils.readFromBytes(DataStorageUtils.writeToBytes(local.toData()));
            require(ClipLockGuard.canReplaceCamera(stored, delta, editor, false), "add to track");
            TogetherServerNetwork.applyEdit(stored, delta);
            require(stored.get().size() == i + 1 && stored.get(i).tick.get() == i * 40, "stored new clip");
        }
        var reopened = new Clips("camera", factory);
        reopened.fromData(stored.toData());
        require(BaseType.equals(reopened.toData(), local.toData()), "reopen camera");
        require(!ClipLockGuard.canReplaceCamera(stored, new MapType(), editor, false), "reject non-list");
        var invalid = new ListType();
        invalid.add(new MapType());
        require(!ClipLockGuard.canReplaceCamera(stored, invalid, editor, false), "reject missing clip type");
        require(stored.get().size() == 2, "invalid change did not clear track");
        var empty = new ListType();
        require(ClipLockGuard.canReplaceCamera(stored, empty, editor, false), "undo to empty");
        TogetherServerNetwork.applyEdit(stored, empty);
        require(stored.get().isEmpty(), "empty track");
        var lock = new ClipLockData(ClipLockData.newId());
        lock.mode = AssetLockMode.WHITELIST;
        var locked = local.toData().asList();
        locked.getMap(1).put(ClipLockData.KEY, lock.toData());
        stored.fromData(locked);
        var shifted = new ListType();
        shifted.add(locked.getMap(1).copy());
        require(ClipLockGuard.canReplaceCamera(stored, shifted, editor, false), "locked clip renumbered");
        shifted.getMap(0).putInt("tick", 1);
        require(!ClipLockGuard.canReplaceCamera(stored, shifted, editor, false), "locked clip changed");
        require(!ClipLockGuard.canReplaceCamera(stored, empty, editor, false), "locked clip deleted");
        var keys = new ListType();
        keys.add(new KeyframeLockData("range", List.of(new KeyframeLockData.Range("x", 0, 10)), editor).toData());
        var protectedTrack = local.toData().asList();
        protectedTrack.getMap(0).put(KeyframeLockData.KEY, keys);
        stored.fromData(protectedTrack);
        require(!ClipLockGuard.canReplaceCamera(stored, local.toData(), editor, true), "keyframe lock lost");
    }

    private static void checkPacketLimit() {
        Identifier channel = ReplayStructureRecovery.getServerReplayStructureChannel();
        int limit = PacketSizeGuard.MAX_PAYLOAD;
        var body = new PacketByteBuf(Unpooled.buffer());
        try {
            body.writeZero(limit - TogetherWire.SESSION_BYTES);
            var packet = TogetherWire.envelope(UUID.randomUUID(), body);
            try {
                require(packet.readableBytes() == limit && PacketSizeGuard.fits(channel, body.readableBytes()), "full packet");
            } finally {
                packet.release();
            }
            body.writeByte(0);
            require(!PacketSizeGuard.fits(channel, body.readableBytes()), "one byte over limit");
            require(PacketSizeGuard.fits(TogetherServerNetwork.SERVER_HELLO, limit), "unframed handshake");
        } finally {
            body.release();
        }
    }

    private static void checkAdd(int padding) {
        var list = new ListType();
        var actor = new MapType();
        actor.putString("id", ACTOR);
        actor.putString("label", "a".repeat(padding));
        list.add(actor);
        var change = new ReplayStructureRecovery.Structure(FILM, 0, 1, new int[0], 0);
        var peer = UUID.randomUUID();
        var server = new CompressedServerPacketCrusher();
        var client = new CompressedClientPacketCrusher() {
            int chunks;
            int applied;

            @Override protected void sendBuffer(PlayerEntity player, Identifier channel, PacketByteBuf chunk) {
                chunks++;
                var packet = TogetherWire.envelope(peer, chunk);
                try {
                    require(TogetherWire.unwrap(packet, peer), "session");
                    server.receive(packet, (bytes, tail) -> {
                        require(!tail.isReadable(), "unexpected data after final chunk");
                        var body = new PacketByteBuf(Unpooled.wrappedBuffer(bytes));
                        try {
                            var received = ReplayStructureRecovery.readPayload(body);
                            var data = DataStorageUtils.readFromBytes(received.replays());
                            require(received.branch().equals(BRANCH) && received.structure().filmId().equals(FILM), "film");
                            require(ReplayStructureRecovery.isUsablePayload(received, data), "replay mapping");
                            require(data.asList().get(0).asMap().getString("label").length() == padding, "actor data");
                            applied++;
                        } finally {
                            body.release();
                        }
                    });
                } finally {
                    packet.release();
                    chunk.release();
                }
            }
        };
        var body = new PacketByteBuf(Unpooled.buffer());
        try {
            ReplayStructureRecovery.writePayload(body, BRANCH, change, List.of(), list);
            byte[] bytes = new byte[body.readableBytes()];
            body.readBytes(bytes);
            client.send((PlayerEntity) null, ReplayStructureRecovery.getServerReplayStructureChannel(), bytes, null);
            require(client.applied == 1 && (padding == 0 ? client.chunks == 1 : client.chunks > 1), "assembly");
        } finally {
            body.release();
        }
    }

    private static void checkMove(List<String> path) {
        var buf = new PacketByteBuf(Unpooled.buffer());
        try {
            new FilmSyncMetadata(FILM, BRANCH, path).writeToServer(buf);
            var edit = FilmSyncMetadata.readFromClient(buf);
            require(edit.path().equals(List.of("replays", ACTOR, "keyframes", path.get(path.size() - 1))), "path");
            require(edit.filmId().equals(FILM) && edit.branch().equals(BRANCH), "edit context");
            buf.clear();
            edit.writeToClient(buf);
            require(edit.equals(FilmSyncMetadata.readFromServer(buf)), "peer path");
        } finally {
            buf.release();
        }
    }

    private static void checkBrokenMetadata() {
        var buf = new PacketByteBuf(Unpooled.buffer());
        try {
            // Legacy final chunk. Reading its header as a mapping used to overrun byte 6029.
            buf.writeInt(0).writeInt(5).writeInt(6).writeInt(6014).writeZero(6014);
            reject(() -> ReplayStructureRecovery.readMetadata(buf));
            buf.clear();
            buf.writeString(FILM).writeInt(1).writeInt(2).writeInt(1).writeInt(0);
            reject(() -> ReplayStructureRecovery.readMetadata(buf));
            buf.clear();
            buf.writeString(FILM).writeInt(Integer.MAX_VALUE);
            reject(() -> FilmSyncMetadata.readFromClient(buf));
            buf.clear();
            buf.writeString(FILM).writeString(BRANCH).writeInt(-1);
            reject(() -> FilmSyncMetadata.readFromServer(buf));
        } finally {
            buf.release();
        }
    }

    private static void reject(Runnable read) {
        try {
            read.run();
            throw new AssertionError("accepted malformed metadata");
        } catch (IllegalArgumentException expected) {
            // Detect invalid lengths before reading past the buffer.
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
