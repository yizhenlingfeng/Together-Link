package mchorse.bbs_together.network;

import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import mchorse.bbs_mod.camera.clips.ClipFactoryData;
import mchorse.bbs_mod.camera.clips.overwrite.IdleClip;
import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.resources.Link;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;
import mchorse.bbs_mod.utils.clips.Clip;
import mchorse.bbs_mod.utils.clips.Clips;
import mchorse.bbs_mod.utils.factory.MapFactory;
import mchorse.bbs_mod.utils.keyframes.factories.KeyframeFactories;
import mchorse.bbs_together.PovData;
import mchorse.bbs_together.ReplayMerge;
import mchorse.bbs_together.ReplayStructureRecovery;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.locks.AssetLockMode;
import mchorse.bbs_together.locks.ClipLockData;
import mchorse.bbs_together.locks.ClipLockGuard;
import mchorse.bbs_together.locks.KeyframeLockData;
import mchorse.bbs_together.sync.AssetSyncTracker.Dir;
import mchorse.bbs_together.sync.ModelWatchBatch;
import mchorse.bbs_together.ui.TransferConsentUi;
import mchorse.bbs_together.utils.AssetPaths;
import mchorse.bbs_together.utils.ModelPathUtils;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Run with the film_sync.gradle init script. No running world or network required. */
public final class FilmSyncCheck {
    private static final String FILM = "test/镜头01";
    private static final String ACTOR = "abcdef01";
    private static final String BRANCH = "main";

    public static void main(String[] args) throws java.io.IOException {
        checkPacketLimit();
        checkFilmOffers();
        checkChangeNotifications();
        checkSyncGuard();
        checkAdd(0);
        checkAdd(60000);
        for (String axis : List.of("x", "y", "z")) {
            checkMove(List.of(FILM, "replays", ACTOR, "keyframes", axis));
            checkMove(List.of("replays", ACTOR, "keyframes", axis));
        }
        checkBrokenMetadata();
        checkCamera();
        checkSaveMerge();
        checkPov();
        checkFilmAssets();
        checkModelWatchBatch();
        checkModelPathsAndReceipts();
        checkConcurrentCreate();
        checkAssetRevisions();
        checkAssetHistory();
        checkBundles();
        System.out.println("PASS film edits: packet limits, replay chunks, position paths, malformed metadata, camera list edits, locks and save merging");
    }

    private static void checkFilmOffers() {
        for (var purpose : FilmTransferOffer.Purpose.values()) {
            UUID request = switch (purpose) {
                case OPEN, COPY, CHECKOUT, COOP -> UUID.randomUUID();
                default -> null;
            };
            byte[] bytes = {1, 2, 3};
            var offer = new FilmTransferOffer(UUID.randomUUID(), purpose, FILM, BRANCH, "", request,
                bytes.length, FilmTransferOffer.digest(bytes));
            var packet = new PacketByteBuf(Unpooled.buffer());
            try {
                offer.write(packet);
                var decoded = FilmTransferOffer.read(packet);
                require(decoded.equals(offer) && !packet.isReadable(), purpose + " must retain its request and metadata");
                require(decoded.matches(bytes) && !decoded.matches(new byte[bytes.length]), "verify film contents");
            } finally {
                packet.release();
            }
        }
        System.out.println("PASS film offers: request IDs and digest checks for all transfer purposes");
    }

    private static void checkChangeNotifications() {
        ValueBoolean saved = TogetherSettings.assetSyncReceive;
        var receive = new ValueBoolean("receive", true);
        TogetherSettings.assetSyncReceive = receive;
        var decisions = new java.util.ArrayList<String>();
        java.util.function.Supplier<List<IKey>> unused = () -> { throw new AssertionError("unexpected transfer UI"); };
        try {
            TransferConsentUi.offer("film", IKey.EMPTY, unused, () -> {
                decisions.add("film");
                TransferConsentUi.remove("stale");
            }, () -> decisions.add("declined"));
            TransferConsentUi.offer("upload:models/test", IKey.EMPTY, unused, () -> decisions.add("upload"), () -> decisions.add("cancel"));
            TransferConsentUi.offer("stale", IKey.EMPTY, unused, () -> decisions.add("stale"), () -> {});
            TransferConsentUi.offer("assets", IKey.EMPTY, unused, () -> decisions.add("assets"), () -> {});
            require(decisions.isEmpty(), "notifications on must wait for a decision");
            receive.set(false);
            TransferConsentUi.approvePendingChanges();
            TransferConsentUi.approvePendingChanges();
            require(decisions.equals(List.of("film", "upload", "assets")), "only live transfers are approved once");

            decisions.clear();
            var transfers = List.of("upload:models/test", "assets", "film", "film-assets", "delete:test");
            for (String key : transfers) {
                TransferConsentUi.offer(key, IKey.EMPTY, unused, () -> decisions.add(key), () -> decisions.add("cancel"));
            }
            require(decisions.equals(transfers), "all new transfers must be approved without a prompt");

            decisions.clear();
            receive.set(true);
            TransferConsentUi.offer("assets", IKey.EMPTY, unused, () -> decisions.add("old"), () -> decisions.add("cancel"));
            TransferConsentUi.offer("assets", IKey.EMPTY, unused, () -> decisions.add("later"), () -> {});
            require(decisions.equals(List.of("cancel")), "superseded request must be canceled");
            TransferConsentUi.clear();
            receive.set(false);
            TransferConsentUi.approvePendingChanges();
            require(decisions.equals(List.of("cancel")), "disconnecting cannot replay changes");
        } finally {
            TransferConsentUi.clear();
            TogetherSettings.assetSyncReceive = saved;
        }
        System.out.println("PASS notifications: automatic uploads, downloads, queued changes, re-enable and disconnect");
    }

    private static void checkSyncGuard() {
        var guard = new AssetTransferClient.SyncGuard();
        String file = "models/test/config.json";
        require(guard.allow(file, Dir.DOWNLOAD, false, 0), "initial download");
        require(guard.allow(file, Dir.UPLOAD, false, 1000), "first direction change");
        require(!guard.allow(file, Dir.DOWNLOAD, false, 2000), "stop an automatic rewrite loop");
        require(!guard.allow(file, Dir.UPLOAD, false, 301999), "cooldown covers both directions");
        require(guard.allow("models/other/config.json", Dir.UPLOAD, false, 3000), "cooldown is per file");
        require(new AssetTransferClient.SyncGuard().allow(file, Dir.DOWNLOAD, false, 3000), "new connection starts fresh");
        require(guard.allow(file, Dir.DOWNLOAD, false, 302000), "automatic sync resumes after cooldown");
        require(guard.allow(file, Dir.UPLOAD, false, 303000), "first change after cooldown");
        require(guard.allow(file, Dir.DOWNLOAD, false, 423000), "old reversals expire");
        require(guard.allow(file, Dir.UPLOAD, false, 424000), "new window starts fresh");
        require(!guard.allow(file, Dir.DOWNLOAD, false, 425000), "detect another loop");
        require(guard.allow(file, Dir.DOWNLOAD, true, 426000), "manual checks bypass cooldown");
        require(guard.allow(file, Dir.UPLOAD, false, 427000), "manual checks reset cooldown");
        System.out.println("PASS asset sync: direction changes, cooldown, manual retry and connection isolation");
    }

    private static void checkPov() {
        require(PovData.trackIndex("hotbar_health") >= 0 && PovData.trackIndex("hotbar_inv_26") >= 0
            && PovData.trackIndex("hotbar_health") != PovData.trackIndex("hotbar_inv_26")
            && PovData.trackIndex("unavailable") < 0, "stable POV timeline rows");
        var original = mergeBaseFilm();
        var actor = original.getList("replays").getMap(0);
        actor.putBool("bbs_pov_enabled", true);
        var keys = actor.getMap("keyframes");
        keys.put("hotbar_health", channel("float", 20, 15, 10));
        keys.put("pov_hand_main_equip", channel("float", 1));
        var actions = new ListType();
        actions.add(clip("action", 2));
        keys.put("pov_actions", actions);
        var camera = clip("POV", 7);
        camera.putString("type", "bbs_pov:pov");
        camera.putString("actor", ACTOR);
        var unknown = new mchorse.bbs_mod.utils.clips.UnknownClip(Link.create("bbs_pov:pov"));
        unknown.fromData(camera);
        require(BaseType.equals(unknown.copy().toData(), camera), "unknown POV camera survives copy");
        original.getList("camera").add(camera);
        require(PovData.containsPov(original) && !PovData.containsPov(mergeBaseFilm()), "POV detection");
        require(PovData.track("hotbar_inv_26") && !PovData.track("hotbar_inv_27")
            && !PovData.track("pov_future"), "POV schema is scoped");
        var incoming = (MapType) original.copy();
        var partial = incoming.getList("replays").getMap(0);
        partial.remove("bbs_pov_enabled");
        partial.getMap("keyframes").remove("hotbar_health");
        partial.getMap("keyframes").remove("pov_actions");
        partial.putString("label", "edited");
        var saved = FilmSaveMerge.merge(original, incoming, original, false, UUID.randomUUID());
        var merged = saved.getList("replays").getMap(0);
        require(merged.getBool("bbs_pov_enabled") && "edited".equals(merged.getString("label")), "mixed editor saves");
        require(BaseType.equals(merged.getMap("keyframes"), keys), "missing POV tracks retained");
        var clear = (MapType) original.copy();
        clear.getList("replays").getMap(0).getMap("keyframes").put("pov_actions", new ListType());
        var cleared = FilmSaveMerge.merge(original, clear, original, false, UUID.randomUUID());
        require(cleared.getList("replays").getMap(0).getMap("keyframes").getList("pov_actions").isEmpty(),
            "explicit POV action deletion");
        var take = channel("float", 8);
        take.getList("keyframes").getMap(0).putDouble("tick", 20);
        var recorded = ReplayMerge.mergeTrack(keys.get("hotbar_health"), take).asMap();
        require(keyframeValue(recorded, 0) == 20 && keyframeValue(recorded, 20) == 8
            && recorded.getList("keyframes").size() == 2, "POV take preserves earlier keys");
        var locks = new ListType();
        locks.add(new KeyframeLockData("pov", List.of(new KeyframeLockData.Range("hotbar_health", 0, 40)),
            UUID.randomUUID()).toData());
        actor.put(KeyframeLockData.KEY, locks);
        var locked = (MapType) original.copy();
        locked.getList("replays").getMap(0).getMap("keyframes").put("hotbar_health", recorded);
        var guarded = FilmSaveMerge.merge(original, locked, original, false, UUID.randomUUID());
        require(BaseType.equals(guarded.getList("replays").getMap(0).getMap("keyframes").get("hotbar_health"),
            keys.get("hotbar_health")), "POV channel lock retained");
        System.out.println("PASS POV mixed saves, actions, take, unknown clip and locks");
    }

    private static void checkFilmAssets() {
        var map = mergeBaseFilm();
        var replay = map.getList("replays").getMap(0);
        var form = new MapType();
        form.putString("model", "角色.v2");
        form.putString("texture", "assets:textures/a.png");
        form.putString("structure", "assets:rooms/stage");
        form.putString("video", "https://example.invalid/private");
        replay.put("form", form);
        var hand = new MapType();
        hand.putString("value", "assets:textures/hand.png");
        replay.getMap("keyframes").put("pov_hand_texture", hand);
        var paths = FilmAssets.references(map);
        require(paths.keySet().containsAll(List.of("models/角色.v2", "textures/a.png", "structures/rooms/stage.nbt",
            "textures/hand.png", "url")), "film asset paths");
        require(!paths.toString().contains("private"), "omit external URL details");
        System.out.println("PASS film dependencies and POV texture references");
    }

    private static void checkModelWatchBatch() {
        for (String suffix : List.of(".bbspart", ".cdntmp", ".bbsup", ".bbspart.tmp")) {
            require(AssetPaths.isTransferTemp(".transfer" + suffix), "staging file " + suffix);
            require(!AssetPaths.isTransferTemp("skin" + suffix + ".png"), "published file " + suffix);
        }
        var first = new ModelWatchBatch();
        var second = new ModelWatchBatch();
        first.recordScan();
        ModelWatchBatch.begin();
        require(!first.alreadyScanned(), "manual scan does not suppress a file change");
        first.recordScan();
        require(!second.alreadyScanned(), "independent model lists");
        second.recordScan();
        require(first.alreadyScanned() && second.alreadyScanned(), "one scan per model list");
        ModelWatchBatch.end();
        require(!first.alreadyScanned(), "outside the watcher batch");
        ModelWatchBatch.begin();
        require(!first.alreadyScanned() && !second.alreadyScanned(), "next batch refreshes both lists");
        ModelWatchBatch.end();
        System.out.println("PASS transfer staging files and model refresh batches");
    }

    private static void checkModelPathsAndReceipts() {
        var roots = ModelPathUtils.definitionRoots(List.of("models/角色.v2/config.json",
            "models/角色.v2/animations/walk.animation.json", "models/角色.v2/shapes/a.obj",
            "models/角色.v2/skins/独立/mesh.bbs.json"));
        require(roots.size() == 2, "model definitions exclude animations and shapes");
        for (String part : List.of("skins/夏/a.png", "textures/x/a.png", "animations/walk.animation.json", "shapes/a.obj")) {
            require("角色.v2".equals(ModelPathUtils.extractModelId("models/角色.v2/" + part, roots::contains)), "model " + part);
        }
        require("角色.v2/skins/独立".equals(ModelPathUtils.extractModelId(
            "models/角色.v2/skins/独立/textures/1.png", roots::contains)), "nested model");
        var entry = new AssetDownloadEntry(12, 1234, "a".repeat(64));
        require(entry.equals(AssetDownloadEntry.decode(entry.encode())), "manifest entry");
        var ack = new TogetherClientNetwork.UploadAck(entry.sha256());
        ack.receive(UUID.randomUUID(), entry.sha256(), true, "");
        ack.receive(ack.task, "b".repeat(64), true, "");
        require(!ack.done, "late receipt and wrong digest");
        ack.receive(ack.task, entry.sha256(), true, "");
        ack.receive(ack.task, "", false, "late rejection");
        require(ack.done && ack.ok, "first matching receipt wins");
        System.out.println("PASS nested model paths, manifest and late receipts");
    }

    private static void checkConcurrentCreate() throws java.io.IOException {
        var root = Files.createTempDirectory("together-race");
        var target = root.resolve("result");
        var first = Files.writeString(root.resolve("first"), "first");
        var second = Files.writeString(root.resolve("second"), "second");
        var start = new java.util.concurrent.CyclicBarrier(2);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var jobs = List.of(first, second).stream().map(path -> pool.submit(() -> {
                var base = AssetRevision.read(target);
                start.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return base.publish(path, target);
            })).toList();
            boolean won = jobs.get(0).get();
            require(won != jobs.get(1).get(), "one concurrent creation succeeds");
            require(Files.readString(target).equals(won ? "first" : "second"), "winner preserved");
            System.out.println("PASS concurrent first creation");
        } catch (Exception error) {
            throw new AssertionError(error);
        } finally {
            pool.shutdownNow();
            for (var path : List.of(first, second, target, root)) Files.deleteIfExists(path);
        }
    }

    private static void checkBundles() throws java.io.IOException {
        var root = Files.createTempDirectory("together-batches");
        var assets = root.toFile();
        var folder = Files.createDirectory(root.resolve("form_categories"));
        try {
            var first = Files.writeString(folder.resolve("0.json"), "{\"id\":\"a\"}");
            var second = Files.writeString(folder.resolve("1.json"), "{\"id\":\"b\"}");
            String group = "form_categories/";
            var original = AssetBundle.versionOnDisk(assets, group);
            var header = new AssetBundle.Header(UUID.randomUUID(), 0, 2, original);
            var swapFirst = stage(first, Files.readString(second));
            try (var pending = new AssetBundle.Incoming(header, group)) {
                require(pending.add(header, swapFirst), "stage first file");
                require(!pending.add(header, swapFirst), "no duplicate stage");
                require(AssetBundle.versionOnDisk(assets, group).equals(original), "staging keeps old version");
            }
            require(Files.notExists(swapFirst.temp()), "interrupted stage cleanup");
            var changes = List.of(stage(first, Files.readString(second)), stage(second, Files.readString(first)));
            var competing = List.of(stage(first, "{\"id\":\"x\"}"), stage(second, "{\"id\":\"y\"}"));
            try {
                AssetBundle.categoryOrder(assets, List.of(changes.get(0)));
                throw new AssertionError("duplicate category ID accepted");
            } catch (java.io.IOException expected) {
                require(AssetBundle.categoryOrder(assets, List.of()).equals(List.of("a", "b")), "unchanged categories");
            }
            require(!AssetBundle.publish(assets, changes, root, () -> false), "permission revoked");
            long scan = AssetBundle.beginScan();
            require(AssetBundle.validScan(scan), "initial manifest");
            require(AssetBundle.publish(assets, changes, root, () -> true), "complete reorder");
            require(!AssetBundle.validScan(scan), "discard manifest spanning a reorder");
            require(!original.equals(AssetBundle.versionOnDisk(assets, group)), "changed group digest");
            require(!AssetBundle.publish(assets, competing, root, () -> true), "stale category batch");
            require(AssetBundle.categoryOrder(assets, List.of()).equals(List.of("b", "a")), "stable category order");
            var model = Files.createDirectories(root.resolve("models/角色.v2"));
            var config = Files.writeString(model.resolve("config.json"), "old");
            var skin = Files.writeString(model.resolve("skin.png"), "old");
            var update = List.of(stage(config, "new"), stage(skin, "new"));
            Files.writeString(update.get(1).temp(), "short");
            require(!AssetBundle.publish(assets, update, root, () -> true), "reject corrupt skin");
            require(Files.readString(config).equals("old"), "config preserved");
            Files.writeString(update.get(1).temp(), "new");
            require(AssetBundle.publish(assets, update, root, () -> true), "complete model");
            System.out.println("PASS grouped assets, interrupted batch, category ID order, conflicting reorders and model integrity");
        } finally {
            try (var files = Files.walk(root)) {
                for (var file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static AssetBundle.Item stage(java.nio.file.Path file, String content) throws java.io.IOException {
        var temp = Files.writeString(Files.createTempFile(file.getParent(), ".test-", ".bbsup"), content);
        String path = file.getParent().getFileName() + "/" + file.getFileName();
        if (!path.startsWith("form_categories/")) path = "models/" + path;
        return new AssetBundle.Item(path, file, temp, AssetRevision.read(file).digest(),
            AssetRevision.read(temp).digest(), Files.size(temp));
    }

    private static void checkAssetHistory() throws java.io.IOException {
        var parent = Files.createTempDirectory("together-history");
        var assets = Files.createDirectory(parent.resolve("assets")).toFile();
        String key = "structures/file.txt";
        var file = AssetPaths.resolveSafe(assets, key);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "one");
            String original = AssetHistory.change(assets, "info", key, "");
            var incoming = file.resolveSibling("incoming.bbsup");
            Files.writeString(incoming, "two");
            var revision = AssetRevision.read(file);
            try (var backup = AssetHistory.prepare(assets, key, file, revision)) {
                require(backup.publish(revision, incoming, file), "publish with backup");
            }
            String second = AssetHistory.change(assets, "info", key, "");
            try {
                AssetHistory.change(assets, "delete", key, original);
                throw new AssertionError("stale delete accepted");
            } catch (java.io.IOException expected) {
                require(Files.readString(file).equals("two"), "stale delete retained local content");
            }
            var current = AssetRevision.read(file);
            try (var backup = AssetHistory.prepare(assets, key, file, current)) {
                Files.writeString(file, "external change");
                require(!backup.publish(current, incoming, file), "stale rollback refused");
                require(Files.readString(AssetHistory.archive(assets, "previous", key)).equals("one"), "archive survives conflict");
            }
            Files.writeString(file, "two");
            AssetHistory.change(assets, "rollback", key, second);
            require(Files.readString(file).equals("one"), "previous revision restored");
            AssetHistory.change(assets, "delete", key, original);
            require(Files.notExists(file) && AssetHistory.removals(assets).get(key).equals(original), "explicit file removal");
            AssetHistory.change(assets, "restore", key, original);
            require(Files.readString(file).equals("one") && AssetHistory.removals(assets).isEmpty(), "restore removed version");
            String category = "form_categories/0.json";
            var slot = assets.toPath().resolve(category);
            Files.createDirectories(slot.getParent());
            Files.writeString(slot, "{\"id\":\"one\"}");
            var categoryVersion = AssetHistory.change(assets, "info", category, "");
            AssetHistory.change(assets, "delete", category, categoryVersion);
            require(AssetHistory.removals(assets).containsKey(category), "last category removed");
            AssetHistory.change(assets, "restore", category, categoryVersion);
            require(AssetBundle.categoryOrder(assets, List.of()).equals(List.of("one")), "last category restored");
            System.out.println("PASS asset history, stale delete, last category removal, restore and rollback");
        } finally {
            try (var files = Files.walk(parent)) {
                for (var path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void checkAssetRevisions() throws java.io.IOException {
        var root = Files.createTempDirectory("together-assets");
        var target = root.resolve("result");
        var first = root.resolve("first");
        var second = root.resolve("second");
        try {
            Files.writeString(first, "first");
            Files.writeString(second, "other");
            var empty = AssetRevision.read(target);
            var competing = AssetRevision.read(target);
            require(empty.publish(first, target), "first exclusive create");
            require(!competing.publish(second, target) && Files.readString(target).equals("first"), "concurrent create");
            var baseline = AssetRevision.read(target);
            require(!baseline.matches("", AssetRevision.read(second).digest()), "missing base rejects overwrite");
            require(baseline.matches("", baseline.digest()), "identical retry");
            var time = Files.getLastModifiedTime(target);
            Files.writeString(target, "third");
            Files.setLastModifiedTime(target, time);
            var updated = AssetRevision.read(target);
            require(!updated.matches(baseline.digest(), AssetRevision.read(second).digest()), "identical size and mtime");
            require(updated.publish(second, target) && Files.readString(target).equals("other"), "versioned replace");
            for (int length : new int[] {511, 512, 513, 1024, 1025}) {
                String path = "模".repeat(length);
                require(AssetPaths.isPublishable(path) == (length <= AssetPaths.MAX_PATH), "path limit " + length);
                if (length > AssetPaths.MAX_PATH) continue;
                var buf = new PacketByteBuf(Unpooled.buffer());
                try {
                    buf.writeString(path, AssetPaths.MAX_PATH);
                    require(buf.readString(AssetPaths.MAX_PATH).equals(path), "Unicode path " + length);
                } finally {
                    buf.release();
                }
            }
            require(!AssetPaths.isPublishable("models/test/.old") && !AssetPaths.isPublishable("a.bbsup"),
                "exclude backup and staging");
            Files.writeString(second, "{}");
            var stub = AssetTransferClient.LocalFile.read(second);
            require(AssetUploadReview.possibleStub("a.json", stub), "old JSON placeholder");
            Files.writeString(second, "{ }");
            require(!AssetUploadReview.possibleStub("a.json", AssetTransferClient.LocalFile.read(second)), "edited JSON");
            System.out.println("PASS asset revisions, exclusive creation, retries, path limits and placeholders");
        } finally {
            Files.deleteIfExists(target);
            Files.deleteIfExists(first);
            Files.deleteIfExists(second);
            Files.deleteIfExists(root);
        }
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

        var shifted = (MapType) base.copy();
        shifted.getList("camera").add(0, clip("Intro", 3));
        var edited = (MapType) base.copy();
        edited.getList("camera").getMap(1).putDouble("x", 8);
        var inserted = FilmSaveMerge.merge(base, edited, shifted, false, saver).getList("camera");
        require(inserted.size() == 3 && clipX(inserted, "Intro") == 3 && clipX(inserted, "B") == 8,
            "save after another editor inserts the first clip");
        var shortened = (MapType) base.copy();
        shortened.getList("camera").remove(0);
        var removed = FilmSaveMerge.merge(base, edited, shortened, false, saver).getList("camera");
        require(removed.size() == 1 && clipX(removed, "B") == 8,
            "save after another editor removes the first clip");

        var reordered = (MapType) shifted.copy();
        var reorderedClips = reordered.getList("camera");
        reorderedClips.add(reorderedClips.get(0));
        reorderedClips.remove(0);
        var originalOrder = (MapType) shifted.copy();
        originalOrder.getList("camera").getMap(1).putDouble("x", 7);
        reorderedClips.getMap(1).putDouble("x", 5);
        var combined = FilmSaveMerge.merge(shifted, originalOrder, reordered, false, saver).getList("camera");
        require(combined.size() == 3 && clipX(combined, "A") == 7 && clipX(combined, "B") == 5,
            "three-clip rotation preserves both editors' changes");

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
        require(!FilmSyncMetadata.tracked(List.of()) && !FilmSyncMetadata.tracked(List.of("other")), "untracked paths");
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
        var packet = new PacketByteBuf(Unpooled.buffer());
        try {
            FilmSyncMetadata.writePath(packet, path);
            FilmSyncMetadata.writeUndoValue(packet, empty);
            FilmSyncMetadata.writeUndoValue(packet, stored.toData());
            require(FilmSyncMetadata.readPath(packet).equals(path), "undo path");
            require(BaseType.equals(DataStorageUtils.readFromBytes(FilmSyncMetadata.readUndoValue(packet)), empty),
                "empty timeline in undo packet");
            require(BaseType.equals(DataStorageUtils.readFromBytes(FilmSyncMetadata.readUndoValue(packet)), stored.toData())
                && !packet.isReadable(), "undo expected state");
        } finally {
            packet.release();
        }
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
        var duplicate = (ListType) shifted.copy();
        duplicate.add(shifted.getMap(0).copy());
        require(!ClipLockGuard.canReplaceCamera(stored, duplicate, editor, true), "duplicate clip lock");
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
            for (int length : new int[] {-1, 0, Integer.MAX_VALUE}) {
                buf.clear();
                buf.writeInt(length);
                reject(() -> FilmSyncMetadata.readUndoValue(buf));
            }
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
