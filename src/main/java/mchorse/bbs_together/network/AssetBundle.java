package mchorse.bbs_together.network;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.locks.StampedLock;
import java.util.function.BooleanSupplier;
import mchorse.bbs_mod.data.DataToString;
import mchorse.bbs_together.utils.AssetPaths;
import mchorse.bbs_together.utils.FileHashes;
import org.slf4j.LoggerFactory;

/** One review version for the numbered categories or a tree of related model files. */
final class AssetBundle {
    static final int MAX_FILES = 16384;
    private static final String CATEGORIES = "form_categories/";
    private static final StampedLock PUBLICATION = new StampedLock();

    // Manifests may take seconds to hash. Retry a scan that overlapped the final
    // moves instead of blocking a writer or advertising half of a batch.
    static long beginScan() {
        return PUBLICATION.tryOptimisticRead();
    }

    static boolean validScan(long stamp) {
        return PUBLICATION.validate(stamp);
    }

    record Header(UUID id, int index, int count, String base) {
        boolean last() { return index + 1 == count; }
    }

    record Item(String path, Path target, Path temp, String base, String digest, long size) {}

    /** Only the server's single writer mutates a pending set. Idle sets are closed on disconnect or timeout. */
    static final class Incoming implements AutoCloseable {
        final Header first;
        final String group;
        final List<Item> items = new ArrayList<>();
        long expires;

        Incoming(Header first, String group) {
            this.first = first;
            this.group = group;
        }

        boolean add(Header header, Item item) {
            if (!first.id.equals(header.id) || !first.base.equals(header.base) || first.count != header.count
                || !group.equals(root(item.path)) || header.index != items.size()) return false;
            items.add(item);
            expires = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(10);
            return true;
        }

        @Override
        public void close() {
            for (Item item : items) discard(item.temp);
        }
    }

    static String root(String path) {
        if (path.startsWith(CATEGORIES)) return CATEGORIES;
        if (path.startsWith("models/")) {
            int slash = path.indexOf('/', 7);
            if (slash > 7) return path.substring(0, slash + 1);
        }
        return "";
    }

    static String version(String root, Map<String, AssetDownloadEntry> entries) {
        if (root.isEmpty()) return "";
        Map<String, String> files = new TreeMap<>();
        entries.forEach((path, entry) -> {
            if (path.startsWith(root)) files.put(path, entry.sha256());
        });
        return fingerprint(files);
    }

    private static String fingerprint(Map<String, String> files) {
        StringBuilder text = new StringBuilder();
        files.forEach((path, digest) -> text.append(path.length()).append(':').append(path).append(digest));
        return FilmTransferOffer.digest(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String versionOnDisk(File assets, String root) throws IOException {
        Path directory = AssetPaths.resolveSafe(assets, root.substring(0, root.length() - 1));
        if (directory == null) throw new IOException("Invalid asset directory");
        Map<String, String> files = new TreeMap<>();
        if (Files.notExists(directory)) return fingerprint(files);
        try (var stream = Files.walk(directory)) {
            for (Path file : stream.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).toList()) {
                String path = root + directory.relativize(file).toString().replace(File.separatorChar, '/');
                if (AssetPaths.isPublishable(path)) files.put(path, AssetRevision.read(file).digest());
            }
        } catch (java.io.UncheckedIOException e) {
            throw e.getCause();
        }
        return fingerprint(files);
    }

    /** Read the final order from BBS's numeric view. Refuse a torn reorder or a duplicate ID.
     * Legacy categories without an id retain their numeric slot until BBS saves an id. */
    static List<String> categoryOrder(File assets, List<Item> items) throws IOException {
        Map<Integer, Path> slots = new TreeMap<>();
        File[] existing = new File(assets, "form_categories").listFiles();
        if (existing != null) {
            for (File file : existing) {
                int number = categoryNumber(file.getName());
                if (number >= 0) slots.put(number, file.toPath());
            }
        }
        for (Item item : items) {
            int number = categoryNumber(item.path.substring(CATEGORIES.length()));
            if (number < 0) continue;
            if (item.temp == null) slots.remove(number);
            else slots.put(number, item.temp);
        }
        var ids = new java.util.LinkedHashSet<String>();
        for (var entry : slots.entrySet()) {
            Path file = entry.getValue();
            if (entry.getKey() != ids.size() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Incomplete category order");
            }
            try {
                var data = DataToString.read(file.toFile());
                if (data == null || !data.isMap()) throw new IOException("Invalid form category");
                String id = data.asMap().getString("id");
                if (id.isEmpty()) id = "legacy/" + entry.getKey();
                if (!ids.add(id)) throw new IOException("Duplicate form category id");
            } catch (RuntimeException e) {
                throw new IOException("Invalid form category", e);
            }
        }
        return List.copyOf(ids);
    }

    private static int categoryNumber(String name) throws IOException {
        if (!name.matches("(0|[1-9][0-9]*)\\.json")) return -1;
        if (name.length() > 8) throw new IOException("Category index too large");
        int number = Integer.parseInt(name.substring(0, name.length() - 5));
        if (number >= 420) throw new IOException("Category index too large");
        return number;
    }

    /** Verify every approved file before replacing any of them. The caller owns the staged files.
     * Undo completed moves in reverse order on a failed write, keeping any failed undo for recovery. */
    static boolean publish(File assets, List<Item> items, Object guard, BooleanSupplier allowed) throws IOException {
        if (items.isEmpty() || !allowed.getAsBoolean()) return false;
        String group = root(items.get(0).path);
        if (group.equals(CATEGORIES)) categoryOrder(assets, items);
        Map<Item, AssetRevision> changes = new LinkedHashMap<>();
        var targets = new HashSet<Path>();
        for (Item item : items) {
            if (!root(item.path).equals(group)
                || !item.target.equals(AssetPaths.resolveSafe(assets, item.path)) || !targets.add(item.target)) return false;
            if (item.temp != null && (!Files.isRegularFile(item.temp, LinkOption.NOFOLLOW_LINKS)
                || !item.digest.equals(FileHashes.sha256(item.temp)))) return false;
            AssetRevision revision = AssetRevision.read(item.target);
            if (!revision.matches(item.base, item.digest)) return false;
            if (!revision.digest().equals(item.digest)) changes.put(item, revision);
        }

        Map<Item, Path> backups = new LinkedHashMap<>();
        try {
            for (var entry : changes.entrySet()) {
                if (entry.getValue().attributes() == null) continue;
                Item item = entry.getKey();
                Path backup = Files.createTempFile(item.target.getParent(), ".rollback-", ".bbsup");
                backups.put(item, backup);
                Files.copy(item.target, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                if (!item.base.equals(FileHashes.sha256(backup))) return false;
            }
            synchronized (guard) {
                if (!allowed.getAsBoolean()) return false;
                List<Item> applied = new ArrayList<>();
                long stamp = PUBLICATION.writeLock();
                try {
                    for (var entry : changes.entrySet()) {
                        Item item = entry.getKey();
                        AssetRevision revision = entry.getValue();
                        if (!item.target.equals(AssetPaths.resolveSafe(assets, item.path))) throw new IOException("Asset path changed");
                        if (item.temp == null) {
                            if (!revision.unchanged(item.target)) throw new IOException("Asset changed before removal");
                            Files.delete(item.target);
                        } else if (!revision.publish(item.temp, item.target)) {
                            throw new IOException("Asset changed during publication");
                        }
                        applied.add(item);
                    }
                } catch (IOException failure) {
                    for (int i = applied.size() - 1; i >= 0; i--) {
                        Item item = applied.get(i);
                        Path backup = backups.remove(item);
                        try {
                            if (backup == null) Files.delete(item.target);
                            else Files.move(backup, item.target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        } catch (IOException undo) {
                            failure.addSuppressed(new IOException("Could not undo " + item.target + ", backup " + backup, undo));
                        }
                    }
                    throw failure;
                } finally {
                    PUBLICATION.unlockWrite(stamp);
                }
            }
            return true;
        } finally {
            backups.values().forEach(AssetBundle::discard);
        }
    }

    static void discard(Path path) {
        if (path == null) return;
        try { Files.deleteIfExists(path); }
        catch (IOException failure) { LoggerFactory.getLogger(AssetBundle.class).warn("Could not remove staging file {}", path, failure); }
    }
}
