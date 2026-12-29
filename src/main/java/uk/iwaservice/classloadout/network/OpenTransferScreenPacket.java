package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * The export folder's file names, sent after the server checked permission. {@code open} opens the
 * transfer screen; without it only an already open one is refreshed.
 */
public record OpenTransferScreenPacket(List<String> files, boolean open) implements CustomPacketPayload {

    public static final Type<OpenTransferScreenPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(uk.iwaservice.classloadout.ClassLoadoutMod.MODID, "open_transfer_screen"));

    public static final StreamCodec<FriendlyByteBuf, OpenTransferScreenPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), OpenTransferScreenPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(OpenTransferScreenPacket msg, FriendlyByteBuf buf) {
        buf.writeCollection(msg.files, FriendlyByteBuf::writeUtf);
        buf.writeBoolean(msg.open);
    }

    public static OpenTransferScreenPacket decode(FriendlyByteBuf buf) {
        return new OpenTransferScreenPacket(buf.readCollection(ArrayList::new, FriendlyByteBuf::readUtf), buf.readBoolean());
    }
}
