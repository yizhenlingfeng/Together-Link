package mchorse.bbs_together.network;

import net.minecraft.network.PacketByteBuf;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** The exact encoded film payload and its purpose, advertised before transmission. */
record FilmTransferOffer(UUID id, Purpose purpose, String film, String branch, String revision,
                         UUID request, int bytes, String digest) {
    static final int MAX_BYTES = 64 * 1024 * 1024;
    static final int CHUNK_BYTES = 30_000;
    static final long REVIEW_MS = 10 * 60 * 1000L;

    enum Purpose {
        OPEN, COPY, BRANCH, CHECKOUT, SAVE, COMMIT_DIFF, COMMIT_HEAD, COOP;

        boolean isOpen() {
            return this == OPEN || this == COPY;
        }

        boolean hasRequest() {
            return isOpen() || this == CHECKOUT || this == COOP;
        }
    }

    void write(PacketByteBuf buf) {
        buf.writeUuid(id);
        buf.writeEnumConstant(purpose);
        buf.writeString(film, 512);
        buf.writeString(branch, 160);
        buf.writeString(revision, 128);
        if (purpose.hasRequest()) {
            buf.writeUuid(request);
        }
        buf.writeInt(bytes);
        buf.writeString(digest, 64);
    }

    static FilmTransferOffer read(PacketByteBuf buf) {
        UUID id = buf.readUuid();
        Purpose purpose = buf.readEnumConstant(Purpose.class);
        String film = buf.readString(512);
        String branch = buf.readString(160);
        String revision = buf.readString(128);
        UUID request = purpose.hasRequest() ? buf.readUuid() : null;
        return new FilmTransferOffer(id, purpose, film, branch, revision, request, buf.readInt(), buf.readString(64));
    }

    static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    boolean matches(byte[] payload) {
        return payload.length == bytes && digest.equals(digest(payload));
    }
}
