package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server asks the client to open the loadout screen (immediate mode); {@code ammoBox} = opened via a placed ammo box. */
public record OpenLoadoutScreenPacket(boolean ammoBox) implements CustomPacketPayload {

    public static final Type<OpenLoadoutScreenPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(uk.iwaservice.classloadout.ClassLoadoutMod.MODID, "open_loadout_screen"));

    public static final StreamCodec<FriendlyByteBuf, OpenLoadoutScreenPacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> buf.writeBoolean(msg.ammoBox()), buf -> new OpenLoadoutScreenPacket(buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
