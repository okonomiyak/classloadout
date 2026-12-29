package uk.iwaservice.classloadout.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import uk.iwaservice.classloadout.client.gui.ClassEditorScreen;
import uk.iwaservice.classloadout.client.gui.ForceLoadoutScreen;
import uk.iwaservice.classloadout.client.gui.GuardSpawnerEditorScreen;
import uk.iwaservice.classloadout.client.gui.HammerBlocksEditorScreen;
import uk.iwaservice.classloadout.client.gui.LoadoutScreen;
import uk.iwaservice.classloadout.client.gui.PriceEditorScreen;
import uk.iwaservice.classloadout.client.gui.ProtectedItemsEditorScreen;
import uk.iwaservice.classloadout.client.gui.SpawnKitEditorScreen;
import uk.iwaservice.classloadout.client.gui.WhitelistEditorScreen;
import uk.iwaservice.classloadout.loadout.GuardSpawnerTemplate;
import uk.iwaservice.classloadout.network.LoadoutSyncPacket;

import javax.annotation.Nullable;
import java.util.List;

/** Client-only entry points for the S2C packets. Never classloaded on a dedicated server. */
public final class ClientPacketHandler {

    public static void handleLoadoutSync(LoadoutSyncPacket msg) {
        LoadoutClientData.applySync(msg.classes(), msg.personal(), msg.whitelists(), msg.ammoGrants(), msg.variants(),
                msg.protectedItems(), msg.spawnKit(), msg.hammerBlocks(), msg.lockedSlots(), msg.whitelistEnabled(),
                msg.prices(), msg.points(), msg.purchasedItems(), msg.bannedItems(), msg.personalPresets(),
                msg.sharedPresets(), msg.allowedAttachments(), msg.attachments(),
                msg.attachmentPrices(), msg.unlocks(), msg.customs(),
                msg.saleCount(), msg.salePercent(), msg.saleItems());
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenHammerBlocksEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new HammerBlocksEditorScreen());
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenProtectedItemsEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new ProtectedItemsEditorScreen());
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenSpawnKitEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new SpawnKitEditorScreen());
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenClassEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new ClassEditorScreen());
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenWhitelistEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new WhitelistEditorScreen());
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenGuardSpawnerEditor(BlockPos pos, @Nullable ResourceLocation entityType,
            int delaySeconds, List<ResourceLocation> items, List<GuardSpawnerTemplate> templates) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new GuardSpawnerEditorScreen(pos, entityType, delaySeconds, items, templates));
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenForceLoadoutEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new ForceLoadoutScreen());
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenPriceEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new PriceEditorScreen());
        }
    }

    /** Server already checked permission level before sending this; re-check defensively anyway. */
    public static void handleOpenAttachmentsEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new uk.iwaservice.classloadout.client.gui.AttachmentsEditorScreen(null));
        }
    }

    public static void handleOpenUsage(List<uk.iwaservice.classloadout.network.OpenUsagePacket.Row> rows) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new uk.iwaservice.classloadout.client.gui.UsageScreen(rows,
                    mc.screen instanceof ClassEditorScreen ? mc.screen : null));
        }
    }

    public static void handleTransferScreen(uk.iwaservice.classloadout.network.OpenTransferScreenPacket msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof uk.iwaservice.classloadout.client.gui.TransferScreen screen) {
            screen.setFiles(msg.files());
        } else if (msg.open() && mc.player != null && mc.player.hasPermissions(2)) {
            mc.setScreen(new uk.iwaservice.classloadout.client.gui.TransferScreen(msg.files(),
                    mc.screen instanceof ClassEditorScreen ? mc.screen : null));
        }
    }

    public static void handleOpenLoadoutScreen(boolean immediate) {
        handleOpenLoadoutScreen(immediate, false);
    }

    public static void handleOpenLoadoutScreen(boolean immediate, boolean ammoBox) {
        Minecraft.getInstance().setScreen(new LoadoutScreen(null, immediate, ammoBox));
    }

    public static void handleAmmoBoxWaypoint(uk.iwaservice.classloadout.network.AmmoBoxWaypointPacket msg) {
        uk.iwaservice.classloadout.compat.JourneyMapCompat.ammoBox(msg.id(), msg.add(), msg.dimension(), msg.pos(), msg.color());
    }

    private ClientPacketHandler() {}
}
