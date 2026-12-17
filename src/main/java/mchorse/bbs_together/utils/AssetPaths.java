package mchorse.bbs_together.utils;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Resolves network paths under the asset root and excludes staging files from sync.
 */
public final class AssetPaths {
    public static final int MAX_PATH = 1024;
    private AssetPaths() {}

    /** @return true for the transient slice files of an in-progress transfer. */
    public static boolean isTransferTemp(String relativePath) {
        if (relativePath == null || relativePath.isEmpty()) {
            return false;
        }
        return relativePath.endsWith(".bbspart")
            || relativePath.endsWith(".cdntmp")
            || relativePath.endsWith(".bbsup")
            || relativePath.endsWith(".bbspart.tmp");
    }

    /**
     * Validate a wire asset path and resolve it under {@code root}. Returns {@code null} for
     * anything that could escape the root or is not a clean relative path.
     */
    public static Path resolveSafe(File root, String relativePath) {
        if (root == null || !isSafeRelative(relativePath)) {
            return null;
        }

        try {
            Path base = root.toPath().toAbsolutePath().normalize();
            Path target = base.resolve(relativePath).normalize();

            if (!target.startsWith(base)) {
                return null;
            }

            /* Refuse symlinked components: a link inside assets could point outside even
             * though the lexical path is under the root. */
            Path current = base;

            for (Path part : base.relativize(target)) {
                current = current.resolve(part);

                if (Files.isSymbolicLink(current)) {
                    return null;
                }
            }

            return target;
        }
        catch (Exception e) {
            return null;
        }
    }

    /** Validate a wire asset path without touching the filesystem. */
    private static boolean isSafeRelative(String relativePath) {
        if (relativePath == null || relativePath.isEmpty() || relativePath.length() > MAX_PATH) {
            return false;
        }

        if (relativePath.charAt(0) == '/' || relativePath.indexOf('\\') >= 0
            || relativePath.indexOf(':') >= 0 || relativePath.indexOf('\0') >= 0) {
            return false;
        }

        String[] parts = relativePath.split("/", -1);

        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return false;
            }
        }

        return true;
    }

    /** @return true for a path that may be published in a manifest (no temps, no escapes). */
    public static boolean isPublishable(String relativePath) {
        if (!isSafeRelative(relativePath)) return false;
        String lower = relativePath.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith(".") || lower.contains("/.") || isTransferTemp(lower)) return false;
        return !lower.endsWith("~") && !lower.endsWith(".tmp") && !lower.endsWith(".bak")
            && !lower.endsWith(".old") && !lower.endsWith(".backup");
    }

    /** Resolve and return a regular file, or null when the path is unsafe/missing/not a file. */
    public static File resolveExistingFile(File root, String relativePath) {
        Path target = resolveSafe(root, relativePath);

        if (target == null || !Files.isRegularFile(target)) {
            return null;
        }

        return target.toFile();
    }
}
