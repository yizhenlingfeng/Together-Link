package mchorse.bbs_together.network;

import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_together.TogetherSettings;
import mchorse.bbs_together.sync.AssetSyncTracker;
import mchorse.bbs_together.ui.TransferConsentUi;
import mchorse.bbs_together.utils.AssetPaths;
import mchorse.bbs_together.utils.FileHashes;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.PacketByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Stages each asset batch until its files match the approved manifest. */
final class AssetTransferClient {
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/AssetTransfer");
    private static final String REVIEW = "assets";
    private static final int WINDOW = 16;
    private static final int RETRIES = 2;
    private static final long QUEUE_TIMEOUT_MS = 180_000L;
    private static final long STALL_TIMEOUT_MS = 45_000L;
    private static final Map<UUID, Attempt> ATTEMPTS = new ConcurrentHashMap<>();
    private static final ThreadPoolExecutor WRITER = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32), r -> worker(r, "AssetWrite"), (r, executor) -> {
            try { executor.getQueue().put(r); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
    private static final ThreadPoolExecutor CDN = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(WINDOW), r -> worker(r, "CdnDownload"));
    private static final ThreadPoolExecutor SCAN = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(32), r -> worker(r, "AssetReview"), new ThreadPoolExecutor.DiscardOldestPolicy());
    private static final java.util.concurrent.ScheduledExecutorService TIMER =
        Executors.newSingleThreadScheduledExecutor(r -> worker(r, "AssetTimeout"));

    private static volatile Manifest manifest;
    private static volatile Batch batch;
    private static Plan pending;
    private static Plan declined;

    static {
        TIMER.scheduleWithFixedDelay(() -> {
            Batch current = batch;
            if (current == null || !current.active()) return;
            MinecraftClient.getInstance().execute(() -> {
                if (!current.active() || !checkSources(current)) return;
                long now = System.currentTimeMillis();
                for (Attempt attempt : ATTEMPTS.values()) {
                    if (attempt.batch == current && attempt.stalled(now)) fail(attempt, "stalled");
                }
            });
        }, 5L, 5L, TimeUnit.SECONDS);
    }

    private AssetTransferClient() {}

    /** Accessed only by the single asset scanner for this connection. */
    static final class SyncGuard {
        private static final long WINDOW_MS = TimeUnit.MINUTES.toMillis(2);
        private static final long COOLDOWN_MS = TimeUnit.MINUTES.toMillis(5);
        private static final int REVERSAL_LIMIT = 2;
        private record Transfer(AssetSyncTracker.Dir direction, long time, int reversals) {}
        private final Map<String, Transfer> last = new HashMap<>();

        boolean allow(String path, AssetSyncTracker.Dir direction, boolean manual, long now) {
            Transfer previous = last.get(path);
            int reversals = 0;
            if (!manual && previous != null) {
                long elapsed = now - previous.time;
                if (previous.reversals >= REVERSAL_LIMIT && elapsed < COOLDOWN_MS) return false;
                if (previous.direction != direction && elapsed < WINDOW_MS) reversals = previous.reversals + 1;
            }
            last.put(path, new Transfer(direction, now, reversals));
            if (reversals < REVERSAL_LIMIT) return true;
            LOGGER.warn("Pausing automatic sync of {} for 5 minutes after repeated direction changes", path);
            return false;
        }
    }

    private static Thread worker(Runnable action, String name) {
        Thread thread = new Thread(action, "BBSTogether-" + name);
        thread.setDaemon(true);
        return thread;
    }

    record Manifest(TogetherClientConsent.Session session, long version, Map<String, AssetDownloadEntry> entries,
                    Map<String, String> removed) {
        boolean active() {
            return session.active() && manifest == this;
        }

        boolean sameFile(Manifest other, String path) {
            return session == other.session && Objects.equals(entries.get(path), other.entries.get(path))
                && Objects.equals(removed.get(path), other.removed.get(path));
        }
    }

    static Manifest install(TogetherClientConsent.Session session, long version,
                            Map<String, AssetDownloadEntry> entries, Map<String, String> removed, boolean unchanged) {
        if (!session.active()) return null;
        Manifest current = manifest;
        if (current != null && current.session == session && current.version == version
            && (unchanged || current.entries.equals(entries) && current.removed.equals(removed))) return current;
        if (unchanged) return null;
        Manifest next = new Manifest(session, version, Map.copyOf(entries), Map.copyOf(removed));
        synchronized (session) {
            if (!session.active()) return null;
            Batch currentBatch = batch;
            if (currentBatch != null && !currentBatch.matches(next)) {
                stopBatch();
                TogetherClientNetwork.assetDownloadCancelled();
            }
            manifest = next;
        }
        clearReview();
        return next;
    }

    static Manifest current(TogetherClientConsent.Session session) {
        Manifest current = manifest;
        return current != null && current.session == session && current.active() ? current : null;
    }

    static long version(TogetherClientConsent.Session session) {
        Manifest current = current(session);
        return current == null ? 0L : current.version;
    }

    static boolean unchangedForUpload(Manifest original, String path) {
        Manifest current = manifest;
        return current != null && current.active() && current.sameFile(original, path);
    }

    static void scan(Runnable scan) {
        SCAN.execute(scan);
    }

    static void reset() {
        manifest = null;
        clearReview();
        stopBatch();
        SCAN.getQueue().clear();
    }

    private static void clearReview() {
        TransferConsentUi.remove(REVIEW);
        pending = null;
        declined = null;
    }

    private static void stopBatch() {
        Batch current = batch;
        if (current == null) return;
        synchronized (current.plan.manifest.session) {
            if (batch != current) return;
            batch = null;
        }
        CDN.getQueue().clear();
        for (Attempt attempt : ATTEMPTS.values()) {
            if (attempt.batch == current && ATTEMPTS.remove(attempt.id, attempt)) {
                if (attempt.verified) receipt(attempt, AssetBundle.root(attempt.change().path).isEmpty());
                attempt.discard();
            }
        }
    }

    enum Operation { CREATE, REPLACE, DELETE }

    record LocalFile(long size, FileTime modified, FileTime created, Object key, String sha256) {
        static LocalFile read(Path target) throws IOException {
            BasicFileAttributes attrs = attributes(target);
            if (attrs == null) return null;
            if (!attrs.isRegularFile()) throw new IOException("Asset target is not a regular file");
            String hash = FileHashes.sha256(target);
            LocalFile snapshot = new LocalFile(attrs.size(), attrs.lastModifiedTime(), attrs.creationTime(), attrs.fileKey(), hash);
            if (hash == null || !snapshot.matchesAttributes(attributes(target))) throw new IOException("Asset changed during review");
            return snapshot;
        }

        private boolean matchesAttributes(BasicFileAttributes attrs) {
            return attrs != null && attrs.isRegularFile() && size == attrs.size()
                && modified.equals(attrs.lastModifiedTime()) && created.equals(attrs.creationTime())
                && Objects.equals(key, attrs.fileKey());
        }

        private static BasicFileAttributes attributes(Path target) throws IOException {
            try { return Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); }
            catch (NoSuchFileException e) { return null; }
        }
    }

    record Change(String path, Path target, LocalFile local, AssetDownloadEntry entry, Operation operation) {
        boolean download() {
            return operation == Operation.CREATE || operation == Operation.REPLACE;
        }

        long bytes() {
            return download() ? entry.size() : 0L;
        }

        private void checkTarget() throws IOException {
            if (!Objects.equals(target, AssetPaths.resolveSafe(BBSMod.getAssetsFolder(), path))) throw new IOException("Asset path changed");
            BasicFileAttributes attrs = LocalFile.attributes(target);
            if (local == null ? attrs != null : !local.matchesAttributes(attrs)) throw new IOException("Local asset changed");
        }

        private void checkContents() throws IOException {
            checkTarget();
            if (!Objects.equals(local, LocalFile.read(target))) throw new IOException("Local asset changed");
        }
    }

    private record Plan(Manifest manifest, String server, CdnDownloader.Source cdn, List<Change> changes,
                        Map<String, Long> modelBytes) {}
    private record Job(Change change, int retries, boolean cdn) {}

    static void review(Manifest source, List<Change> changes, Map<String, Long> modelBytes, boolean manual) {
        if (!source.active() || batch != null) return;
        if (!manual && (pending != null || !TogetherSettings.assetSyncDownload.get())) return;
        if (changes.isEmpty()) {
            TransferConsentUi.remove(REVIEW);
            pending = null;
            return;
        }
        Plan plan = new Plan(source, TransferConsentUi.serverAddress(), downloadSource(changes), List.copyOf(changes), modelBytes);
        if (!manual && plan.equals(declined)) return;
        pending = plan;
        TransferConsentUi.offer(REVIEW, TransferConsentUi.text("assets"),
            () -> details(plan.server, plan.cdn, plan.changes, plan.modelBytes),
            () -> approve(plan, manual), () -> {
                if (pending == plan) {
                    pending = null;
                    declined = plan;
                }
            });
    }

    private static CdnDownloader.Source downloadSource(List<Change> changes) {
        CdnDownloader.Source cdn = CdnDownloader.configured();
        return cdn != null && changes.stream().anyMatch(change -> change.download() && cdn.serves(change.bytes())) ? cdn : null;
    }

    private static List<IKey> details(String server, CdnDownloader.Source cdn, List<Change> changes,
                                      Map<String, Long> modelBytes) {
        List<IKey> lines = new ArrayList<>();
        lines.add(TransferConsentUi.text("source_server").format(server));
        if (cdn != null) lines.add(TransferConsentUi.text("source_cdn").format(cdn.base().toASCIIString()));
        long total = changes.stream().mapToLong(Change::bytes).sum();
        lines.add(TransferConsentUi.text("asset_total").format(changes.size(), total));
        if (changes.stream().anyMatch(change -> change.operation == Operation.REPLACE)) {
            lines.add(TransferConsentUi.text("asset_conflict"));
        }
        long limit = TogetherClientNetwork.clientMaxAssetBytes() / (1024L * 1024L);
        lines.add(TransferConsentUi.text("file_ceiling").format(limit));
        modelBytes.forEach((model, bytes) -> lines.add(TransferConsentUi.text("model_total").format(model, bytes)));
        for (Change change : changes) {
            if (cdn != null && change.download() && !cdn.serves(change.bytes())) lines.add(TransferConsentUi.text("server_only"));
            String key = switch (change.operation) {
                case CREATE -> "asset_create";
                case REPLACE -> "asset_replace";
                case DELETE -> "asset_delete";
            };
            long size = change.download() ? change.bytes() : change.local.size;
            lines.add(TransferConsentUi.text(key).format(change.path, size));
        }
        return lines;
    }

    private static void approve(Plan plan, boolean manual) {
        if (pending != plan || !plan.manifest.active() || batch != null) return;
        pending = null;
        if (!manual && !TogetherSettings.assetSyncDownload.get()) return;
        if (!plan.server.equals(TransferConsentUi.serverAddress()) || !sourceMatches(plan)) {
            review(plan.manifest, plan.changes, plan.modelBytes, true);
            return;
        }
        declined = null;
        Batch next = new Batch(plan);
        batch = next;
        TogetherClientNetwork.assetDownloadStarted(plan.changes.size());
        for (Change change : plan.changes) AssetSyncTracker.pending(change.path, AssetSyncTracker.Dir.DOWNLOAD);
        pump(next);
    }

    private static boolean sourceMatches(Plan plan) {
        return Objects.equals(plan.cdn, downloadSource(plan.changes));
    }

    private static boolean checkSources(Batch current) {
        if (sourceMatches(current.plan)) return true;
        stopBatch();
        TogetherClientNetwork.assetDownloadCancelled();
        TogetherClientNetwork.sendManifestVersionQuery();
        return false;
    }

    private static void pump(Batch current) {
        if (!current.active() || !checkSources(current)) return;
        while (current.inFlight < WINDOW && !current.waiting.isEmpty()) {
            Job job = current.waiting.removeFirst();
            Attempt attempt = new Attempt(current, job);
            current.inFlight++;
            ATTEMPTS.put(attempt.id, attempt);
            if (job.cdn) {
                try {
                    CDN.execute(attempt.cdnTask);
                } catch (RejectedExecutionException e) {
                    remove(attempt);
                    current.waiting.addFirst(new Job(job.change, job.retries, false));
                }
            } else {
                request(attempt);
            }
        }
        if (current.inFlight == 0 && current.delayed == 0 && current.waiting.isEmpty()) {
            if (current.groups.isEmpty() && current.local.isEmpty()) batch = null;
            else if (!current.applying) {
                current.applying = true;
                WRITER.execute(() -> {
                    for (List<Change> group : current.groups.values()) {
                        if (!current.active()) return;
                        applyGroup(current, group);
                    }
                    applyLocal(current.plan.manifest.session, current.local, current);
                });
            }
        }
    }

    private static void request(Attempt attempt) {
        synchronized (attempt.batch.plan.manifest.session) {
            if (!attempt.allowed()) return;
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeShort(1);
            buf.writeUuid(attempt.id);
            buf.writeString(attempt.change().path, AssetPaths.MAX_PATH);
            buf.writeString(attempt.change().entry.sha256(), 64);
            TogetherClientNetworking.send(TogetherServerNetwork.SERVER_ASSET_REQUEST, buf);
        }
    }

    static void receive(PacketByteBuf buf) {
        if (!buf.isReadable(24)) return;
        Attempt attempt = ATTEMPTS.get(buf.readUuid());
        if (attempt == null || attempt.job.cdn || !attempt.allowed()) return;
        long offset = buf.readLong();
        int length = buf.readableBytes();
        if (!attempt.reserve(offset, length)) return;
        byte[] bytes = new byte[length];
        buf.readBytes(bytes);
        WRITER.execute(() -> {
            try {
                if (attempt.write(bytes, length)) publish(attempt);
            }
            catch (IOException e) {
                reportFailure(attempt, "invalid_contents", e);
            }
        });
    }

    static void rejected(PacketByteBuf buf) {
        if (!buf.isReadable(17)) return;
        Attempt attempt = ATTEMPTS.get(buf.readUuid());
        if (attempt == null || attempt.job.cdn || !attempt.allowed()) return;
        String reason = buf.readString(32);
        MinecraftClient.getInstance().execute(() -> fail(attempt, reason));
    }

    private static void fetchCdn(Attempt attempt) {
        if (!attempt.allowed()) return;
        attempt.progress = System.currentTimeMillis();
        try (CdnDownloader.Download request = attempt.http;
             InputStream stream = request.open(attempt.batch.plan.cdn, attempt.change().path, attempt.change().bytes(),
                 attempt.batch.plan.manifest.session, attempt::allowed)) {
            byte[] bytes = new byte[64 * 1024];
            for (int count; (count = stream.read(bytes)) >= 0;) {
                if (!attempt.allowed()) return;
                if (count > 0) attempt.write(bytes, count);
            }
            attempt.verify();
            publish(attempt);
        }
        catch (Exception e) {
            reportFailure(attempt, "cdn_failed", e);
        }
    }

    private static void publish(Attempt attempt) throws IOException {
        if (!attempt.allowed()) return;
        Change change = attempt.change();
        AssetRevision revision;
        try {
            change.checkTarget();
            revision = AssetRevision.read(change.target);
            String base = change.local == null ? "" : change.local.sha256;
            if (!base.equals(revision.digest())) throw new IOException("Local asset changed during download");
        } catch (IOException e) {
            reportFailure(attempt, "local_changed", e);
            return;
        }
        TogetherClientConsent.Session session = attempt.batch.plan.manifest.session;
        synchronized (session) {
            if (!attempt.allowed()) return;
            change.checkTarget();
            Path temp = attempt.temp;
            if (temp == null) return;
            if (change.entry.modified() > 0L) Files.setLastModifiedTime(temp, FileTime.fromMillis(change.entry.modified()));
            if (AssetBundle.root(change.path).isEmpty()) {
                if (!revision.publish(temp, change.target)) {
                    throw new IOException("Local asset changed during download");
                }
                TogetherClientNetwork.assetFileWritten(change.path, change.target, change.entry.sha256());
            }
            attempt.verified = true;
        }
        MinecraftClient.getInstance().execute(() -> finish(attempt));
    }

    private static void reportFailure(Attempt attempt, String reason, Exception e) {
        if (attempt.allowed()) {
            LOGGER.debug("Asset transfer {} failed ({})", attempt.change().path, reason, e);
            MinecraftClient.getInstance().execute(() -> fail(attempt, reason));
        }
    }

    private static void fail(Attempt attempt, String reason) {
        Batch current = attempt.batch;
        if (!current.active() || !checkSources(current)) return;
        synchronized (current.plan.manifest.session) {
            if (!attempt.allowed() || attempt.verified) return;
            ATTEMPTS.remove(attempt.id, attempt);
        }
        Job job = attempt.job;
        if ("changed".equals(reason) || "local_changed".equals(reason)) {
            settle(attempt, false);
            TogetherClientNetwork.sendManifestVersionQuery();
            return;
        }
        if (job.cdn) {
            current.waiting.addFirst(new Job(job.change, job.retries, false));
        } else if (job.retries < RETRIES && !"too_large".equals(reason)) {
            current.delayed++;
            TIMER.schedule(() -> MinecraftClient.getInstance().execute(() -> {
                if (!current.active()) return;
                current.delayed--;
                current.waiting.addFirst(new Job(job.change, job.retries + 1, false));
                pump(current);
            }), 2L * (job.retries + 1), TimeUnit.SECONDS);
        } else {
            settle(attempt, false);
            return;
        }
        remove(attempt);
        pump(current);
    }

    private static void finish(Attempt attempt) {
        Batch current = attempt.batch;
        if (!current.active() || ATTEMPTS.get(attempt.id) != attempt) return;
        if (AssetBundle.root(attempt.change().path).isEmpty()) {
            settle(attempt, true);
            return;
        }
        // Release the transfer slot but retain the verified temp until the whole set is ready.
        current.staged.put(attempt.change(), attempt);
        current.inFlight--;
        pump(current);
    }

    private static void applyGroup(Batch current, List<Change> group) {
        var session = current.plan.manifest.session;
        List<AssetBundle.Item> items = new ArrayList<>();
        boolean success = false;
        try {
            for (Change change : group) {
                Attempt attempt = current.staged.get(change);
                if (change.download() && (attempt == null || !attempt.allowed())) throw new IOException("Incomplete download");
                change.checkTarget();
                items.add(new AssetBundle.Item(change.path, change.target, attempt == null ? null : attempt.temp,
                    change.local == null ? "" : change.local.sha256, change.entry == null ? "" : change.entry.sha256(), change.bytes()));
            }
            success = AssetBundle.publish(BBSMod.getAssetsFolder(), items, session,
                () -> current.active() && sourceMatches(current.plan));
            if (success) {
                for (var item : items) {
                    TogetherClientNetwork.assetFileWritten(item.path(), item.target(), item.temp() == null ? null : item.digest());
                }
            }
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not apply asset group {}", AssetBundle.root(group.get(0).path), failure);
        }
        boolean applied = success;
        MinecraftClient.getInstance().execute(() -> {
            if (!current.active()) return;
            if (applied) mchorse.bbs_mod.BBSResources.markAssetsChanged();
            for (Change change : group) {
                Attempt attempt = current.staged.get(change);
                if (change.download() && attempt == null) continue;
                if (attempt != null) {
                    receipt(attempt, applied);
                    ATTEMPTS.remove(attempt.id, attempt);
                    attempt.discard();
                }
                TogetherClientNetwork.assetDownloadSettled(change.path, applied);
            }
        });
    }

    private static void receipt(Attempt attempt, boolean success) {
        if (attempt.job.cdn) {
            LOGGER.debug("CDN transfer task={} applied={} bytes={}", attempt.id, success, attempt.change().bytes());
        } else if (attempt.batch.plan.manifest.session.active()) {
            PacketByteBuf receipt = PacketByteBufs.create();
            receipt.writeUuid(attempt.id);
            receipt.writeString(attempt.change().entry.sha256(), 64);
            receipt.writeBoolean(success);
            TogetherClientNetworking.send(TogetherServerNetwork.SERVER_ASSET_APPLIED, receipt);
        }
    }

    private static void settle(Attempt attempt, boolean success) {
        receipt(attempt, success);
        remove(attempt);
        TogetherClientNetwork.assetDownloadSettled(attempt.change().path, success);
        pump(attempt.batch);
    }

    private static void remove(Attempt attempt) {
        ATTEMPTS.remove(attempt.id, attempt);
        attempt.discard();
        attempt.batch.inFlight--;
    }

    static void reviewModelDeletion(MinecraftClient client, TogetherClientConsent.Session session, String modelId) {
        if (session == null || modelId == null || modelId.isEmpty() || !TogetherSettings.assetSyncDownload.get()) return;
        String modelPath = "models/" + modelId;
        scan(() -> {
            if (!session.active()) return;
            Path dir = AssetPaths.resolveSafe(BBSMod.getAssetsFolder(), modelPath);
            if (dir == null || !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return;
            List<Change> changes = new ArrayList<>();
            try (var paths = Files.walk(dir)) {
                for (Path file : paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                    if (!session.active()) return;
                    String path = modelPath + "/" + dir.relativize(file).toString().replace(java.io.File.separatorChar, '/');
                    if (!AssetPaths.isPublishable(path) || !file.equals(AssetPaths.resolveSafe(BBSMod.getAssetsFolder(), path))) continue;
                    LocalFile snapshot = LocalFile.read(file);
                    if (snapshot != null) changes.add(new Change(path, file, snapshot, null, Operation.DELETE));
                }
            }
            catch (IOException e) {
                LOGGER.debug("Could not review local model {}", modelId, e);
                return;
            }
            if (changes.isEmpty()) return;
            client.execute(() -> {
                if (!session.active() || !TogetherSettings.assetSyncDownload.get()) return;
                TransferConsentUi.offer("delete:" + modelId, TransferConsentUi.text("delete_model").format(modelId),
                    () -> details(TransferConsentUi.serverAddress(), null, changes, Map.of()),
                    () -> {
                        if (!TogetherSettings.assetSyncDownload.get()) return;
                        // A model deletion only names a folder. Never silently remove private or edited files.
                        if (!TogetherSettings.assetSyncReceive.get() && changes.stream().anyMatch(change ->
                            !change.local.sha256.equals(session.sharedDigests.get(change.path)))) return;
                        WRITER.execute(() -> removeModel(session, changes));
                    }, () -> {});
            });
        });
    }

    private static void removeModel(TogetherClientConsent.Session session, List<Change> changes) {
        if (!session.active()) return;
        try {
            List<AssetBundle.Item> items = new ArrayList<>();
            for (Change change : changes) {
                change.checkTarget();
                items.add(new AssetBundle.Item(change.path, change.target, null, change.local.sha256, "", 0L));
            }
            if (AssetBundle.publish(BBSMod.getAssetsFolder(), items, session, session::active)) {
                for (Change change : changes) TogetherClientNetwork.assetFileWritten(change.path, change.target, null);
            }
        } catch (IOException failure) {
            LOGGER.warn("Could not remove reviewed model {}", AssetBundle.root(changes.get(0).path), failure);
        }
    }

    private static void applyLocal(TogetherClientConsent.Session session, List<Change> changes, Batch current) {
        for (Change change : changes) {
            if (!current.active()) return;
            boolean success = false;
            try {
                change.checkContents();
                synchronized (session) {
                    if (!current.active() || !sourceMatches(current.plan)) return;
                    change.checkTarget();
                    if (change.operation != Operation.DELETE) throw new IOException("Unexpected local operation");
                    Files.delete(change.target);
                    TogetherClientNetwork.assetFileWritten(change.path, change.target, null);
                    success = true;
                }
            }
            catch (IOException e) {
                LOGGER.debug("Could not apply reviewed asset operation for {}", change.path, e);
            }
            boolean applied = success;
            MinecraftClient.getInstance().execute(() -> {
                if (current.active()) TogetherClientNetwork.assetDownloadSettled(change.path, applied);
            });
        }
        MinecraftClient.getInstance().execute(() -> {
            if (current.active()) batch = null;
        });
    }

    private static final class Batch {
        final Plan plan;
        final ArrayDeque<Job> waiting = new ArrayDeque<>();
        final List<Change> local = new ArrayList<>();
        final Map<String, List<Change>> groups = new LinkedHashMap<>();
        final Map<Change, Attempt> staged = new HashMap<>();
        int inFlight;
        int delayed;
        boolean applying;

        Batch(Plan plan) {
            this.plan = plan;
            for (Change change : plan.changes) {
                String group = AssetBundle.root(change.path);
                if (!group.isEmpty()) groups.computeIfAbsent(group, ignored -> new ArrayList<>()).add(change);
                if (change.download()) waiting.add(new Job(change, 0, plan.cdn != null && plan.cdn.serves(change.bytes())));
                else if (group.isEmpty()) local.add(change);
            }
        }

        boolean matches(Manifest next) {
            for (Change change : plan.changes) {
                if (!next.sameFile(plan.manifest, change.path)) return false;
            }
            for (var entry : next.entries.entrySet()) {
                if (groups.containsKey(AssetBundle.root(entry.getKey())) && !next.sameFile(plan.manifest, entry.getKey())) return false;
            }
            for (String path : plan.manifest.entries.keySet()) {
                if (groups.containsKey(AssetBundle.root(path)) && !next.entries.containsKey(path)) return false;
            }
            return true;
        }

        boolean active() {
            return batch == this && plan.manifest.session.active();
        }
    }

    private static final class Attempt {
        final UUID id = UUID.randomUUID();
        final Batch batch;
        final Job job;
        final CdnDownloader.Download http;
        final Runnable cdnTask;
        final long created = System.currentTimeMillis();
        final MessageDigest digest;
        volatile long progress;
        volatile boolean cancelled;
        volatile boolean verified;
        private boolean lastQueued;
        private long queued;
        private long written;
        private volatile Path temp;
        private OutputStream out;

        Attempt(Batch batch, Job job) {
            this.batch = batch;
            this.job = job;
            http = job.cdn ? new CdnDownloader.Download() : null;
            cdnTask = job.cdn ? () -> fetchCdn(this) : null;
            try { digest = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        }

        Change change() {
            return job.change;
        }

        boolean allowed() {
            return !cancelled && batch.active() && ATTEMPTS.get(id) == this && sourceMatches(batch.plan);
        }

        boolean stalled(long now) {
            long last = progress;
            return !verified && (last == 0L ? now - created > QUEUE_TIMEOUT_MS : now - last > STALL_TIMEOUT_MS);
        }

        synchronized boolean reserve(long offset, int length) {
            if (!allowed() || lastQueued || offset != queued || length > AssetDownloadEntry.CHUNK_BYTES
                || length > change().bytes() - queued || (length == 0 && change().bytes() != 0L)) return false;
            queued += length;
            lastQueued = queued == change().bytes();
            progress = System.currentTimeMillis();
            return true;
        }

        synchronized boolean write(byte[] bytes, int count) throws IOException {
            if (!allowed()) return false;
            Change change = change();
            if (count > change.bytes() - written) throw new IOException("Asset exceeds its approved size");
            if (out == null) {
                change.checkTarget();
                Files.createDirectories(change.target.getParent());
                Path stage = change.target.resolveSibling("." + id + (job.cdn ? ".cdntmp" : ".bbspart"));
                out = Files.newOutputStream(stage, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                temp = stage;
            }
            out.write(bytes, 0, count);
            digest.update(bytes, 0, count);
            written += count;
            progress = System.currentTimeMillis();
            AssetSyncTracker.active(change.path, AssetSyncTracker.Dir.DOWNLOAD);
            if (!job.cdn && written == change.bytes()) {
                verify();
                return true;
            }
            return false;
        }

        synchronized void verify() throws IOException {
            if (!allowed()) throw new IOException("Asset approval expired");
            if (out != null) {
                out.close();
                out = null;
            }
            if (written != change().bytes() || !change().entry.sha256().equals(HexFormat.of().formatHex(digest.digest()))) {
                throw new IOException("Asset does not match the approved digest and size");
            }
        }

        void discard() {
            if (cdnTask != null) CDN.remove(cdnTask);
            synchronized (this) {
                cancelled = true;
                if (out != null) {
                    try { out.close(); }
                    catch (IOException ignored) {}
                    out = null;
                }
                if (temp != null) {
                    try { Files.deleteIfExists(temp); }
                    catch (IOException e) { LOGGER.debug("Could not remove asset staging file {}", temp, e); }
                    temp = null;
                }
            }
            if (http != null) http.close();
        }
    }
}
