package uk.iwaservice.classloadout.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import uk.iwaservice.classloadout.client.ClientPacketHandler;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;

import java.util.List;

/** Opens the OP-only usage statistics screen ({@code /class usage}) with the counts. */
public record OpenUsagePacket(List<Row> rows) {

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

    public static void handle(OpenUsagePacket msg, java.util.function.Supplier<NetworkEvent.Context> ctx) {
        ctx.get().setPacketHandled(true);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientPacketHandler.handleOpenUsage(msg.rows));
    }
}
