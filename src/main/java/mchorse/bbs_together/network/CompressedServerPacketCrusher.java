package mchorse.bbs_together.network;

import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.network.IBufferReceiver;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Identifier;

import java.util.Collection;
import java.util.function.Consumer;

/** Server crusher with {@link PacketCompression} for large payloads. */
public class CompressedServerPacketCrusher extends SafeServerPacketCrusher
{
    @Override
    protected void sendBuffer(PlayerEntity entity, Identifier identifier, PacketByteBuf buf)
    {
        if (!PacketSizeGuard.allow(identifier, buf.readableBytes())) return;
        TogetherServerNetworking.send((ServerPlayerEntity) entity, identifier, buf);
    }

    /** The size limit applies to individual chunks, including the final chunk's metadata. */
    public void sendGuarded(PlayerEntity target, Identifier identifier, byte[] bytes, Consumer<PacketByteBuf> consumer)
    {
        this.send(target, identifier, bytes, consumer);
    }

    /** Same as above for a structured payload; it is serialized once, by the crusher. */
    public void sendGuarded(PlayerEntity target, Identifier identifier, BaseType data, Consumer<PacketByteBuf> consumer)
    {
        this.send(target, identifier, data, consumer);
    }

    @Override
    public void send(Collection<PlayerEntity> entities, Identifier identifier, byte[] bytes, Consumer<PacketByteBuf> consumer)
    {
        super.send(entities, identifier, PacketCompression.encode(bytes), consumer);
    }

    @Override
    public void receive(PacketByteBuf buf, IBufferReceiver receiver)
    {
        super.receive(buf, (bytes, packetByteBuf) -> receiver.receiveBuffer(PacketCompression.decode(bytes), packetByteBuf));
    }
}
