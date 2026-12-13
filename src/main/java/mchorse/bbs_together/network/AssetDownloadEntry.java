package mchorse.bbs_together.network;

import java.util.regex.Pattern;

/** The exact file version advertised in an asset manifest. */
record AssetDownloadEntry(String sha1, long size, long modified, String sha256) {
    private static final Pattern SHA1 = Pattern.compile("[0-9a-f]{40}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    static final int CHUNK_BYTES = 30 * 1024;

    String encode() {
        return sha1 + ":" + size + ":" + modified + ":" + sha256;
    }

    static AssetDownloadEntry decode(String encoded) {
        String[] fields = encoded.split(":", 4);
        if (fields.length != 4 || !SHA1.matcher(fields[0]).matches() || !SHA256.matcher(fields[3]).matches()) {
            return null;
        }
        try {
            long size = Long.parseLong(fields[1]);
            return size < 0L ? null : new AssetDownloadEntry(fields[0], size, Long.parseLong(fields[2]), fields[3]);
        }
        catch (NumberFormatException e) {
            return null;
        }
    }
}
