package uk.iwaservice.classloadout;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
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
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.items.IItemHandler;
import uk.iwaservice.classloadout.command.ClassCommand;
import uk.iwaservice.classloadout.loadout.LoadoutManager;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;
import uk.iwaservice.classloadout.loadout.PersonalLoadout;
import uk.iwaservice.classloadout.loadout.ShopTrials;
import uk.iwaservice.classloadout.loadout.TeamKits;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Forge-bus event handlers: command registration, respawn equip, login sync, hammer AOE breaking. */
public final class ServerEvents {

    /**
     * The generic data-pack-driven "hammer" item tag - matches every SuperbWarfare hammer
     * variant (and anything else that opts in) without a compile-time dependency on
     * SuperbWarfare itself, unlike the rest of this mod's TACZ/SuperbWarfare integrations
     * under {@code compat/}. If SuperbWarfare isn't installed, the tag is simply empty and
     * this check always fails harmlessly.
     */
    private static final TagKey<Item> HAMMER_TAG = ItemTags.create(ResourceLocation.fromNamespaceAndPath("c", "tools/hammer"));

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
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % 20 != 0) {
            return;
        }
        tickGuardSpawners(server);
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
        if (manager.isGuardSpawningPaused()) {
            return;
        }
        for (GlobalPos gpos : List.copyOf(manager.getGuardSpawnerPositions())) {
            ResourceLocation entityTypeId = manager.getGuardSpawnerEntity(gpos);
            ServerLevel level = server.getLevel(gpos.dimension());
            if (entityTypeId == null || level == null || !level.isLoaded(gpos.pos())) {
                continue;
            }
            UUID owned = manager.getGuardSpawnerGuard(gpos);
            if (owned != null) {
                Entity guard = level.getEntity(owned);
                if (guard != null) {
                    provisionGuardItems(guard, manager.getGuardSpawnerItems(gpos), manager);
                }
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
                manager.setGuardSpawnerMissingSince(gpos, server.getTickCount());
                continue;
            }
            if (server.getTickCount() - missingSince >= manager.getGuardSpawnerDelaySeconds(gpos) * 20L) {
                Entity spawned = spawnGuard(level, gpos.pos(), entityTypeId, tag, manager.getGuardSpawnerItems(gpos), manager);
                if (spawned != null) {
                    manager.setGuardSpawnerGuard(gpos, spawned.getUUID());
                }
                manager.setGuardSpawnerMissingSince(gpos, -1);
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

    /** Spawns at the first air block above the spawner (null if none below build height), tags it so the next tick recognizes it as this spawner's guard, and fills any item-handler capability it exposes (e.g. a SuperbWarfare vehicle's battery/ammo slots) with the configured items. */
    @Nullable
    private static Entity spawnGuard(ServerLevel level, BlockPos pos, ResourceLocation entityTypeId, String tag,
            List<ResourceLocation> items, LoadoutManager manager) {
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(entityTypeId).orElse(null);
        if (type == null) {
            return null;
        }
        BlockPos spawn = pos.above();
        while (!level.getBlockState(spawn).isAir()) {
            spawn = spawn.above();
            if (spawn.getY() >= level.getMaxBuildHeight()) {
                return null;
            }
        }
        Entity entity = type.create(level);
        if (entity == null) {
            return null;
        }
        entity.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
        entity.addTag(tag);
        provisionGuardItems(entity, items, manager);
        level.addFreshEntity(entity);
        level.getServer().getPlayerList().broadcastSystemMessage(Component.translatable(
                "classloadout.msg.guardspawner_respawned", entityTypeId.toString(), pos.getX(), pos.getY(), pos.getZ()),
                false);
        return entity;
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
        IItemHandler handler = entity.getCapability(Capabilities.ItemHandler.ENTITY);
        if (handler == null) {
            return;
        }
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
        ResourceLocation centerBlockId = BuiltInRegistries.BLOCK.getKey(event.getState().getBlock());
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
            ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (blockId != null && manager.isHammerBlock(blockId)) {
                serverLevel.destroyBlock(pos, true, player);
            }
        }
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
        // Matches equip-on-respawn's own convention: a player who has never touched their
        // loadout is left alone entirely, by both the clear and the equip below. The spawn
        // kit is deliberately outside this gate - it's not part of the loadout system at
        // all, so it applies to every respawning player unconditionally. Same for the
        // loadouts-enabled kill-switch (see /class disable) - a disabled system means no
        // clear and no equip, but the spawn kit still runs.
        if (manager.isLoadoutsEnabled() && manager.getPersonalLoadout(player.getUUID()) != null) {
            if (Config.CLEAR_INVENTORY_ON_DEATH.get()) {
                clearInventoryExceptProtected(player, manager, false);
            }
            grantAmmoForSlots(player, equipLoadout(player, manager), manager);
        }
        grantSpawnKit(player, manager);
    }

    /** Shared by respawn and the immediate-equip path below - grants each slot's configured ammo (any number of distinct ammo item types), if any. */
    private static void grantAmmoForSlots(ServerPlayer player, ResourceLocation[] slots, LoadoutManager manager) {
        LoadoutSlot[] slotKeys = LoadoutSlot.values();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null) {
                for (Map.Entry<ResourceLocation, Integer> grant : manager.getAmmoGrants(slotKeys[i], slots[i]).entrySet()) {
                    giveItem(player, grant.getKey(), grant.getValue(), manager, false);
                }
            }
        }
    }

    /** Gives every OP-curated spawn kit entry to the player, unconditionally, on every respawn. */
    private static void grantSpawnKit(ServerPlayer player, LoadoutManager manager) {
        for (var entry : manager.getSpawnKit().entrySet()) {
            giveItem(player, entry.getKey(), entry.getValue(), manager, true);
        }
    }

    /**
     * Wipes the player's entire inventory (main inventory, armor, offhand) except items
     * whose base type is on the OP-curated protected-items list, before the loadout is
     * re-equipped over it. Meant to be paired with the {@code keepInventory} gamerule
     * turned on - if it's off, vanilla already dropped (and permanently lost) everything,
     * protected or not, before this event ever fires.
     */
    private static void clearInventoryExceptProtected(ServerPlayer player, LoadoutManager manager, boolean keepAmmoBox) {
        Inventory inventory = player.getInventory();
        clearExceptProtected(inventory.items, manager, keepAmmoBox);
        clearExceptProtected(inventory.armor, manager, keepAmmoBox);
        clearExceptProtected(inventory.offhand, manager, keepAmmoBox);
    }

    private static void clearExceptProtected(NonNullList<ItemStack> slots, LoadoutManager manager, boolean keepAmmoBox) {
        for (int i = 0; i < slots.size(); i++) {
            ItemStack stack = slots.get(i);
            if (stack.isEmpty() || (keepAmmoBox && stack.is(ModRegistry.AMMO_PACK_ITEM.get()))) {
                continue;
            }
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (itemId == null || !manager.isProtectedItem(itemId)) {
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
     * the returned slot array into {@link #grantAmmoForSlots} for that.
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
            }
            EquipmentSlot eq = slot.equipmentSlot();
            if (eq != null) {
                player.setItemSlot(eq, stack);
            } else {
                player.getInventory().setItem(slot.hotbarIndex(), stack);
            }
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
        ResourceLocation[] slots = equipLoadout(player, manager, ammoBox);
        if (slots != null) {
            grantAmmoForSlots(player, slots, manager);
        }
        grantSpawnKit(player, manager);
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
                    ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                    if (ids.contains(typeId.toString())) {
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
            if (!existing.isEmpty() && ItemStack.isSameItemSameComponents(existing, stack)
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
