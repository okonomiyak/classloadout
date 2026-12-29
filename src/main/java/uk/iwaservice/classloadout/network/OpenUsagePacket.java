package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;

import java.util.List;

/** Opens the OP-only usage statistics screen ({@code /class usage}) with the counts. */
public record OpenUsagePacket(List<Row> rows) implements CustomPacketPayload {

    public static final Type<OpenUsagePacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(uk.iwaservice.classloadout.ClassLoadoutMod.MODID, "open_usage"));

    public static final StreamCodec<FriendlyByteBuf, OpenUsagePacket> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> encode(msg, buf), OpenUsagePacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** {@link Row#tab} of the attachment counts; lower values are {@link LoadoutSlot} ordinals. */
    public static final int ATTACHMENTS = LoadoutSlot.values().length;

    public record Row(int tab, ResourceLocation id, int count) {
    }

    public static void encode(OpenUsagePacket msg, FriendlyByteBuf buf) {
        buf.writeCollection(msg.rows, (b, r) -> {
            b.writeVarInt(r.tab());
            b.writeResourceLocation(r.id());
            b.writeVarInt(r.count());
        });
    }

    public static OpenUsagePacket decode(FriendlyByteBuf buf) {
        return new OpenUsagePacket(buf.readList(b -> new Row(b.readVarInt(), b.readResourceLocation(), b.readVarInt())));
    }
}
