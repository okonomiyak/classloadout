package uk.iwaservice.classloadout.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import uk.iwaservice.classloadout.client.ClientPacketHandler;

import java.util.UUID;

/** Server tells an allied client to add ({@code add}) or remove the JourneyMap waypoint of ammo box {@code id}. */
public record AmmoBoxWaypointPacket(UUID id, boolean add, ResourceLocation dimension, BlockPos pos, int color) {

    public static void encode(AmmoBoxWaypointPacket m, FriendlyByteBuf buf) {
        buf.writeUUID(m.id());
        buf.writeBoolean(m.add());
        buf.writeResourceLocation(m.dimension());
        buf.writeBlockPos(m.pos());
        buf.writeInt(m.color());
    }

    public static AmmoBoxWaypointPacket decode(FriendlyByteBuf buf) {
        return new AmmoBoxWaypointPacket(buf.readUUID(), buf.readBoolean(), buf.readResourceLocation(),
                buf.readBlockPos(), buf.readInt());
    }

    public static void handle(AmmoBoxWaypointPacket msg, java.util.function.Supplier<NetworkEvent.Context> ctx) {
        ctx.get().setPacketHandled(true);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleAmmoBoxWaypoint(msg));
    }
}
