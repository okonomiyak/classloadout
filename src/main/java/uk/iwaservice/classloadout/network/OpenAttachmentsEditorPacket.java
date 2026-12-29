package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Payload-less trigger for the OP-only allowed-attachments editor, like {@link OpenProtectedItemsEditorPacket}. */
public record OpenAttachmentsEditorPacket() implements CustomPacketPayload {

    public static final Type<OpenAttachmentsEditorPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(uk.iwaservice.classloadout.ClassLoadoutMod.MODID, "open_attachments_editor"));

    public static final StreamCodec<FriendlyByteBuf, OpenAttachmentsEditorPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), OpenAttachmentsEditorPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(OpenAttachmentsEditorPacket msg, FriendlyByteBuf buf) {
        // no payload
    }

    public static OpenAttachmentsEditorPacket decode(FriendlyByteBuf buf) {
        return new OpenAttachmentsEditorPacket();
    }
}
