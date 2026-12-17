package mchorse.bbs_together.network;

import mchorse.bbs_together.utils.AssetPaths;
import mchorse.bbs_together.utils.FileHashes;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.TreeMap;

/** Recovery files live beside the asset tree, outside all BBS asset providers. */
final class AssetHistory {
    static final String REMOVED = "bbs_together:removed";

    private AssetHistory() {}

    private static Path directory(File assets, String kind) throws IOException {
        Path root = assets.toPath().toAbsolutePath().normalize();
        if (root.getParent() == null) throw new IOException("Missing archive parent");
        Path directory = AssetPaths.resolveSafe(root.getParent().toFile(),
            "." + root.getFileName() + "-together/" + kind);
        if (directory == null) throw new IOException("Unavailable recovery directory");
        return directory;
    }

    static Path archive(File assets, String kind, String path) throws IOException {
        Path result = AssetPaths.resolveSafe(directory(assets, kind).toFile(), path);
        if (result == null) throw new IOException("Invalid archive path");
        return result;
    }

    /** Only an explicit server operation creates a deletion record. */
    static Map<String, String> removals(File assets) throws IOException {
        Path root = directory(assets, "removed");
        Map<String, String> deleted = new TreeMap<>();
        if (Files.notExists(root)) return deleted;
        try (var stream = Files.walk(root)) {
            var files = stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).iterator();
            while (files.hasNext()) {
                Path item = files.next();
                String path = root.relativize(item).toString().replace(File.separatorChar, '/');
                if (!AssetPaths.isPublishable(path)) continue;
                String digest = FileHashes.sha256(item);
                if (digest != null) deleted.put(path, digest);
            }
        }
        return deleted;
    }

    /** Stage the outgoing version while the old rollback copy is still available.
     * The single writer calls publish only after the final session and permission checks. */
    static final class Backup implements AutoCloseable {
        private final Path previous;
        private Path copy;

        private Backup(Path previous, Path copy) {
            this.previous = previous;
            this.copy = copy;
        }

        boolean publish(AssetRevision revision, Path staged, Path target) throws IOException {
            if (!revision.publish(staged, target)) return false;
            if (copy == null) return true;
            try {
                Files.move(copy, previous, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException archiveFailure) {
                // Keep the recovery file if the filesystem also refuses the undo.
                Path recovery = copy;
                copy = null;
                try {
                    Files.move(recovery, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException restoreFailure) {
                    archiveFailure.addSuppressed(new IOException("Recovery copy retained at " + recovery, restoreFailure));
                }
                throw archiveFailure;
            }
            copy = null;
            return true;
        }

        @Override
        public void close() throws IOException {
            if (copy != null) Files.deleteIfExists(copy);
        }
    }

    static Backup prepare(File assets, String path, Path target, AssetRevision revision) throws IOException {
        if (revision.attributes() == null) return new Backup(null, null);
        Path previous = archive(assets, "previous", path);
        Files.createDirectories(previous.getParent());
        Path copy = Files.createTempFile(previous.getParent(), "backup-", ".tmp");
        try {
            Files.copy(target, copy, StandardCopyOption.REPLACE_EXISTING);
            if (!revision.digest().equals(FileHashes.sha256(copy))) throw new IOException("Version changed during backup");
            return new Backup(previous, copy);
        } catch (IOException failure) {
            Files.deleteIfExists(copy);
            throw failure;
        }
    }

    static String change(File assets, String operation, String path, String expected) throws IOException {
        if (!AssetPaths.isPublishable(path) || path.regionMatches(true, 0, "models/", 0, 7)) {
            throw new IOException("Expected an ordinary asset");
        }
        Path target = AssetPaths.resolveSafe(assets, path);
        if (target == null) throw new IOException("Invalid asset path");
        Path removed = archive(assets, "removed", path);
        boolean restoring = "restore".equals(operation);
        boolean deleted = Files.isRegularFile(removed, LinkOption.NOFOLLOW_LINKS);
        Path source = deleted ? removed : target;
        AssetRevision revision = AssetRevision.read(source);
        if (revision.attributes() == null) throw new IOException("Asset missing");
        if ("info".equals(operation)) return revision.digest();
        if (!expected.equals(revision.digest()) || deleted != restoring) throw new IOException("Asset version changed");
        // BBS stops reading at the first missing number. A single-file operation must
        // leave a contiguous set and preserve the other category identities.
        if (path.startsWith("form_categories/")) {
            Path next = restoring ? removed : "rollback".equals(operation) ? archive(assets, "previous", path) : null;
            AssetBundle.categoryOrder(assets, java.util.List.of(new AssetBundle.Item(path, target, next, "", "", 0)));
        }
        if ("rollback".equals(operation)) {
            Path previous = archive(assets, "previous", path);
            if (!Files.isRegularFile(previous, LinkOption.NOFOLLOW_LINKS)) throw new IOException("No previous version");
            Path staged = Files.createTempFile(target.getParent(), "rollback-", ".bbsup");
            try {
                Files.copy(previous, staged, StandardCopyOption.REPLACE_EXISTING);
                try (Backup backup = prepare(assets, path, target, revision)) {
                    if (!backup.publish(revision, staged, target)) throw new IOException("Asset changed");
                }
            } finally {
                Files.deleteIfExists(staged);
            }
        } else {
            if (!restoring && !"delete".equals(operation)) throw new IOException("Unknown operation");
            Path destination = restoring ? target : removed;
            Files.createDirectories(destination.getParent());
            Files.move(source, destination);
        }
        return operation;
    }
}
