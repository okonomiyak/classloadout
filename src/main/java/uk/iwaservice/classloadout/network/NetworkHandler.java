package uk.iwaservice.classloadout.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import uk.iwaservice.classloadout.ClassLoadoutMod;

/**
 * Everything goes server to client, except {@link PlayerActionPacket}: what a player does in the
 * mod's screens. OP screens send {@code /class} commands. Both are validated server-side.
 */
public final class NetworkHandler {

    private static final String PROTOCOL_VERSION = "5";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ClassLoadoutMod.MODID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    public static void register() {
        CHANNEL.messageBuilder(LoadoutSyncPacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(LoadoutSyncPacket::encode)
                .decoder(LoadoutSyncPacket::decode)
                .consumerMainThread(LoadoutSyncPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenClassEditorPacket.class, 1, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenClassEditorPacket::encode)
                .decoder(OpenClassEditorPacket::decode)
                .consumerMainThread(OpenClassEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenWhitelistEditorPacket.class, 2, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenWhitelistEditorPacket::encode)
                .decoder(OpenWhitelistEditorPacket::decode)
                .consumerMainThread(OpenWhitelistEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenProtectedItemsEditorPacket.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenProtectedItemsEditorPacket::encode)
                .decoder(OpenProtectedItemsEditorPacket::decode)
                .consumerMainThread(OpenProtectedItemsEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenSpawnKitEditorPacket.class, 4, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenSpawnKitEditorPacket::encode)
                .decoder(OpenSpawnKitEditorPacket::decode)
                .consumerMainThread(OpenSpawnKitEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenHammerBlocksEditorPacket.class, 5, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenHammerBlocksEditorPacket::encode)
                .decoder(OpenHammerBlocksEditorPacket::decode)
                .consumerMainThread(OpenHammerBlocksEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenGuardSpawnerEditorPacket.class, 6, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenGuardSpawnerEditorPacket::encode)
                .decoder(OpenGuardSpawnerEditorPacket::decode)
                .consumerMainThread(OpenGuardSpawnerEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenForceLoadoutEditorPacket.class, 7, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenForceLoadoutEditorPacket::encode)
                .decoder(OpenForceLoadoutEditorPacket::decode)
                .consumerMainThread(OpenForceLoadoutEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenPriceEditorPacket.class, 8, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenPriceEditorPacket::encode)
                .decoder(OpenPriceEditorPacket::decode)
                .consumerMainThread(OpenPriceEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenLoadoutScreenPacket.class, 9, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenLoadoutScreenPacket::encode)
                .decoder(OpenLoadoutScreenPacket::decode)
                .consumerMainThread(OpenLoadoutScreenPacket::handle)
                .add();
        CHANNEL.messageBuilder(AmmoBoxWaypointPacket.class, 10, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AmmoBoxWaypointPacket::encode)
                .decoder(AmmoBoxWaypointPacket::decode)
                .consumerMainThread(AmmoBoxWaypointPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenTransferScreenPacket.class, 11, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenTransferScreenPacket::encode)
                .decoder(OpenTransferScreenPacket::decode)
                .consumerMainThread(OpenTransferScreenPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenAttachmentsEditorPacket.class, 12, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenAttachmentsEditorPacket::encode)
                .decoder(OpenAttachmentsEditorPacket::decode)
                .consumerMainThread(OpenAttachmentsEditorPacket::handle)
                .add();
        CHANNEL.messageBuilder(PlayerActionPacket.class, 13, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PlayerActionPacket::encode)
                .decoder(PlayerActionPacket::decode)
                .consumerMainThread(PlayerActionPacket::handle)
                .add();
        CHANNEL.messageBuilder(OpenUsagePacket.class, 14, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenUsagePacket::encode)
                .decoder(OpenUsagePacket::decode)
                .consumerMainThread(OpenUsagePacket::handle)
                .add();
    }

    public static void sendLoadoutSync(ServerPlayer player, LoadoutSyncPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendOpenClassEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenClassEditorPacket());
    }

    public static void sendOpenWhitelistEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenWhitelistEditorPacket());
    }

    public static void sendOpenProtectedItemsEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenProtectedItemsEditorPacket());
    }

    public static void sendOpenSpawnKitEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenSpawnKitEditorPacket());
    }

    public static void sendOpenHammerBlocksEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenHammerBlocksEditorPacket());
    }

    public static void sendOpenGuardSpawnerEditor(ServerPlayer player, net.minecraft.core.BlockPos pos,
            @javax.annotation.Nullable ResourceLocation entityType, int delaySeconds,
            java.util.List<ResourceLocation> items,
            java.util.List<uk.iwaservice.classloadout.loadout.GuardSpawnerTemplate> templates) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new OpenGuardSpawnerEditorPacket(pos, entityType, delaySeconds, items, templates));
    }

    public static void sendOpenForceLoadoutEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenForceLoadoutEditorPacket());
    }

    public static void sendOpenPriceEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenPriceEditorPacket());
    }

    public static void sendOpenLoadoutScreen(ServerPlayer player, boolean ammoBox) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenLoadoutScreenPacket(ammoBox));
    }

    public static void sendAmmoBoxWaypoint(ServerPlayer player, AmmoBoxWaypointPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendTransferScreen(ServerPlayer player, java.util.List<String> files, boolean open) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenTransferScreenPacket(files, open));
    }

    public static void sendOpenAttachmentsEditor(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenAttachmentsEditorPacket());
    }

    public static void sendOpenUsage(ServerPlayer player, java.util.List<OpenUsagePacket.Row> rows) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenUsagePacket(rows));
    }

    /** Client only. */
    public static void sendPlayerAction(String action) {
        CHANNEL.sendToServer(new PlayerActionPacket(action));
    }

    private NetworkHandler() {}
}
