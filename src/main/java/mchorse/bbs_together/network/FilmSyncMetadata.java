package mchorse.bbs_together.network;

import java.util.ArrayList;
import java.util.List;
import mchorse.bbs_together.commits.FilmCommit;
import net.minecraft.network.PacketByteBuf;

/** The final chunk of a live film edit carries the path. The branch is last on the
 * upload and immediately after the film id on the download. */
record FilmSyncMetadata(String filmId, String branch, List<String> path) {
    static boolean cameraTrack(List<String> path) {
        return path != null && path.size() == 1 && "camera".equals(path.get(0));
    }

    /** Clips.addClip/remove notify the list itself. Replay structure has its own channel. */
    static boolean tracked(List<String> path) {
        return cameraTrack(path) || (path != null && path.size() >= 2
            && ("replays".equals(path.get(0)) || "camera".equals(path.get(0))));
    }

    void writeToServer(PacketByteBuf buf) {
        buf.writeString(filmId);
        writePath(buf);
        buf.writeString(branch);
    }

    void writeToClient(PacketByteBuf buf) {
        buf.writeString(filmId);
        buf.writeString(branch);
        writePath(buf);
    }

    private void writePath(PacketByteBuf buf) {
        buf.writeInt(path.size());
        for (String segment : path) {
            buf.writeString(segment);
        }
    }

    static FilmSyncMetadata readFromClient(PacketByteBuf buf) {
        String filmId = buf.readString();
        List<String> path = readPath(buf);
        String branch = buf.isReadable() ? buf.readString(FilmCommit.MAX_BRANCH * 2) : "";
        return decoded(buf, filmId, branch, path);
    }

    static FilmSyncMetadata readFromServer(PacketByteBuf buf) {
        String filmId = buf.readString();
        String branch = buf.readString(FilmCommit.MAX_BRANCH * 2);
        List<String> path = readPath(buf);
        return decoded(buf, filmId, branch, path);
    }

    private static List<String> readPath(PacketByteBuf buf) {
        int count = buf.readInt();
        /* Every segment needs at least one byte for its length. */
        if (count <= 0 || count > buf.readableBytes()) {
            throw new IllegalArgumentException("Invalid film path length: " + count);
        }
        List<String> path = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            path.add(buf.readString());
        }
        return path;
    }

    private static FilmSyncMetadata decoded(PacketByteBuf buf, String filmId, String branch, List<String> path) {
        if (filmId.isEmpty() || buf.isReadable()) {
            throw new IllegalArgumentException("Invalid film edit metadata");
        }
        return new FilmSyncMetadata(filmId, branch, relativePath(filmId, path));
    }

    /** BBS getPath() includes the film id. Explicit recording and lock paths already
     * start at the section used by the server's locks and branch copy. */
    static List<String> relativePath(String filmId, List<String> path) {
        if (path.size() >= 2 && filmId.equals(path.get(0))
            && ("replays".equals(path.get(1)) || "camera".equals(path.get(1)))) {
            return path.subList(1, path.size());
        }
        return path;
    }
}
