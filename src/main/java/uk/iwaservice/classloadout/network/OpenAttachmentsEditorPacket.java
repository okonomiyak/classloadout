package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import uk.iwaservice.classloadout.client.ClientPacketHandler;

/** Payload-less trigger for the OP-only allowed-attachments editor, like {@link OpenProtectedItemsEditorPacket}. */
public record OpenAttachmentsEditorPacket() {

    public static void encode(OpenAttachmentsEditorPacket msg, FriendlyByteBuf buf) {
        // no payload
    }

    public static OpenAttachmentsEditorPacket decode(FriendlyByteBuf buf) {
        return new OpenAttachmentsEditorPacket();
    }

    public static void handle(OpenAttachmentsEditorPacket msg, java.util.function.Supplier<NetworkEvent.Context> ctx) {
        ctx.get().setPacketHandled(true);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> ClientPacketHandler::handleOpenAttachmentsEditor);
    }
}
