package mchorse.bbs_together.network;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import mchorse.bbs_mod.data.DataStorageUtils;
import mchorse.bbs_mod.data.types.ListType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_together.ReplayStructureRecovery;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;

/** Run with the film_sync.gradle init script. No running world or network required. */
public final class FilmSyncCheck {
    private static final String FILM = "test/镜头01";
    private static final String ACTOR = "abcdef01";
    private static final String BRANCH = "main";

    public static void main(String[] args) {
        checkPacketLimit();
        checkAdd(0);
        checkAdd(60000);
        for (String axis : List.of("x", "y", "z")) {
            checkMove(List.of(FILM, "replays", ACTOR, "keyframes", axis));
            checkMove(List.of("replays", ACTOR, "keyframes", axis));
        }
        checkBrokenMetadata();
        System.out.println("PASS film edits: packet limits, replay chunks, position paths, malformed metadata");
    }

    private static void checkPacketLimit() {
        Identifier channel = ReplayStructureRecovery.getServerReplayStructureChannel();
        int limit = PacketSizeGuard.MAX_PAYLOAD;
        var body = new PacketByteBuf(Unpooled.buffer());
        try {
            body.writeZero(limit - TogetherWire.SESSION_BYTES);
            var packet = TogetherWire.envelope(UUID.randomUUID(), body);
            try {
                require(packet.readableBytes() == limit && PacketSizeGuard.fits(channel, body.readableBytes()), "full packet");
            } finally {
                packet.release();
            }
            body.writeByte(0);
            require(!PacketSizeGuard.fits(channel, body.readableBytes()), "one byte over limit");
            require(PacketSizeGuard.fits(TogetherServerNetwork.SERVER_HELLO, limit), "unframed handshake");
        } finally {
            body.release();
        }
    }

    private static void checkAdd(int padding) {
        var list = new ListType();
        var actor = new MapType();
        actor.putString("id", ACTOR);
        actor.putString("label", "a".repeat(padding));
        list.add(actor);
        var change = new ReplayStructureRecovery.Structure(FILM, 0, 1, new int[0], 0);
        var peer = UUID.randomUUID();
        var server = new CompressedServerPacketCrusher();
        var client = new CompressedClientPacketCrusher() {
            int chunks;
            int applied;

            @Override protected void sendBuffer(PlayerEntity player, Identifier channel, PacketByteBuf chunk) {
                chunks++;
                var packet = TogetherWire.envelope(peer, chunk);
                try {
                    require(TogetherWire.unwrap(packet, peer), "session");
                    server.receive(packet, (bytes, tail) -> {
                        require(!tail.isReadable(), "unexpected data after final chunk");
                        var body = new PacketByteBuf(Unpooled.wrappedBuffer(bytes));
                        try {
                            var received = ReplayStructureRecovery.readPayload(body);
                            var data = DataStorageUtils.readFromBytes(received.replays());
                            require(received.branch().equals(BRANCH) && received.structure().filmId().equals(FILM), "film");
                            require(ReplayStructureRecovery.isUsablePayload(received, data), "replay mapping");
                            require(data.asList().get(0).asMap().getString("label").length() == padding, "actor data");
                            applied++;
                        } finally {
                            body.release();
                        }
                    });
                } finally {
                    packet.release();
                    chunk.release();
                }
            }
        };
        var body = new PacketByteBuf(Unpooled.buffer());
        try {
            ReplayStructureRecovery.writePayload(body, BRANCH, change, List.of(), list);
            byte[] bytes = new byte[body.readableBytes()];
            body.readBytes(bytes);
            client.send((PlayerEntity) null, ReplayStructureRecovery.getServerReplayStructureChannel(), bytes, null);
            require(client.applied == 1 && (padding == 0 ? client.chunks == 1 : client.chunks > 1), "assembly");
        } finally {
            body.release();
        }
    }

    private static void checkMove(List<String> path) {
        var buf = new PacketByteBuf(Unpooled.buffer());
        try {
            new FilmSyncMetadata(FILM, BRANCH, path).writeToServer(buf);
            var edit = FilmSyncMetadata.readFromClient(buf);
            require(edit.path().equals(List.of("replays", ACTOR, "keyframes", path.get(path.size() - 1))), "path");
            require(edit.filmId().equals(FILM) && edit.branch().equals(BRANCH), "edit context");
            buf.clear();
            edit.writeToClient(buf);
            require(edit.equals(FilmSyncMetadata.readFromServer(buf)), "peer path");
        } finally {
            buf.release();
        }
    }

    private static void checkBrokenMetadata() {
        var buf = new PacketByteBuf(Unpooled.buffer());
        try {
            // Legacy final chunk. Reading its header as a mapping used to overrun byte 6029.
            buf.writeInt(0).writeInt(5).writeInt(6).writeInt(6014).writeZero(6014);
            reject(() -> ReplayStructureRecovery.readMetadata(buf));
            buf.clear();
            buf.writeString(FILM).writeInt(1).writeInt(2).writeInt(1).writeInt(0);
            reject(() -> ReplayStructureRecovery.readMetadata(buf));
            buf.clear();
            buf.writeString(FILM).writeInt(Integer.MAX_VALUE);
            reject(() -> FilmSyncMetadata.readFromClient(buf));
            buf.clear();
            buf.writeString(FILM).writeString(BRANCH).writeInt(-1);
            reject(() -> FilmSyncMetadata.readFromServer(buf));
        } finally {
            buf.release();
        }
    }

    private static void reject(Runnable read) {
        try {
            read.run();
            throw new AssertionError("accepted malformed metadata");
        } catch (IllegalArgumentException expected) {
            // Detect invalid lengths before reading past the buffer.
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
