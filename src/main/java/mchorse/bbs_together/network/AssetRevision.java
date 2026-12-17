package mchorse.bbs_together.network;

import mchorse.bbs_together.utils.FileHashes;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;

/** A missing file has an empty revision. SHA-256 identifies every existing file, even an empty one. */
record AssetRevision(String digest, BasicFileAttributes attributes) {
    static AssetRevision read(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return new AssetRevision("", null);
        BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attrs.isRegularFile()) throw new IOException("Expected regular asset");
        String hash = FileHashes.sha256(file);
        if (hash == null || !same(attrs, Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS))) {
            throw new IOException("Asset changed while hashing");
        }
        return new AssetRevision(hash, attrs);
    }

    static boolean same(BasicFileAttributes first, BasicFileAttributes second) {
        return second.isRegularFile() && first.size() == second.size()
            && first.lastModifiedTime().equals(second.lastModifiedTime())
            && Objects.equals(first.fileKey(), second.fileKey());
    }

    boolean unchanged(Path target) throws IOException {
        return attributes != null && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
            && same(attributes, Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS));
    }

    boolean matches(String base, String incoming) {
        return digest.equals(base) || digest.equals(incoming);
    }

    /** Called by the single asset writer, under the connection's final commit guard.
     * CREATE uses an exclusive directory entry. ATOMIC_MOVE alone can replace a winner. */
    boolean publish(Path staged, Path target) throws IOException {
        if (attributes == null) {
            try {
                Files.createLink(target, staged);
            } catch (FileAlreadyExistsException conflict) {
                return false;
            } catch (UnsupportedOperationException | IOException unsupported) {
                try {
                    Files.move(staged, target);
                } catch (FileAlreadyExistsException conflict) {
                    return false;
                }
            }
        } else {
            if (!unchanged(target)) return false;
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        return true;
    }
}
