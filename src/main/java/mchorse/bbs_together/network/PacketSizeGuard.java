package mchorse.bbs_together.network;

import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Check each packet after splitting, including the session UUID added on the wire. */
public final class PacketSizeGuard
{
    private static final Logger LOGGER = LoggerFactory.getLogger("bbs_together/PacketSizeGuard");
    public static final int MAX_PAYLOAD = 32767;

    private PacketSizeGuard()
    {}

    static boolean fits(Identifier channel, int bodyBytes)
    {
        int header = TogetherWire.isHandshake(channel) ? 0 : TogetherWire.SESSION_BYTES;
        return bodyBytes >= 0 && bodyBytes <= MAX_PAYLOAD - header;
    }

    static boolean allow(Identifier channel, int bodyBytes)
    {
        if (fits(channel, bodyBytes)) return true;
        LOGGER.warn("Dropped oversized packet on {} ({} bytes before session framing)", channel, bodyBytes);
        return false;
    }
}
