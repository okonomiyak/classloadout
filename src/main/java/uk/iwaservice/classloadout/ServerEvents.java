package uk.iwaservice.classloadout;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import javax.annotation.Nullable;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.server.ServerLifecycleHooks;
import net.minecraft.world.level.GameRules;
import uk.iwaservice.classloadout.command.ClassCommand;
import uk.iwaservice.classloadout.compat.TaczCompat;
import uk.iwaservice.classloadout.loadout.LoadoutManager;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;
import uk.iwaservice.classloadout.loadout.PersonalLoadout;
import uk.iwaservice.classloadout.loadout.ShopTrials;
import uk.iwaservice.classloadout.loadout.TeamKits;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Map;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.*;

/** Forge-bus event handlers: command registration, respawn equip, login sync, hammer AOE breaking. */
public final class ServerEvents {

    /**
     * The generic data-pack-driven "hammer" item tag - matches every SuperbWarfare hammer
     * variant (and anything else that opts in) without a compile-time dependency on
     * SuperbWarfare itself, unlike the rest of this mod's TACZ/SuperbWarfare integrations
     * under {@code compat/}. If SuperbWarfare isn't installed, the tag is simply empty and
     * this check always fails harmlessly.
     */
    private static final TagKey<Item> HAMMER_TAG = ItemTags.create(new ResourceLocation("forge", "tools/hammer"));

    /** How far a guard spawner scans for a tagged entity it doesn't own yet - only to adopt guards spawned before ownership was tracked; owned guards are looked up by UUID at any distance. */
    private static final double GUARD_SPAWNER_SCAN_RADIUS = 48.0;

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        ClassCommand.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            LoadoutManager.get(player.server).sendTo(player.server, player);
            TeamKits.sync(player.server, player, null);
        }
    }

    /** Throttled to once a second - a per-tick full scan of every guard spawner isn't worth the precision (the per-player team kit check is cheap but needs no more than that either). */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || server.getTickCount() % 20 != 0) {
            return;
        }
        tickGuardSpawners(server);
        LoadoutManager.get(server).refreshSale(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            TeamKits.sync(server, player, null);
            ShopTrials.sweep(player);
        }
    }

    /**
     * For each configured guard spawner: while it owns a guard (persisted UUID) nothing is ever
     * respawned, however far the guard wanders or whether its chunk is unloaded - the loaded
     * guard is just re-provisioned. Ownership is cleared only when the guard dies
     * ({@link #onEntityLeaveLevel}); the next tick then starts the configured delay and respawns
     * it at the first air block above it, recording the new guard. A spawner owning nothing first scans
     * {@link #GUARD_SPAWNER_SCAN_RADIUS} for a tagged guard to adopt (spawned before ownership
     * was tracked) so updating doesn't duplicate it. The missing-timer isn't persisted.
     * ponytail: if the server crashes after a guard dies but before the world saves, the spawner
     * keeps the stale UUID and stops respawning; {@code /class guardspawner clear} resets it.
     */
    private static void tickGuardSpawners(MinecraftServer server) {
        LoadoutManager manager = LoadoutManager.get(server);
        Set<GlobalPos> waiting = new HashSet<>();
        if (manager.isGuardSpawningPaused()) {
            hideCountdowns(waiting);
            return;
        }
        for (GlobalPos gpos : List.copyOf(manager.getGuardSpawnerPositions())) {
            ResourceLocation entityTypeId = manager.getGuardSpawnerEntity(gpos);
            ServerLevel level = server.getLevel(gpos.dimension());
            if (entityTypeId == null || level == null) {
                continue;
            }
            boolean loaded = level.isLoaded(gpos.pos());
            UUID owned = manager.getGuardSpawnerGuard(gpos);
            if (owned != null) {
                Entity guard = level.getEntity(owned);
                if (isAbandoned(server, owned, guard, loaded)) {
                    if (guard != null) {
                        guard.discard();
                    }
                    manager.setGuardSpawnerGuard(gpos, null);
                } else if (guard != null && loaded) {
                    provisionGuardItems(guard, manager.getGuardSpawnerItems(gpos), manager);
                }
                continue;
            }
            if (!loaded) {
                continue;
            }
            String tag = guardSpawnerTag(gpos.pos());
            List<Entity> found = level.getEntities((Entity) null, new AABB(gpos.pos()).inflate(GUARD_SPAWNER_SCAN_RADIUS),
                    e -> e.getTags().contains(tag));
            if (!found.isEmpty()) {
                manager.setGuardSpawnerGuard(gpos, found.get(0).getUUID());
                manager.setGuardSpawnerMissingSince(gpos, -1);
                List<ResourceLocation> items = manager.getGuardSpawnerItems(gpos);
                for (Entity guard : found) {
                    provisionGuardItems(guard, items, manager);
                }
                continue;
            }
            long missingSince = manager.getGuardSpawnerMissingSince(gpos);
            if (missingSince < 0) {
                missingSince = server.getTickCount();
                manager.setGuardSpawnerMissingSince(gpos, missingSince);
            }
            long left = manager.getGuardSpawnerDelaySeconds(gpos) - (server.getTickCount() - missingSince) / 20;
            if (left > 0) {
                waiting.add(gpos);
                showCountdown(level, gpos, entityTypeId, left);
            } else {
                Entity spawned = spawnGuard(level, gpos.pos(), entityTypeId, tag, manager.getGuardSpawnerItems(gpos), manager);
                if (spawned != null) {
                    manager.setGuardSpawnerGuard(gpos, spawned.getUUID());
                    server.getPlayerList().broadcastSystemMessage(Component.translatable(
                            "classloadout.msg.guardspawner_respawned", entityTypeId.toString(), gpos.pos().getX(), gpos.pos().getY(), gpos.pos().getZ()),
                            false);
                }
                manager.setGuardSpawnerMissingSince(gpos, -1);
            }
        }
        hideCountdowns(waiting);
    }

    /** The floating "back in N s" text over each waiting spawner. */
    private static final String COUNTDOWN_TAG = "classloadout_countdown";
    private static final Map<GlobalPos, Entity> COUNTDOWNS = new HashMap<>();

    private static void showCountdown(ServerLevel level, GlobalPos gpos, ResourceLocation entityTypeId, long left) {
        EntityType<?> type = EntityType.byString(entityTypeId.toString()).orElse(null);
        BlockPos at = spawnPos(level, gpos.pos());
        if (type == null || at == null) {
            return;
        }
        Entity display = COUNTDOWNS.get(gpos);
        boolean fresh = display == null || display.isRemoved() || display.level() != level;
        if (fresh) {
            display = EntityType.TEXT_DISPLAY.create(level);
            display.addTag(COUNTDOWN_TAG);
        }
        display.moveTo(at.getX() + 0.5, at.getY() + 1.2, at.getZ() + 0.5, 0, 0);
        Component text = Component.translatable("classloadout.gui.guardspawner_countdown", type.getDescription(), left);
        // The display's own setters are private; its data format isn't.
        CompoundTag data = display.saveWithoutId(new CompoundTag());
        data.putString("text", Component.Serializer.toJson(text));
        data.putString("billboard", "center");
        display.load(data);
        if (fresh) {
            level.addFreshEntity(display);
            COUNTDOWNS.put(gpos, display);
        }
    }

    private static void hideCountdowns(Set<GlobalPos> except) {
        COUNTDOWNS.entrySet().removeIf(e -> {
            if (except.contains(e.getKey())) {
                return false;
            }
            e.getValue().discard();
            return true;
        });
    }

    /** Entity data key and, for guards out of the loaded area, memory: the overworld game time a player was last in it. */
    private static final String GUARD_RIDDEN = "classloadout_ridden";
    private static final String GUARD_RIDER = "classloadout_rider";
    private static final Map<UUID, Ridden> GUARD_RIDDEN_AT = new HashMap<>();

    private record Ridden(long at, @Nullable UUID by) {
    }

    /** Whether a guard has been without a player for {@code guardSpawner.abandonedSeconds}. {@code guard} is null while it isn't loaded. */
    private static boolean isAbandoned(MinecraftServer server, UUID id, @Nullable Entity guard, boolean spawnerLoaded) {
        int limit = Config.GUARD_ABANDONED_SECONDS.get();
        if (limit <= 0) {
            return false;
        }
        long now = server.overworld().getGameTime();
        if (guard != null) {
            CompoundTag data = guard.getPersistentData();
            guard.getPassengers().stream().filter(e -> e instanceof Player).findFirst().ifPresent(rider -> {
                data.putLong(GUARD_RIDDEN, now);
                data.putUUID(GUARD_RIDER, rider.getUUID());
            });
            if (!data.contains(GUARD_RIDDEN)) {
                GUARD_RIDDEN_AT.remove(id);
                return false;
            }
            GUARD_RIDDEN_AT.put(id, new Ridden(data.getLong(GUARD_RIDDEN), data.hasUUID(GUARD_RIDER) ? data.getUUID(GUARD_RIDER) : null));
        } else if (spawnerLoaded) {
            GUARD_RIDDEN_AT.putIfAbsent(id, new Ridden(now, null));
        }
        Ridden ridden = GUARD_RIDDEN_AT.get(id);
        if (ridden == null) {
            return false;
        }
        long left = limit - (now - ridden.at()) / 20;
        if (left > 0) {
            ServerPlayer rider = ridden.by() == null || left >= limit ? null : server.getPlayerList().getPlayer(ridden.by());
            // Once in chat, then the last ten seconds above the hotbar.
            if (rider != null && (left == 30 || left <= 10)) {
                rider.displayClientMessage(Component.translatable("classloadout.msg.guard_abandoned", left), left <= 10);
            }
            return false;
        }
        GUARD_RIDDEN_AT.remove(id);
        return true;
    }

    /**
     * A guard given up while it was away must not come back beside its replacement: from an unloaded chunk, or
     * with the player who logged out in it (which isn't {@code loadedFromDisk}). Before there is a replacement
     * it is the spawner's guard again.
     */
    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        int limit = Config.GUARD_ABANDONED_SECONDS.get();
        Entity entity = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (event.loadedFromDisk() && entity.getTags().contains(COUNTDOWN_TAG)) {
            event.setCanceled(true); // left over from a save; the tick makes its own
            return;
        }
        for (String t : entity.getTags()) {
            if (t.startsWith(GUARD_SPAWNER_TAG_PREFIX)) {
                LoadoutManager manager = LoadoutManager.get(level.getServer());
                GlobalPos gpos = GlobalPos.of(level.dimension(), BlockPos.of(Long.parseLong(t.substring(GUARD_SPAWNER_TAG_PREFIX.length()))));
                UUID owner = manager.getGuardSpawnerGuard(gpos);
                long idle = level.getServer().overworld().getGameTime() - entity.getPersistentData().getLong(GUARD_RIDDEN);
                boolean abandoned = event.loadedFromDisk() && limit > 0 && entity.getPersistentData().contains(GUARD_RIDDEN) && idle >= limit * 20L;
                if (!entity.getUUID().equals(owner) && (owner != null || abandoned)) {
                    event.setCanceled(true);
                } else if (owner == null && manager.getGuardSpawnerEntity(gpos) != null) {
                    manager.setGuardSpawnerGuard(gpos, entity.getUUID());
                }
                return;
            }
        }
    }

    /** A guard that is actually destroyed (killed/discarded - not chunk unload or dimension change) releases its spawner so the next tick starts the respawn delay. */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Entity entity = event.getEntity();
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (reason == null || !reason.shouldDestroy()) {
            return;
        }
        for (String t : entity.getTags()) {
            if (t.startsWith(GUARD_SPAWNER_TAG_PREFIX)) {
                GlobalPos gpos = GlobalPos.of(level.dimension(), BlockPos.of(Long.parseLong(t.substring(GUARD_SPAWNER_TAG_PREFIX.length()))));
                LoadoutManager manager = LoadoutManager.get(level.getServer());
                if (entity.getUUID().equals(manager.getGuardSpawnerGuard(gpos))) {
                    manager.setGuardSpawnerGuard(gpos, null);
                }
                return;
            }
        }
    }

    private static final String GUARD_SPAWNER_TAG_PREFIX = "classloadout_guard_";

    private static String guardSpawnerTag(BlockPos pos) {
        return GUARD_SPAWNER_TAG_PREFIX + pos.asLong();
    }

    /** Discards every currently-loaded entity any guard spawner has ever spawned (see {@code /class guardspawner clear}), across every dimension, and resets every spawner's guard ownership so one stuck on a stale UUID recovers; spawners then respawn after their delay (a living guard in an unloaded chunk isn't discarded and may end up duplicated). Doesn't touch spawner config or pause state - a paused spawner won't replace what's cleared here until resumed. */
    public static int clearGuardSpawnerEntities(MinecraftServer server) {
        int count = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getEntities().getAll()) {
                if (entity.getTags().stream().anyMatch(t -> t.startsWith(GUARD_SPAWNER_TAG_PREFIX))) {
                    entity.discard();
                    count++;
                }
            }
        }
        LoadoutManager.get(server).clearGuardSpawnerGuards();
        return count;
    }

    /**
     * Spawns a guard right now, also while paused, in place of the current one ({@code /class guardspawner <pos> test}).
     * Returns null on success, else the message key of what stopped it.
     */
    @Nullable
    public static String testGuardSpawner(ServerLevel level, BlockPos pos) {
        LoadoutManager manager = LoadoutManager.get(level.getServer());
        GlobalPos gpos = GlobalPos.of(level.dimension(), pos);
        ResourceLocation entityTypeId = manager.getGuardSpawnerEntity(gpos);
        if (entityTypeId == null) {
            return "classloadout.msg.guardspawner_none_here";
        }
        UUID owned = manager.getGuardSpawnerGuard(gpos);
        Entity old = owned == null ? null : level.getEntity(owned);
        if (old != null && old.hasPassenger(e -> e instanceof Player)) {
            return "classloadout.msg.guardspawner_occupied";
        }
        manager.setGuardSpawnerGuard(gpos, null);
        Entity spawned = spawnGuard(level, pos, entityTypeId, guardSpawnerTag(pos), manager.getGuardSpawnerItems(gpos), manager);
        if (spawned == null) {
            manager.setGuardSpawnerGuard(gpos, owned);
            return "classloadout.msg.guardspawner_test_failed";
        }
        if (old != null) {
            old.discard();
        }
        manager.setGuardSpawnerGuard(gpos, spawned.getUUID());
        manager.setGuardSpawnerMissingSince(gpos, -1);
        return null;
    }

    /** Spawns at the first air block above the spawner (null if none below build height), tags it so the next tick recognizes it as this spawner's guard, and fills any item-handler capability it exposes (e.g. a SuperbWarfare vehicle's battery/ammo slots) with the configured items. */
    @Nullable
    private static Entity spawnGuard(ServerLevel level, BlockPos pos, ResourceLocation entityTypeId, String tag,
            List<ResourceLocation> items, LoadoutManager manager) {
        // getValue alone falls back to a pig for an unknown id.
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.containsKey(entityTypeId)
                ? ForgeRegistries.ENTITY_TYPES.getValue(entityTypeId) : null;
        if (type == null) {
            return null;
        }
        BlockPos spawn = spawnPos(level, pos);
        if (spawn == null) {
            return null;
        }
        Entity entity = type.create(level);
        if (entity == null) {
            return null;
        }
        float yaw = GuardSpawnerBlock.yaw(level.getBlockState(pos));
        entity.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, yaw, 0);
        entity.setYHeadRot(yaw);
        entity.setYBodyRot(yaw);
        entity.addTag(tag);
        provisionGuardItems(entity, items, manager);
        level.addFreshEntity(entity);
        return entity;
    }

    /** The first air block above the spawner, or null. */
    @Nullable
    private static BlockPos spawnPos(ServerLevel level, BlockPos pos) {
        BlockPos spawn = pos.above();
        while (!level.getBlockState(spawn).isAir()) {
            spawn = spawn.above();
            if (spawn.getY() >= level.getMaxBuildHeight()) {
                return null;
            }
        }
        return spawn;
    }

    /**
     * Fills any item-handler capability the entity exposes (e.g. a SuperbWarfare vehicle's
     * battery/ammo slots) with the configured items, one per slot in order - but only into slots
     * that are currently empty. Called both right after spawning and on every subsequent watch
     * tick while the guard is still alive, so a slot a player emptied out via the vehicle's own
     * inventory GUI gets topped back up within one tick (up to 20 ticks) instead of the guard
     * staying disarmed. Skipping already-occupied slots (rather than always inserting) avoids
     * stacking duplicates into a slot that already has its item.
     */
    private static void provisionGuardItems(Entity entity, List<ResourceLocation> items, LoadoutManager manager) {
        entity.getCapability(ForgeCapabilities.ITEM_HANDLER).ifPresent(handler -> {
            int slot = 0;
            for (ResourceLocation itemId : items) {
                if (slot >= handler.getSlots()) {
                    break;
                }
                if (handler.getStackInSlot(slot).isEmpty()) {
                    ItemStack stack = ItemResolver.resolve(itemId, manager.getItemVariants());
                    if (stack != null && !stack.isEmpty()) {
                        handler.insertItem(slot, stack.copy(), false);
                    }
                }
                slot++;
            }
        });
    }

    /**
     * Breaking a block on the OP-curated hammer-blocks whitelist (see
     * {@code /class hammerblocks}) with a hammer (anything in {@link #HAMMER_TAG}) also
     * destroys every other whitelisted block within {@code hammerAoeRadius} - an
     * explosion-like burst, but limited to block types an OP has explicitly approved so it
     * can't be used to grief arbitrary terrain/builds. The originally-broken block must
     * itself be whitelisted, or no bonus blocks break at all (a hammer is still just a
     * normal tool against everything else). {@link net.minecraft.world.level.Level#destroyBlock}
     * doesn't re-fire this event, so there's no risk of a recursive chain reaction.
     */
    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        Player player = event.getPlayer();
        int radius = Config.HAMMER_AOE_RADIUS.get();
        if (radius <= 0 || !(player instanceof ServerPlayer) || !(event.getLevel() instanceof ServerLevel serverLevel)
                || !player.getMainHandItem().is(HAMMER_TAG)) {
            return;
        }
        LoadoutManager manager = LoadoutManager.get(serverLevel.getServer());
        ResourceLocation centerBlockId = ForgeRegistries.BLOCKS.getKey(event.getState().getBlock());
        if (centerBlockId == null || !manager.isHammerBlock(centerBlockId)) {
            return;
        }
        BlockPos center = event.getPos();
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -radius, -radius),
                center.offset(radius, radius, radius))) {
            if (pos.equals(center) || !serverLevel.isLoaded(pos)) {
                continue;
            }
            BlockState state = serverLevel.getBlockState(pos);
            if (state.isAir()) {
                continue;
            }
            ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(state.getBlock());
            if (blockId != null && manager.isHammerBlock(blockId)) {
                serverLevel.destroyBlock(pos, true, player);
            }
        }
    }

    /**
     * With the keepInventory gamerule off, protected items go back into the dead player's inventory
     * instead of dropping (it is saved with them, so logging out is safe); {@link #onPlayerClone}
     * then carries them over. Gear their loadout is about to hand out again still drops.
     */
    @SubscribeEvent
    public static void onPlayerDrops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        LoadoutManager manager = LoadoutManager.get(player.server);
        event.getDrops().removeIf(drop -> {
            ItemStack stack = drop.getItem();
            if (!manager.isProtected(stack) || isOwnLoadoutGear(player, manager, stack)) {
                return false;
            }
            player.getInventory().add(stack); // shrinks the stack by what fitted
            return stack.isEmpty();
        });
    }

    @SubscribeEvent
    public static void onPlayerClone(PlayerEvent.Clone event) {
        Player original = event.getOriginal();
        // In the other cases vanilla has already copied the whole inventory.
        if (!event.isWasDeath() || !(event.getEntity() instanceof ServerPlayer player) || original.isSpectator()
                || player.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)) {
            return;
        }
        LoadoutManager manager = LoadoutManager.get(player.server);
        for (ItemStack stack : original.getInventory().items) {
            if (manager.isProtected(stack)) {
                // Not into the loadout's own hotbar slots, where a whitelisted item would be replaced.
                NonNullList<ItemStack> items = player.getInventory().items;
                int slot = items.size() - 1;
                while (slot > LoadoutSlot.MELEE.hotbarIndex() && !items.get(slot).isEmpty()) {
                    slot--;
                }
                if (slot > LoadoutSlot.MELEE.hotbarIndex()) {
                    items.set(slot, stack.copy());
                } else {
                    player.getInventory().add(stack.copy());
                }
            }
        }
    }

    private static boolean isOwnLoadoutGear(ServerPlayer player, LoadoutManager manager, ItemStack stack) {
        PersonalLoadout loadout = manager.getPersonalLoadout(player.getUUID());
        return loadout != null && Arrays.stream(LoadoutSlot.values()).anyMatch(slot -> isSameItem(manager, loadout.get(slot), stack));
    }

    private static boolean isSameItem(LoadoutManager manager, @Nullable ResourceLocation id, ItemStack stack) {
        ItemStack resolved = id == null ? null : ItemResolver.resolve(id, manager.getItemVariants());
        return resolved != null && ItemResolver.idOf(resolved).equals(ItemResolver.idOf(stack));
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.isEndConquered() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (Config.REMOVE_PLACED_ON_RESPAWN.get()) {
            removePlacedDevices(player);
        }
        LoadoutManager manager = LoadoutManager.get(player.server);
        manager.forgetCounted(player.getUUID());
        // Matches equip-on-respawn's own convention: a player who has never touched their
        // loadout is left alone entirely, by both the clear and the equip below. The spawn
        // kit is deliberately outside this gate - it's not part of the loadout system at
        // all, so it applies to every respawning player unconditionally. Same for the
        // loadouts-enabled kill-switch (see /class disable) - a disabled system means no
        // clear and no equip, but the spawn kit still runs.
        ResourceLocation[] slots = null;
        if (manager.isLoadoutsEnabled() && manager.getPersonalLoadout(player.getUUID()) != null) {
            if (Config.CLEAR_INVENTORY_ON_DEATH.get()) {
                clearInventoryExceptProtected(player, manager, false);
            }
            slots = equipLoadout(player, manager);
        }
        grantExtras(player, slots, manager);
    }

    /**
     * Shared by respawn and the immediate-equip path below - grants each equipped slot's configured ammo
     * (any number of distinct ammo item types; {@code slots} null = no loadout), then every OP-curated spawn kit entry.
     */
    private static void grantExtras(ServerPlayer player, @Nullable ResourceLocation[] slots, LoadoutManager manager) {
        Map<ResourceLocation, Integer> kept = new HashMap<>();
        LoadoutSlot[] slotKeys = LoadoutSlot.values();
        for (int i = 0; slots != null && i < slots.length; i++) {
            if (slots[i] != null) {
                manager.getAmmoGrants(slotKeys[i], slots[i]).forEach((id, count) -> grant(player, id, count, manager, false, slots, kept));
            }
        }
        manager.getSpawnKit().forEach((id, count) -> grant(player, id, count, manager, true, slots, kept));
    }

    /**
     * Protected items survive the clear, so they are only topped up, or they would pile up with every death.
     * {@code kept}: how many the player had of each, minus what earlier grants already counted.
     */
    private static void grant(ServerPlayer player, ResourceLocation id, int count, LoadoutManager manager, boolean preferHotbar,
            @Nullable ResourceLocation[] equipped, Map<ResourceLocation, Integer> kept) {
        ItemStack stack = ItemResolver.resolve(id, manager.getItemVariants());
        if (stack != null && manager.isProtected(stack)) {
            int had = kept.computeIfAbsent(id, i -> countOutsideLoadout(player, stack, equipped));
            int wanted = stack.getMaxStackSize() == 1 ? 1 : count; // see giveItem
            kept.put(id, Math.max(0, had - wanted));
            count = Math.max(0, wanted - had);
        }
        if (count > 0) {
            giveItem(player, id, count, manager, preferHotbar);
        }
    }

    // ponytail: exact match, so a used TACZ ammo box (its count is in its data) doesn't count as kept.
    private static int countOutsideLoadout(ServerPlayer player, ItemStack like, @Nullable ResourceLocation[] equipped) {
        Inventory inventory = player.getInventory();
        Set<Integer> loadout = new HashSet<>(); // hotbar slots that just got the loadout's own item
        for (LoadoutSlot slot : LoadoutSlot.values()) {
            if (equipped != null && equipped[slot.ordinal()] != null && slot.equipmentSlot() == null) {
                loadout.add(slot.hotbarIndex());
            }
        }
        int count = 0;
        for (int i = 0; i < inventory.items.size(); i++) {
            if (loadout.contains(i)) {
                continue;
            }
            count += ItemStack.isSameItemSameTags(inventory.items.get(i), like) ? inventory.items.get(i).getCount() : 0;
        }
        ItemStack offhand = inventory.offhand.get(0);
        return count + (ItemStack.isSameItemSameTags(offhand, like) ? offhand.getCount() : 0);
    }

    /**
     * Wipes the player's entire inventory (main inventory, armor, offhand) except items
     * whose base type is on the OP-curated protected-items list, before the loadout is
     * re-equipped over it. Meant to be paired with the {@code keepInventory} gamerule
     * turned on - if it's off, only the protected items are left by now (see {@link #onPlayerDrops}).
     */
    private static void clearInventoryExceptProtected(ServerPlayer player, LoadoutManager manager, boolean keepAmmoBox) {
        Inventory inventory = player.getInventory();
        clearExceptProtected(player, inventory.items, manager, keepAmmoBox);
        clearExceptProtected(player, inventory.armor, manager, keepAmmoBox);
        clearExceptProtected(player, inventory.offhand, manager, keepAmmoBox);
    }

    private static void clearExceptProtected(ServerPlayer player, NonNullList<ItemStack> slots, LoadoutManager manager, boolean keepAmmoBox) {
        for (int i = 0; i < slots.size(); i++) {
            ItemStack stack = slots.get(i);
            if (stack.isEmpty() || (keepAmmoBox && stack.is(ModRegistry.AMMO_PACK_ITEM.get()))) {
                continue;
            }
            // The loadout's own gear is handed out anew right after this, so keeping it would double it.
            if (!manager.isProtected(stack) || isOwnLoadoutGear(player, manager, stack)) {
                slots.set(i, ItemStack.EMPTY);
            }
        }
    }

    /**
     * Overwrites hotbar slots 0-5 with the player's own loadout's
     * main/sidearm/throwable/gadget/gadget2/melee items, and the four armor
     * slots with helmet/chestplate/leggings/boots (via {@link
     * LoadoutSlot#equipmentSlot()} instead of a hotbar index - see {@link
     * LoadoutSlot}), clearing any slot they've left unset. Overwriting
     * rather than adding keeps the icon-row order deterministic and avoids
     * duplicate gear if the keepInventory gamerule is on. A player who has
     * never touched their loadout (no assign/select/clear yet) is left
     * alone entirely (returns null).
     *
     * <p>Called on respawn (see below), but also directly from {@code
     * ClassCommand}'s assign/select/clear handlers so a player's gear takes
     * effect immediately while alive (e.g. via the loadout station), not
     * only the next time they die. Doesn't grant ammo itself - callers pass
     * the returned slot array into {@link #grantExtras} for that.
     *
     * <p>A slot whose saved item has since been removed from that slot's
     * whitelist (an OP edit after the player picked it, or a deleted "add
     * held item" variant) is treated the same as an empty slot - equips
     * nothing and grants no ammo - rather than keeping the stale item
     * equipped forever. The saved assignment itself isn't touched, so it
     * comes back on its own if the item is re-whitelisted later. This
     * whitelist gate is skipped for a slot the player has locked (see
     * {@code LoadoutManager#isLocked}) - an OP force-assign is allowed to
     * bypass the whitelist by design, and that has to stay true on every
     * later equip (including future respawns), not just the instant the
     * force command ran, or the item would quietly vanish again the next
     * time this method runs. The same locked-slot bypass, and the same
     * empty-slot fallback otherwise, applies to {@code manager.canEquip} -
     * an item the player hasn't bought yet (or no longer can afford to have
     * bought, which can't actually happen since purchases are permanent, but
     * an OP could still price something after the player already had it
     * equipped) is treated identically to a stale whitelist removal.
     *
     * <p>{@code manager.isBanned} (see {@code /class ban}) is checked first and,
     * unlike whitelist/canEquip, is <em>not</em> skipped for a locked slot - a
     * ban is a hard block meant to override even an OP force-assign, not a
     * player-choice restriction the OP can bypass.
     */
    public static ResourceLocation[] equipLoadout(ServerPlayer player, LoadoutManager manager) {
        return equipLoadout(player, manager, false);
    }

    /** {@code skipAmmoBox}: leave slots holding an ammo box untouched (and ungranted) so a placed box can't be refilled. */
    public static ResourceLocation[] equipLoadout(ServerPlayer player, LoadoutManager manager, boolean skipAmmoBox) {
        PersonalLoadout loadout = manager.getPersonalLoadout(player.getUUID());
        if (loadout == null) {
            return null;
        }
        LoadoutSlot[] slotKeys = LoadoutSlot.values();
        ResourceLocation[] slots = new ResourceLocation[slotKeys.length];
        List<ItemStack> displaced = new ArrayList<>();
        for (int i = 0; i < slotKeys.length; i++) {
            LoadoutSlot slot = slotKeys[i];
            ResourceLocation id = loadout.get(slot);
            if (id != null && manager.isBanned(id)) {
                id = null;
            } else if (id != null && !manager.isLocked(player.getUUID(), slot)
                    && (!manager.isWhitelisted(slot, id) || !manager.canEquip(player.getUUID(), id))) {
                id = null;
            }
            if (skipAmmoBox && ItemResolver.isAmmoBox(id, manager.getItemVariants())) {
                // ponytail: an ammo box the player moved onto another loadout slot's hotbar index can still be overwritten.
                continue;
            }
            slots[i] = id;
            ItemStack stack = id == null ? null : ItemResolver.resolve(id, manager.getItemVariants());
            if (stack == null) {
                stack = ItemStack.EMPTY;
            } else if (!manager.isLocked(player.getUUID(), slot)) {
                // stack is a fresh copy, so this never touches a shared variant tag.
                // Chosen but not yet bought parts stay off the gun.
                if (TaczCompat.applyAttachments(stack, manager.unlockedOnly(player.getUUID(), ItemResolver.idOf(stack),
                        manager.getAttachments(player.getUUID(), id)), manager.getAllowedAttachments())) {
                    TaczCompat.lockAttachments(stack);
                }
            }
            EquipmentSlot eq = slot.equipmentSlot();
            ItemStack old = eq != null ? player.getItemBySlot(eq) : player.getInventory().getItem(slot.hotbarIndex());
            // Loadout gear is replaced as always, or switching guns would pile up free ones.
            if (manager.isProtected(old) && !isOwnLoadoutGear(player, manager, old)
                    && manager.getWhitelist(slot).stream().noneMatch(w -> isSameItem(manager, w, old))) {
                if (stack.isEmpty()) {
                    continue; // nothing to put here, so it can stay
                }
                displaced.add(old);
            }
            if (eq != null) {
                player.setItemSlot(eq, stack);
            } else {
                player.getInventory().setItem(slot.hotbarIndex(), stack);
            }
            if (!stack.isEmpty() && !manager.isLocked(player.getUUID(), slot)) {
                manager.countUse(player.getUUID(), slot, id, stack);
            }
        }
        for (ItemStack stack : displaced) {
            if (!player.getInventory().add(stack) || !stack.isEmpty()) {
                player.drop(stack, false);
            }
        }
        if (!manager.getAllowedAttachments().isEmpty()) {
            TaczCompat.refreshHeldGun(player);
        }
        return slots;
    }

    /**
     * Equips immediately (see {@link #equipLoadout(ServerPlayer, LoadoutManager)}) and, per-slot,
     * grants that slot's configured ammo too - same as respawn. Also runs the same
     * clear-except-protected step as respawn first, when {@code death.clearInventoryOnDeath} is
     * on, so re-visiting the loadout station/locker while alive behaves exactly like a respawn
     * instead of just swapping the six loadout slots over whatever else is in the inventory.
     * Also re-grants the spawn kit, same as respawn - a station visit is meant to fully refresh
     * the player's kit, not just the loadout slots.
     */
    public static void equipLoadout(ServerPlayer player) {
        equipLoadout(player, false);
    }

    public static void equipLoadout(ServerPlayer player, boolean ammoBox) {
        LoadoutManager manager = LoadoutManager.get(player.server);
        if (!manager.isLoadoutsEnabled()) {
            return;
        }
        if (Config.CLEAR_INVENTORY_ON_DEATH.get()) {
            clearInventoryExceptProtected(player, manager, ammoBox);
        }
        removePlacedDevices(player);
        grantExtras(player, equipLoadout(player, manager, ammoBox), manager);
    }

    /**
     * Discards the player's previously placed devices (e.g. SuperbWarfare claymores/C4) in every
     * loaded dimension, so a refill replaces them rather than letting them accumulate. Matches by
     * entity type id against {@code refill.removePlacedOnRefill} and by vanilla {@link OwnableEntity}
     * owner, so it needs no compile-time dependency on the other mod. Entities in unloaded chunks
     * are not reached.
     */
    private static void removePlacedDevices(ServerPlayer player) {
        Set<String> ids = new HashSet<>(Config.REFILL_REMOVE_ENTITIES.get());
        if (ids.isEmpty()) {
            return;
        }
        UUID owner = player.getUUID();
        for (ServerLevel level : player.server.getAllLevels()) {
            List<Entity> found = new ArrayList<>();
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof OwnableEntity ownable && owner.equals(ownable.getOwnerUUID())) {
                    ResourceLocation typeId = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
                    if (typeId != null && ids.contains(typeId.toString())) {
                        found.add(entity);
                    }
                }
            }
            found.forEach(Entity::discard);
        }
    }

    /**
     * Gives {@code count} of {@code itemId} into the player's general inventory (not
     * overwriting anything, dropping any overflow that doesn't fit). A single-instance item
     * (max stack size 1 - e.g. a registered TACZ ammo box variant, which carries its own
     * internal ammo count in its tag) can't be usefully split into {@code count} separate
     * copies, so that case just gives the one exact item as registered and ignores the count.
     * Shared by ammo grants and the spawn kit - both are "resolve an id, give N of it" grants,
     * just triggered differently (per-slot on equip vs. unconditionally on every respawn).
     * {@code preferHotbar} controls which range a brand-new stack lands in first - the spawn
     * kit wants the hotbar (it's meant to be quick-selectable gear), ammo grants want it out
     * of the way in the main inventory instead, so it doesn't cover up the loadout's hotbar gear.
     */
    private static void giveItem(ServerPlayer player, ResourceLocation itemId, int count, LoadoutManager manager, boolean preferHotbar) {
        giveItem(player, itemId, count, manager, preferHotbar, false);
    }

    /** A trial copy of {@code gunId} with every part the player chose for it, paid for or not; replaces their earlier trial copy. */
    public static void giveTrialGun(ServerPlayer player, ResourceLocation gunId, LoadoutManager manager) {
        ItemStack gun = ItemResolver.resolve(gunId, manager.getItemVariants());
        if (gun == null) {
            return;
        }
        if (TaczCompat.applyAttachments(gun, manager.getAttachments(player.getUUID(), gunId), manager.getAllowedAttachments())) {
            TaczCompat.lockAttachments(gun); // else the unpaid parts could be taken off
        }
        ShopTrials.mark(gun);
        Inventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack old = inventory.getItem(i);
            if (ShopTrials.isTrial(old) && ItemResolver.idOf(gun).equals(ItemResolver.idOf(old))) {
                inventory.setItem(i, gun);
                TaczCompat.refreshHeldGun(player);
                return;
            }
        }
        giveOrDrop(player, gun, true);
        TaczCompat.refreshHeldGun(player);
    }

    /** {@code trial} marks the given stacks as shop trial items (see {@link ShopTrials}). */
    public static void giveItem(ServerPlayer player, ResourceLocation itemId, int count, LoadoutManager manager, boolean preferHotbar, boolean trial) {
        ItemStack template = ItemResolver.resolve(itemId, manager.getItemVariants());
        if (template == null || template.isEmpty()) {
            return;
        }
        if (trial) {
            ShopTrials.mark(template);
        }
        int maxStack = template.getMaxStackSize();
        if (maxStack <= 1) {
            giveOrDrop(player, template.copy(), preferHotbar);
            return;
        }
        int remaining = count;
        while (remaining > 0) {
            ItemStack stack = template.copyWithCount(Math.min(maxStack, remaining));
            remaining -= stack.getCount();
            giveOrDrop(player, stack, preferHotbar);
        }
    }

    /**
     * Same net effect as {@code Inventory#add}, but a brand-new stack lands in the range
     * {@code preferHotbar} picks first (hotbar 0-8, else main inventory 9-35), falling back to
     * the other range only if that one's full. Still tops up any existing matching stack first,
     * wherever it already is, same as vanilla.
     */
    private static void giveOrDrop(ServerPlayer player, ItemStack stack, boolean preferHotbar) {
        NonNullList<ItemStack> items = player.getInventory().items;
        for (int i = 0; i < items.size() && !stack.isEmpty(); i++) {
            ItemStack existing = items.get(i);
            if (!existing.isEmpty() && ItemStack.isSameItemSameTags(existing, stack)
                    && existing.getCount() < existing.getMaxStackSize()) {
                int move = Math.min(stack.getCount(), existing.getMaxStackSize() - existing.getCount());
                existing.grow(move);
                stack.shrink(move);
            }
        }
        int firstFrom = preferHotbar ? 0 : 9;
        int firstTo = preferHotbar ? 9 : 36;
        int secondFrom = preferHotbar ? 9 : 0;
        int secondTo = preferHotbar ? 36 : 9;
        if (!stack.isEmpty()) {
            placeInEmptySlot(items, firstFrom, firstTo, stack);
        }
        if (!stack.isEmpty()) {
            placeInEmptySlot(items, secondFrom, secondTo, stack);
        }
        if (!stack.isEmpty()) {
            player.drop(stack, false);
        }
    }

    private static void placeInEmptySlot(NonNullList<ItemStack> items, int from, int to, ItemStack stack) {
        for (int i = from; i < to; i++) {
            if (items.get(i).isEmpty()) {
                items.set(i, stack.copy());
                stack.setCount(0);
                return;
            }
        }
    }

    /**
     * squadtp (optional) cancels a player's lethal-hit LivingDeathEvent to put them into a downed state;
     * receiveCanceled makes that downing hit count as the kill here too. Its later bleed-out death uses
     * genericKill (no attacker entity), so a kill never drops twice.
     */
    @SubscribeEvent(priority = EventPriority.LOW, receiveCanceled = true)
    public static void onPlayerKilled(LivingDeathEvent event) {
        if (Config.KILL_AMMO_DROP_AMOUNT.get() <= 0 || !(event.getEntity() instanceof ServerPlayer victim)
                || !(event.getSource().getEntity() instanceof ServerPlayer killer)
                || killer == victim || killer.isAlliedTo(victim)) {
            return;
        }
        victim.spawnAtLocation(new ItemStack(ModRegistry.AMMO_DROP_ITEM.get()));
    }

    private ServerEvents() {}
}
