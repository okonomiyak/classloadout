package uk.iwaservice.classloadout.resupply;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import uk.iwaservice.classloadout.Config;
import uk.iwaservice.classloadout.network.NetworkHandler;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Placed ammo box: no periodic resupply; right-click (once per player) opens the loadout screen in ammo-box mode. */
public class AmmoPackEntity extends AbstractResupplyPackEntity {

    /** Ticks after opening an ammo box during which its "keep as is" resupply may be claimed. */
    private static final int SESSION_TICKS = 6000;
    /** Player -> server tick the ammo box screen was opened. One resupply per opening. */
    // ponytail: in-memory only, a server restart drops open sessions; fine for a 5-minute window.
    private static final Map<UUID, Integer> SESSIONS = new HashMap<>();

    private final Set<UUID> usedBy = new HashSet<>();

    /** Consumes the player's open ammo box session; false if they haven't just opened one (e.g. a typed command). */
    public static boolean claimResupply(ServerPlayer player) {
        Integer opened = SESSIONS.remove(player.getUUID());
        return opened != null && player.getServer().getTickCount() - opened <= SESSION_TICKS;
    }

    public static final float LARGE_SCALE = 2.0f;
    /** Who sees the beacon: a team name, "@" + player name for a teamless placer, or "" for none. */
    private static final EntityDataAccessor<String> DATA_BEACON_VIEWER =
            SynchedEntityData.defineId(AmmoPackEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> DATA_LARGE =
            SynchedEntityData.defineId(AmmoPackEntity.class, EntityDataSerializers.BOOLEAN);

    public AmmoPackEntity(EntityType<? extends AmmoPackEntity> type, Level level) {
        super(type, level);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_BEACON_VIEWER, "");
        builder.define(DATA_LARGE, false);
    }

    @Override
    protected EntityDimensions getDefaultDimensions(Pose pose) {
        EntityDimensions d = super.getDefaultDimensions(pose);
        return isLarge() ? d.scale(LARGE_SCALE) : d;
    }

    /** Reads the config once at placement, so changing it later doesn't affect boxes already placed. */
    public void applyPlacementOptions(ServerPlayer placer) {
        if (Config.AMMO_PACK_TEAM_BEACON.get()) {
            entityData.set(DATA_BEACON_VIEWER, placer.getTeam() != null
                    ? placer.getTeam().getName() : "@" + placer.getScoreboardName());
        }
        entityData.set(DATA_LARGE, Config.AMMO_PACK_LARGE.get());
    }

    public String getBeaconViewer() {
        return entityData.get(DATA_BEACON_VIEWER);
    }

    public boolean isLarge() {
        return entityData.get(DATA_LARGE);
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (DATA_LARGE.equals(key)) {
            refreshDimensions();
        }
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distanceSq) {
        return !getBeaconViewer().isEmpty() || super.shouldRenderAtSqrDistance(distanceSq);
    }

    @Override
    protected int scanIntervalTicks() {
        return 0; // no periodic scan
    }

    @Override
    protected void applyEffect(ServerPlayer player) {
        // intentionally nothing
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (level().isClientSide) {
            return InteractionResult.sidedSuccess(true);
        }
        if (!(player instanceof ServerPlayer sp) || !isAlly(sp)) {
            return InteractionResult.PASS;
        }
        if (!usedBy.add(sp.getUUID())) {
            sp.displayClientMessage(Component.translatable("classloadout.msg.ammo_box_used"), true);
            return InteractionResult.CONSUME;
        }
        SESSIONS.put(sp.getUUID(), sp.getServer().getTickCount());
        NetworkHandler.sendOpenLoadoutScreen(sp, true);
        return InteractionResult.CONSUME;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        ListTag list = new ListTag();
        usedBy.forEach(u -> list.add(NbtUtils.createUUID(u)));
        tag.put("UsedBy", list);
        tag.putString("BeaconViewer", getBeaconViewer());
        tag.putBoolean("Large", isLarge());
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        usedBy.clear();
        entityData.set(DATA_BEACON_VIEWER, tag.getString("BeaconViewer"));
        entityData.set(DATA_LARGE, tag.getBoolean("Large"));
        for (Tag t : tag.getList("UsedBy", Tag.TAG_INT_ARRAY)) {
            usedBy.add(NbtUtils.loadUUID(t));
        }
    }
}
