package mchorse.bbs_together.utils;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Streaming digests for asset inventories and approved downloads. */
public final class FileHashes
{
    private static final int BUFFER_SIZE = 64 * 1024;

    private FileHashes() {}

    /** Lower-case hex SHA-1 of {@code file}, or {@code null} when it cannot be read. */
    public static String sha1(Path file)
    {
        return digest(file, "SHA-1");
    }

    public static String sha256(Path file)
    {
        return digest(file, "SHA-256");
    }

    private static String digest(Path file, String algorithm)
    {
        if (file == null)
        {
            return null;
        }

        try (InputStream in = Files.newInputStream(file))
        {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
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
