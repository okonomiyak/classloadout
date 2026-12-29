package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import uk.iwaservice.classloadout.client.ClientPacketHandler;

import java.util.ArrayList;
import java.util.List;

/**
 * The export folder's file names, sent after the server checked permission. {@code open} opens the
 * transfer screen; without it only an already open one is refreshed.
 */
public record OpenTransferScreenPacket(List<String> files, boolean open) {

    public static void encode(OpenTransferScreenPacket msg, FriendlyByteBuf buf) {
        buf.writeCollection(msg.files, FriendlyByteBuf::writeUtf);
        buf.writeBoolean(msg.open);
    }

    public static OpenTransferScreenPacket decode(FriendlyByteBuf buf) {
        return new OpenTransferScreenPacket(buf.readCollection(ArrayList::new, FriendlyByteBuf::readUtf), buf.readBoolean());
    }

    public static void handle(OpenTransferScreenPacket msg, java.util.function.Supplier<NetworkEvent.Context> ctx) {
        ctx.get().setPacketHandled(true);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleTransferScreen(msg));
    }
}
