package mchorse.bbs_together.network;

import java.util.regex.Pattern;

/** The exact file version advertised in an asset manifest. */
record AssetDownloadEntry(long size, long modified, String sha256) {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    static final int CHUNK_BYTES = 30 * 1024;

    static boolean validDigest(String digest) {
        return SHA256.matcher(digest).matches();
    }

    String encode() {
        return size + ":" + modified + ":" + sha256;
    }

    static AssetDownloadEntry decode(String encoded) {
        String[] fields = encoded.split(":", 3);
        if (fields.length != 3 || !validDigest(fields[2])) return null;
        try {
            long size = Long.parseLong(fields[0]);
            return size < 0L ? null : new AssetDownloadEntry(size, Long.parseLong(fields[1]), fields[2]);
        }
        catch (NumberFormatException e) {
            return null;
        }
    }
}
