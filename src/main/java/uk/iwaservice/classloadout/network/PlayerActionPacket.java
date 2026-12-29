package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import uk.iwaservice.classloadout.command.ClassCommand;

/** Client to server: something the player did in one of the mod's screens (see {@link ClassCommand#runPlayerAction}). */
public record PlayerActionPacket(String action) {

    public static void encode(PlayerActionPacket msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.action(), 1024);
    }

    public static PlayerActionPacket decode(FriendlyByteBuf buf) {
        return new PlayerActionPacket(buf.readUtf(1024));
    }

    public static void handle(PlayerActionPacket msg, java.util.function.Supplier<NetworkEvent.Context> ctx) {
        ctx.get().setPacketHandled(true);
        if (ctx.get().getSender() != null) {
            ClassCommand.runPlayerAction(ctx.get().getSender(), msg.action());
        }
    }
}
