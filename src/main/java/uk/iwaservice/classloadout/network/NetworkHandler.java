package uk.iwaservice.classloadout.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import uk.iwaservice.classloadout.client.ClientPacketHandler;
import uk.iwaservice.classloadout.command.ClassCommand;

/**
 * Everything goes server to client, except {@link PlayerActionPacket}: what a player does in the
 * mod's screens. OP screens send {@code /class} commands. Both are validated server-side.
 */
public final class NetworkHandler {

    private static final String PROTOCOL_VERSION = "5";

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToClient(LoadoutSyncPacket.TYPE, LoadoutSyncPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleLoadoutSync(msg));
        registrar.playToClient(OpenClassEditorPacket.TYPE, OpenClassEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenClassEditor());
        registrar.playToClient(OpenWhitelistEditorPacket.TYPE, OpenWhitelistEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenWhitelistEditor());
        registrar.playToClient(OpenProtectedItemsEditorPacket.TYPE, OpenProtectedItemsEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenProtectedItemsEditor());
        registrar.playToClient(OpenSpawnKitEditorPacket.TYPE, OpenSpawnKitEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenSpawnKitEditor());
        registrar.playToClient(OpenHammerBlocksEditorPacket.TYPE, OpenHammerBlocksEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenHammerBlocksEditor());
        registrar.playToClient(OpenGuardSpawnerEditorPacket.TYPE, OpenGuardSpawnerEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenGuardSpawnerEditor(msg.pos(), msg.entityType(),
                        msg.delaySeconds(), msg.items(), msg.templates()));
        registrar.playToClient(OpenForceLoadoutEditorPacket.TYPE, OpenForceLoadoutEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenForceLoadoutEditor());
        registrar.playToClient(OpenPriceEditorPacket.TYPE, OpenPriceEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenPriceEditor());
        registrar.playToClient(OpenLoadoutScreenPacket.TYPE, OpenLoadoutScreenPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenLoadoutScreen(true, msg.ammoBox()));
        registrar.playToClient(AmmoBoxWaypointPacket.TYPE, AmmoBoxWaypointPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleAmmoBoxWaypoint(msg));
        registrar.playToClient(OpenTransferScreenPacket.TYPE, OpenTransferScreenPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleTransferScreen(msg));
        registrar.playToClient(OpenAttachmentsEditorPacket.TYPE, OpenAttachmentsEditorPacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenAttachmentsEditor());
        registrar.playToClient(OpenUsagePacket.TYPE, OpenUsagePacket.STREAM_CODEC,
                (msg, ctx) -> ClientPacketHandler.handleOpenUsage(msg.rows()));
        registrar.playToServer(PlayerActionPacket.TYPE, PlayerActionPacket.STREAM_CODEC,
                (msg, ctx) -> ClassCommand.runPlayerAction((ServerPlayer) ctx.player(), msg.action()));
    }

    public static void sendLoadoutSync(ServerPlayer player, LoadoutSyncPacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void sendOpenClassEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenClassEditorPacket());
    }

    public static void sendOpenWhitelistEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenWhitelistEditorPacket());
    }

    public static void sendOpenProtectedItemsEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenProtectedItemsEditorPacket());
    }

    public static void sendOpenSpawnKitEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenSpawnKitEditorPacket());
    }

    public static void sendOpenHammerBlocksEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenHammerBlocksEditorPacket());
    }

    public static void sendOpenGuardSpawnerEditor(ServerPlayer player, net.minecraft.core.BlockPos pos,
            @javax.annotation.Nullable ResourceLocation entityType, int delaySeconds,
            java.util.List<ResourceLocation> items,
            java.util.List<uk.iwaservice.classloadout.loadout.GuardSpawnerTemplate> templates) {
        PacketDistributor.sendToPlayer(player,
                new OpenGuardSpawnerEditorPacket(pos, entityType, delaySeconds, items, templates));
    }

    public static void sendOpenForceLoadoutEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenForceLoadoutEditorPacket());
    }

    public static void sendOpenPriceEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenPriceEditorPacket());
    }

    public static void sendOpenLoadoutScreen(ServerPlayer player, boolean ammoBox) {
        PacketDistributor.sendToPlayer(player, new OpenLoadoutScreenPacket(ammoBox));
    }

    public static void sendAmmoBoxWaypoint(ServerPlayer player, AmmoBoxWaypointPacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void sendTransferScreen(ServerPlayer player, java.util.List<String> files, boolean open) {
        PacketDistributor.sendToPlayer(player, new OpenTransferScreenPacket(files, open));
    }

    public static void sendOpenAttachmentsEditor(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenAttachmentsEditorPacket());
    }

    public static void sendOpenUsage(ServerPlayer player, java.util.List<OpenUsagePacket.Row> rows) {
        PacketDistributor.sendToPlayer(player, new OpenUsagePacket(rows));
    }

    /** Client only. */
    public static void sendPlayerAction(String action) {
        PacketDistributor.sendToServer(new PlayerActionPacket(action));
    }

    private NetworkHandler() {}
}
