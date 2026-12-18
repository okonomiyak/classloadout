package uk.iwaservice.classloadout.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** Server tells an allied client to add ({@code add}) or remove the JourneyMap waypoint of ammo box {@code id}. */
public record AmmoBoxWaypointPacket(UUID id, boolean add, ResourceLocation dimension, BlockPos pos, int color)
        implements CustomPacketPayload {

    public static final Type<AmmoBoxWaypointPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(uk.iwaservice.classloadout.ClassLoadoutMod.MODID, "ammo_box_waypoint"));

    public static final StreamCodec<FriendlyByteBuf, AmmoBoxWaypointPacket> STREAM_CODEC = StreamCodec.of(
            (buf, m) -> {
                buf.writeUUID(m.id());
                buf.writeBoolean(m.add());
                buf.writeResourceLocation(m.dimension());
                buf.writeBlockPos(m.pos());
                buf.writeInt(m.color());
            },
            buf -> new AmmoBoxWaypointPacket(buf.readUUID(), buf.readBoolean(), buf.readResourceLocation(),
                    buf.readBlockPos(), buf.readInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
