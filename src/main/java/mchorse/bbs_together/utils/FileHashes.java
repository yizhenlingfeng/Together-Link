package mchorse.bbs_together.utils;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Streaming SHA-1 of a file, used as the asset identity on the wire.
 *
 * <p>Both sides hash the same bytes the same way, so the digest must not depend on the
 * buffering strategy: this always reads a fixed-size buffer over the whole file.</p>
 */
public final class FileHashes
{
    private static final int BUFFER_SIZE = 64 * 1024;

    private FileHashes() {}

    /** Lower-case hex SHA-1 of {@code file}, or {@code null} when it cannot be read. */
    public static String sha1(Path file)
    {
        if (file == null)
        {
            return null;
        }

        try (InputStream in = Files.newInputStream(file))
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;

            while ((read = in.read(buffer)) > 0)
            {
                digest.update(buffer, 0, read);
            }

            return HexFormat.of().formatHex(digest.digest());
        }
        catch (Exception e)
        {
            return null;
        }
    }
}
