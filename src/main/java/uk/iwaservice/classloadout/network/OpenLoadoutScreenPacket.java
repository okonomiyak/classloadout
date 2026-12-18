package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import uk.iwaservice.classloadout.client.ClientPacketHandler;

/** Server asks the client to open the loadout screen (immediate mode); {@code ammoBox} = opened via a placed ammo box. */
public record OpenLoadoutScreenPacket(boolean ammoBox) {

    public static void encode(OpenLoadoutScreenPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.ammoBox());
    }

    public static OpenLoadoutScreenPacket decode(FriendlyByteBuf buf) {
        return new OpenLoadoutScreenPacket(buf.readBoolean());
    }

    public static void handle(OpenLoadoutScreenPacket msg, java.util.function.Supplier<NetworkEvent.Context> ctx) {
        ctx.get().setPacketHandled(true);
        boolean ammoBox = msg.ammoBox();
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleOpenLoadoutScreen(true, ammoBox));
    }
}
