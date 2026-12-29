package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client to server: something the player did in one of the mod's screens (see {@link uk.iwaservice.classloadout.command.ClassCommand#runPlayerAction}). */
public record PlayerActionPacket(String action) implements CustomPacketPayload {

    public static final Type<PlayerActionPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(uk.iwaservice.classloadout.ClassLoadoutMod.MODID, "player_action"));

    public static final StreamCodec<FriendlyByteBuf, PlayerActionPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> buf.writeUtf(msg.action(), 1024), buf -> new PlayerActionPacket(buf.readUtf(1024)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
