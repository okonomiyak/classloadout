package uk.iwaservice.classloadout.loadout;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import uk.iwaservice.classloadout.ClassLoadoutMod;
import uk.iwaservice.classloadout.network.LoadoutSyncPacket;
import uk.iwaservice.classloadout.network.NetworkHandler;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-authoritative registry of six things, persisted with the
 * overworld: admin-defined preset classes, the OP-curated per-slot item
 * whitelists, the OP-curated protected-items list (exempt from the on-death
 * inventory clear, see {@code Config.CLEAR_INVENTORY_ON_DEATH}), the
 * OP-curated spawn kit (item/count pairs given to every player on every
 * respawn, unconditionally - not tied to any loadout slot or whitelist),
 * the OP-curated hammer AOE block whitelist (block types a SuperbWarfare
 * hammer's area-of-effect break is allowed to also destroy), and each
 * player's own personal loadout (the thing that actually gets equipped on
 * respawn). The only writers are the {@code /class} commands - there is no
 * other mutation path (no config-file editing, no C2S packets). Presets,
 * whitelists, protected items, the spawn kit and the hammer block list are
 * OP-only; a player's own loadout is self-service (assigning a whitelisted
 * item to a slot, or applying a preset as a starting point - presets are
 * not themselves whitelist-restricted, since defining one already requires
 * OP permission).
 */
public class LoadoutManager extends SavedData {
    private static final String DATA_NAME = "classloadout_classes";

    /** Insertion order preserved so the editor/select screens list classes consistently. */
    private final Map<UUID, ClassDefinition> classes = new LinkedHashMap<>();
    /** Absent entry = player has never touched their loadout; present (even if all-empty) = they have. */
    private final Map<UUID, PersonalLoadout> personalLoadouts = new java.util.HashMap<>();
    /** Player-created presets (see {@code /class mypreset}), capped at {@link #MAX_PERSONAL_PRESETS} per player - reuses {@link ClassDefinition}'s shape since the data is identical, just self-service and visible/usable only by their own owner (never synced to anyone else, unlike the OP-managed {@link #classes}). */
    private final Map<UUID, List<ClassDefinition>> personalPresets = new java.util.HashMap<>();
    /** Received-preset "inbox" per player (see {@link #receiveSharedPreset}), capped at {@link #MAX_SHARED_PRESETS} - separate from {@link #personalPresets} so incoming shares never compete with the player's own two. */
    private final Map<UUID, List<ClassDefinition>> sharedPresets = new java.util.HashMap<>();
    /** OP-forced slots (via {@code /class force assign}/{@code force select} and their all/team variants): the player can't self-service-change these until an OP frees them (assigning {@code minecraft:air} to a forced slot unlocks it - see {@code ClassCommand}). */
    private final Map<UUID, Set<LoadoutSlot>> lockedSlots = new java.util.HashMap<>();
    /** OP-curated per-vanilla-scoreboard-team "standard kits" (see {@code /class teamkit}): team name -> slot -> item. The team need not exist yet. Applied to members as a force-assign by {@code TeamKits}. */
    private final Map<String, Map<LoadoutSlot, ResourceLocation>> teamKits = new LinkedHashMap<>();
    /** Per player, the team whose kit is currently applied plus what each overridden slot held before (so leaving restores it exactly) - persisted so a restart mid-match still restores correctly. */
    private final Map<UUID, AppliedTeamKit> appliedTeamKits = new HashMap<>();
    /** Insertion order preserved for a stable whitelist-editor grid; empty (or absent) = nothing assignable yet. */
    private final Map<LoadoutSlot, Set<ResourceLocation>> whitelists = new EnumMap<>(LoadoutSlot.class);
    /** Optional per-whitelist-entry ammo grants: slot -> whitelisted item -> (ammo item -> count). A whitelist entry can grant any number of distinct ammo item types; absent/empty = that item grants no ammo. */
    private final Map<LoadoutSlot, Map<ResourceLocation, Map<ResourceLocation, Integer>>> ammoGrants = new EnumMap<>(LoadoutSlot.class);
    /**
     * OP-registered "exact held item" whitelist entries: a synthetic
     * {@code classloadout:variant_<uuid>} id mapped to the full saved NBT of
     * whatever item was in the OP's hand when they registered it (item,
     * count and tag - enchantments, custom name, TACZ gun attachments,
     * anything). These ids flow through {@link #whitelists}/{@link PersonalLoadout}
     * exactly like any other item id; only resolving one back into a real
     * {@link ItemStack} (see {@link uk.iwaservice.classloadout.ItemResolver})
     * needs to know about this map.
     */
    private final Map<ResourceLocation, CompoundTag> itemVariants = new LinkedHashMap<>();
    /** Wall-clock registration time (epoch millis) per {@link #itemVariants} entry, shown in the whitelist editor's tooltip. */
    private final Map<ResourceLocation, Long> variantRegisteredAt = new LinkedHashMap<>();
    /** OP-assigned folder name per {@link #itemVariants} entry, purely organizational (lets the whitelist editor's Held-items tab filter a long variant list into groups). Absent = uncategorized. */
    private final Map<ResourceLocation, String> variantFolders = new LinkedHashMap<>();
    /** OP-curated: items that survive the on-death inventory clear (see {@code clearInventoryOnDeath}). Matched by base item type, not exact NBT. */
    private final Set<ResourceLocation> protectedItems = new LinkedHashSet<>();
    /** OP-curated: items temporarily blocked from equipping regardless of whitelist state (see {@code /class ban}, toggled in-place from the whitelist editor). Unlike whitelist, this isn't bypassed by a locked slot - a ban is a hard block, not a player-choice restriction. */
    private final Set<ResourceLocation> bannedItems = new LinkedHashSet<>();
    /** OP-curated: item -> count given to every player on every respawn, unconditionally (not tied to the loadout system at all - see {@code ServerEvents}). Insertion order preserved for a stable editor grid. */
    private final Map<ResourceLocation, Integer> spawnKit = new LinkedHashMap<>();
    /** OP-curated: block types (registry names, not items) a SuperbWarfare hammer's area-of-effect break can also destroy - see {@code Config.HAMMER_AOE_RADIUS}. */
    private final Set<ResourceLocation> hammerBlocks = new LinkedHashSet<>();
    /** Guard spawner block config, keyed by world position - see {@code GuardSpawnerBlock}/{@code ServerEvents#tickGuardSpawners}. Absent entity type = block placed but not configured yet, so it never spawns anything. */
    private final Map<GlobalPos, ResourceLocation> guardSpawnerEntity = new LinkedHashMap<>();
    private final Map<GlobalPos, Integer> guardSpawnerDelaySeconds = new LinkedHashMap<>();
    private final Map<GlobalPos, List<ResourceLocation>> guardSpawnerItems = new LinkedHashMap<>();
    /** Tick the guarded entity was last observed missing; not persisted (a fresh server start just re-observes on its own). -1 = currently present (or never checked). */
    private final Map<GlobalPos, Long> guardSpawnerMissingSince = new HashMap<>();
    /** UUID of the guard each spawner currently owns; persisted so a guard that wanders off or whose chunk unloads is never mistaken for a dead one. Cleared only when that guard dies (see {@code ServerEvents}). */
    private final Map<GlobalPos, UUID> guardSpawnerGuard = new HashMap<>();
    /** Global OP kill-switch for every guard spawner's watch/respawn tick (see {@code /class guardspawner pause|resume}) - individual block config is untouched, just not acted on while true. */
    private boolean guardSpawningPaused = false;
    /** Named, reusable guard spawner configs an OP can apply to any spawner block - see {@link GuardSpawnerTemplate}. Not tied to any position, unlike the per-block maps above. Insertion order preserved for a stable list. */
    private final Map<UUID, GuardSpawnerTemplate> guardSpawnerTemplates = new LinkedHashMap<>();
    /** Global OP kill-switch for whitelist enforcement (see {@code /class whitelist enable|disable}): while false, {@link #isWhitelisted} treats every item as allowed on every slot, without touching the whitelists themselves. */
    private boolean whitelistEnabled = true;
    /** Global OP kill-switch for the whole loadout system (see {@code /class disable|enable}): while false, respawn/immediate equip is skipped entirely (no clear, no equip, no ammo grant) - players just keep whatever they're carrying. Class definitions, personal assignments etc. are untouched, so re-enabling picks up right where it left off. */
    private boolean loadoutsEnabled = true;
    /** OP-granted currency balance per player (see {@code /class points add|set}), spent via {@code /class buy} - independent of any vanilla scoreboard. Absent = 0. */
    private final Map<UUID, Integer> points = new HashMap<>();
    /** OP-curated: item -> point cost (see {@code /class price}). Absent/non-positive = free - see {@link #canEquip}. Insertion order preserved for a stable shop grid. */
    private final Map<ResourceLocation, Integer> itemPrices = new LinkedHashMap<>();
    /** Per-player set of priced items permanently unlocked via {@code /class buy} - see {@link #canEquip}. */
    private final Map<UUID, Set<ResourceLocation>> purchasedItems = new HashMap<>();

    public static LoadoutManager get(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(new SavedData.Factory<>(LoadoutManager::new, LoadoutManager::load), DATA_NAME);
    }

    public LoadoutManager() {
    }

    // --- presets (admin-managed) ---

    public List<ClassDefinition> list() {
        return new ArrayList<>(classes.values());
    }

    @Nullable
    public ClassDefinition get(UUID id) {
        return classes.get(id);
    }

    public void saveOrUpdate(MinecraftServer server, ClassDefinition definition) {
        classes.put(definition.id(), definition);
        setDirty();
        broadcastAll(server);
    }

    public boolean delete(MinecraftServer server, UUID id) {
        boolean removed = classes.remove(id) != null;
        if (removed) {
            setDirty();
            broadcastAll(server);
        }
        return removed;
    }

    // --- slot whitelists (OP-curated) ---

    public Set<ResourceLocation> getWhitelist(LoadoutSlot slot) {
        return whitelists.getOrDefault(slot, Set.of());
    }

    public boolean isWhitelisted(LoadoutSlot slot, ResourceLocation item) {
        return !whitelistEnabled || getWhitelist(slot).contains(item);
    }

    public boolean isLoadoutsEnabled() {
        return loadoutsEnabled;
    }

    /** Toggles the global loadout-system kill-switch (see {@code /class disable|enable}). */
    public void setLoadoutsEnabled(boolean enabled) {
        loadoutsEnabled = enabled;
        setDirty();
    }

    public boolean isWhitelistEnabled() {
        return whitelistEnabled;
    }

    /** Toggles the global kill-switch above; synced to every online player so the loadout screen's picker/whitelist-greyout follow suit. */
    public void setWhitelistEnabled(MinecraftServer server, boolean enabled) {
        whitelistEnabled = enabled;
        setDirty();
        broadcastAll(server);
    }

    // --- shop (points-based weapon purchase) ---

    public int getPoints(UUID player) {
        return points.getOrDefault(player, 0);
    }

    /** Adds {@code delta} (may be negative) to a player's balance, floored at 0. */
    public void addPoints(MinecraftServer server, ServerPlayer player, int delta) {
        points.put(player.getUUID(), Math.max(0, getPoints(player.getUUID()) + delta));
        setDirty();
        sendTo(server, player);
    }

    public void setPoints(MinecraftServer server, ServerPlayer player, int amount) {
        points.put(player.getUUID(), Math.max(0, amount));
        setDirty();
        sendTo(server, player);
    }

    public Map<ResourceLocation, Integer> getPrices() {
        return new LinkedHashMap<>(itemPrices);
    }

    /** 0 means free/not for sale - the item needs no purchase to equip, same as before this system existed. */
    public int getPrice(ResourceLocation item) {
        return itemPrices.getOrDefault(item, 0);
    }

    /** {@code cost 0} removes the item's price (free again) - same "0 clears the entry" convention as ammo grants/spawn kit entries. Global, so synced to every client. */
    public void setPrice(MinecraftServer server, ResourceLocation item, int cost) {
        boolean changed = cost <= 0 ? itemPrices.remove(item) != null : !Integer.valueOf(cost).equals(itemPrices.put(item, cost));
        if (changed) {
            setDirty();
            broadcastAll(server);
        }
    }

    public boolean isPurchased(UUID player, ResourceLocation item) {
        Set<ResourceLocation> owned = purchasedItems.get(player);
        return owned != null && owned.contains(item);
    }

    /**
     * True if {@code item} needs no purchase (free/not priced) or the player already bought it.
     * Checked alongside {@link #isWhitelisted} by {@code /class assign} and the equip-time
     * re-check ({@code ServerEvents#equipLoadout}) - purchase and whitelisting are independent
     * OP-curated axes, both must pass for a player to self-service equip an item into a slot.
     */
    public boolean canEquip(UUID player, ResourceLocation item) {
        return getPrice(item) <= 0 || isPurchased(player, item);
    }

    public enum PurchaseResult { OK, NOT_FOR_SALE, ALREADY_OWNED, INSUFFICIENT_FUNDS }

    /**
     * Player self-service ({@code /class buy}): spends points to permanently unlock a priced
     * item. Doesn't touch or require slot whitelisting - once bought, the item still has to be on
     * a slot's whitelist (or whitelist enforcement disabled) to actually be assignable there.
     */
    public PurchaseResult buy(MinecraftServer server, ServerPlayer player, ResourceLocation item) {
        int price = getPrice(item);
        if (price <= 0) {
            return PurchaseResult.NOT_FOR_SALE;
        }
        UUID uuid = player.getUUID();
        if (isPurchased(uuid, item)) {
            return PurchaseResult.ALREADY_OWNED;
        }
        if (getPoints(uuid) < price) {
            return PurchaseResult.INSUFFICIENT_FUNDS;
        }
        points.put(uuid, getPoints(uuid) - price);
        purchasedItems.computeIfAbsent(uuid, u -> new LinkedHashSet<>()).add(item);
        setDirty();
        sendTo(server, player);
        return PurchaseResult.OK;
    }

    public void addToWhitelist(MinecraftServer server, LoadoutSlot slot, ResourceLocation item) {
        if (whitelists.computeIfAbsent(slot, s -> new LinkedHashSet<>()).add(item)) {
            setDirty();
            broadcastAll(server);
        }
    }

    public void removeFromWhitelist(MinecraftServer server, LoadoutSlot slot, ResourceLocation item) {
        Set<ResourceLocation> set = whitelists.get(slot);
        boolean changed = set != null && set.remove(item);
        Map<ResourceLocation, Map<ResourceLocation, Integer>> grants = ammoGrants.get(slot);
        if (grants != null && grants.remove(item) != null) {
            changed = true;
        }
        if (changed) {
            setDirty();
            broadcastAll(server);
        }
        // Deliberately not garbage-collecting itemVariants here: the same variant id could still
        // be whitelisted on another slot, and an orphaned entry is harmless (just a few bytes of NBT).
    }

    /**
     * Registers {@code held} (item, count and full tag preserved as-is) as a new whitelist
     * entry for {@code slot} under a fresh synthetic id, so an OP can whitelist an exact
     * NBT-bearing item (enchantments, custom name, TACZ gun attachments, ...) rather than
     * just the bare item type. Returns null (no-op) if {@code held} is empty.
     */
    @Nullable
    public ResourceLocation addHeldItemToWhitelist(MinecraftServer server, LoadoutSlot slot, ItemStack held) {
        if (held.isEmpty()) {
            return null;
        }
        ResourceLocation variantId = variantId(UUID.randomUUID());
        itemVariants.put(variantId, (CompoundTag) held.save(server.registryAccess()));
        variantRegisteredAt.put(variantId, System.currentTimeMillis());
        whitelists.computeIfAbsent(slot, s -> new LinkedHashSet<>()).add(variantId);
        setDirty();
        broadcastAll(server);
        return variantId;
    }

    /**
     * Same idea as {@link #addHeldItemToWhitelist}, but registers the variant without adding
     * it to any slot's whitelist - used by the ammo grant popup, which just needs a specific
     * NBT-bearing item id to store as an ammo grant's ammo item, not a whitelist entry.
     * {@code id} is client-generated (not server-generated like the whitelist flow above)
     * because the ammo grant screen needs to know the resulting id immediately, before the
     * next sync round-trip, to fill in its own pending state.
     */
    public void registerItemVariant(MinecraftServer server, UUID id, ItemStack held) {
        if (held.isEmpty()) {
            return;
        }
        itemVariants.put(variantId(id), (CompoundTag) held.save(server.registryAccess()));
        variantRegisteredAt.put(variantId(id), System.currentTimeMillis());
        setDirty();
        broadcastAll(server);
    }

    /**
     * Permanently removes a registered held-item variant so it stops appearing in the item
     * catalog. Mirrors {@link #removeFromWhitelist}'s tolerance for orphans in the other
     * direction: if the variant is still referenced by a whitelist/ammo grant/spawn kit entry,
     * that entry is left as-is and simply resolves to nothing (same graceful "unknown id"
     * fallback already used everywhere ids are resolved), rather than cascading the deletion.
     */
    public void deleteItemVariant(MinecraftServer server, ResourceLocation variantId) {
        if (itemVariants.remove(variantId) != null) {
            variantRegisteredAt.remove(variantId);
            variantFolders.remove(variantId);
            setDirty();
            broadcastAll(server);
        }
    }

    /** Purely organizational grouping for the whitelist editor's Held-items tab. Blank clears it (back to uncategorized). No-op if {@code variantId} was never registered. */
    public void setVariantFolder(MinecraftServer server, ResourceLocation variantId, String folder) {
        if (!itemVariants.containsKey(variantId)) {
            return;
        }
        if (folder.isBlank()) {
            variantFolders.remove(variantId);
        } else {
            variantFolders.put(variantId, folder);
        }
        setDirty();
        broadcastAll(server);
    }

    private static ResourceLocation variantId(UUID id) {
        return ResourceLocation.fromNamespaceAndPath(ClassLoadoutMod.MODID, "variant_" + id);
    }

    /** Server-side counterpart of {@code LoadoutClientData.getItemVariants()}; used to resolve slot/whitelist ids back into real ItemStacks (see {@link uk.iwaservice.classloadout.ItemResolver}). */
    public Map<ResourceLocation, CompoundTag> getItemVariants() {
        return itemVariants;
    }

    public Map<ResourceLocation, Long> getVariantRegisteredAt() {
        return variantRegisteredAt;
    }

    // --- per-whitelist-entry ammo grants (OP-curated; a whitelisted item can grant any number of distinct ammo item types) ---

    /** Never null - an item with no ammo grants yet returns an empty map. */
    public Map<ResourceLocation, Integer> getAmmoGrants(LoadoutSlot slot, ResourceLocation item) {
        Map<ResourceLocation, Map<ResourceLocation, Integer>> bySlot = ammoGrants.get(slot);
        Map<ResourceLocation, Integer> grants = bySlot == null ? null : bySlot.get(item);
        return grants == null ? Map.of() : grants;
    }

    /** A count of 0 (or less) removes just this {@code ammoItem} entry instead of adding/updating one - other ammo grants already on {@code item} are untouched either way. */
    public void setAmmoGrantEntry(MinecraftServer server, LoadoutSlot slot, ResourceLocation item, ResourceLocation ammoItem, int count) {
        if (count <= 0) {
            removeAmmoGrantEntry(server, slot, item, ammoItem);
            return;
        }
        ammoGrants.computeIfAbsent(slot, s -> new LinkedHashMap<>())
                .computeIfAbsent(item, i -> new LinkedHashMap<>())
                .put(ammoItem, count);
        setDirty();
        broadcastAll(server);
    }

    public void removeAmmoGrantEntry(MinecraftServer server, LoadoutSlot slot, ResourceLocation item, ResourceLocation ammoItem) {
        Map<ResourceLocation, Map<ResourceLocation, Integer>> bySlot = ammoGrants.get(slot);
        Map<ResourceLocation, Integer> grants = bySlot == null ? null : bySlot.get(item);
        if (grants != null && grants.remove(ammoItem) != null) {
            setDirty();
            broadcastAll(server);
        }
    }

    // --- protected items (OP-curated, exempt from the on-death inventory clear) ---

    public Set<ResourceLocation> getProtectedItems() {
        return protectedItems;
    }

    public boolean isProtectedItem(ResourceLocation item) {
        return protectedItems.contains(item);
    }

    public void addProtectedItem(MinecraftServer server, ResourceLocation item) {
        if (protectedItems.add(item)) {
            setDirty();
            broadcastAll(server);
        }
    }

    public void removeProtectedItem(MinecraftServer server, ResourceLocation item) {
        if (protectedItems.remove(item)) {
            setDirty();
            broadcastAll(server);
        }
    }

    // --- banned items (OP-curated, hard-blocked from equipping regardless of whitelist) ---

    public Set<ResourceLocation> getBannedItems() {
        return bannedItems;
    }

    public boolean isBanned(ResourceLocation item) {
        return bannedItems.contains(item);
    }

    public void addBannedItem(MinecraftServer server, ResourceLocation item) {
        if (bannedItems.add(item)) {
            clearFromPersonalLoadouts(item);
            setDirty();
            broadcastAll(server);
        }
    }

    /** A ban is absolute (see {@link #isBanned}) - anyone with the newly-banned item already
     * assigned to a slot has that slot reset to unset, same as if they'd never picked anything,
     * rather than leaving a selection they can no longer equip sitting there unexplained. */
    private void clearFromPersonalLoadouts(ResourceLocation item) {
        for (Map.Entry<UUID, PersonalLoadout> entry : personalLoadouts.entrySet()) {
            PersonalLoadout loadout = entry.getValue();
            for (LoadoutSlot slot : LoadoutSlot.values()) {
                if (item.equals(loadout.get(slot))) {
                    loadout = loadout.withSlot(slot, null);
                }
            }
            entry.setValue(loadout);
        }
    }

    public void removeBannedItem(MinecraftServer server, ResourceLocation item) {
        if (bannedItems.remove(item)) {
            setDirty();
            broadcastAll(server);
        }
    }

    // --- spawn kit (OP-curated, granted to every player on every respawn, unconditionally) ---

    public Map<ResourceLocation, Integer> getSpawnKit() {
        return spawnKit;
    }

    /** A count of 0 (or less) removes the entry instead of setting one. */
    public void setSpawnKitEntry(MinecraftServer server, ResourceLocation item, int count) {
        if (count <= 0) {
            removeSpawnKitEntry(server, item);
            return;
        }
        spawnKit.put(item, count);
        setDirty();
        broadcastAll(server);
    }

    public void removeSpawnKitEntry(MinecraftServer server, ResourceLocation item) {
        if (spawnKit.remove(item) != null) {
            setDirty();
            broadcastAll(server);
        }
    }

    // --- hammer AOE block whitelist (OP-curated) ---

    public Set<ResourceLocation> getHammerBlocks() {
        return hammerBlocks;
    }

    public boolean isHammerBlock(ResourceLocation block) {
        return hammerBlocks.contains(block);
    }

    public void addHammerBlock(MinecraftServer server, ResourceLocation block) {
        if (hammerBlocks.add(block)) {
            setDirty();
            broadcastAll(server);
        }
    }

    public void removeHammerBlock(MinecraftServer server, ResourceLocation block) {
        if (hammerBlocks.remove(block)) {
            setDirty();
            broadcastAll(server);
        }
    }

    // --- guard spawners (OP-curated, per-block; not synced to clients - only the editing OP ever needs one block's config) ---

    @Nullable
    public ResourceLocation getGuardSpawnerEntity(GlobalPos pos) {
        return guardSpawnerEntity.get(pos);
    }

    public int getGuardSpawnerDelaySeconds(GlobalPos pos) {
        return guardSpawnerDelaySeconds.getOrDefault(pos, 60);
    }

    public List<ResourceLocation> getGuardSpawnerItems(GlobalPos pos) {
        return guardSpawnerItems.getOrDefault(pos, List.of());
    }

    public Set<GlobalPos> getGuardSpawnerPositions() {
        return guardSpawnerEntity.keySet();
    }

    public long getGuardSpawnerMissingSince(GlobalPos pos) {
        return guardSpawnerMissingSince.getOrDefault(pos, -1L);
    }

    public void setGuardSpawnerMissingSince(GlobalPos pos, long tick) {
        if (tick < 0) {
            guardSpawnerMissingSince.remove(pos);
        } else {
            guardSpawnerMissingSince.put(pos, tick);
        }
    }

    @Nullable
    public UUID getGuardSpawnerGuard(GlobalPos pos) {
        return guardSpawnerGuard.get(pos);
    }

    public void setGuardSpawnerGuard(GlobalPos pos, @Nullable UUID guard) {
        if (guard == null) {
            guardSpawnerGuard.remove(pos);
        } else {
            guardSpawnerGuard.put(pos, guard);
        }
        setDirty();
    }

    public void clearGuardSpawnerGuards() {
        guardSpawnerGuard.clear();
        setDirty();
    }

    public void setGuardSpawnerConfig(GlobalPos pos, ResourceLocation entityType, int delaySeconds) {
        guardSpawnerEntity.put(pos, entityType);
        guardSpawnerDelaySeconds.put(pos, Math.max(1, delaySeconds));
        guardSpawnerItems.computeIfAbsent(pos, p -> new ArrayList<>());
        setDirty();
    }

    public void addGuardSpawnerItem(GlobalPos pos, ResourceLocation item) {
        List<ResourceLocation> items = guardSpawnerItems.computeIfAbsent(pos, p -> new ArrayList<>());
        if (!items.contains(item)) {
            items.add(item);
            setDirty();
        }
    }

    public void removeGuardSpawnerItem(GlobalPos pos, ResourceLocation item) {
        List<ResourceLocation> items = guardSpawnerItems.get(pos);
        if (items != null && items.remove(item)) {
            setDirty();
        }
    }

    /** Called when the block itself is removed from the world - drops its config entirely rather than leaving it orphaned forever. */
    public void removeGuardSpawner(GlobalPos pos) {
        guardSpawnerEntity.remove(pos);
        guardSpawnerDelaySeconds.remove(pos);
        guardSpawnerItems.remove(pos);
        guardSpawnerMissingSince.remove(pos);
        guardSpawnerGuard.remove(pos);
        setDirty();
    }

    // --- guard spawner templates (named, reusable configs an OP can apply to any spawner block) ---

    public List<GuardSpawnerTemplate> listGuardSpawnerTemplates() {
        return new ArrayList<>(guardSpawnerTemplates.values());
    }

    @Nullable
    public GuardSpawnerTemplate getGuardSpawnerTemplate(UUID id) {
        return guardSpawnerTemplates.get(id);
    }

    /** Creates a new template (id from the client, like presets) or renames/reconfigures an existing one - either way its item list is untouched here, see {@link #addGuardSpawnerTemplateItem}/{@link #removeGuardSpawnerTemplateItem}. */
    public void saveGuardSpawnerTemplate(UUID id, String name, ResourceLocation entityType, int delaySeconds) {
        GuardSpawnerTemplate existing = guardSpawnerTemplates.get(id);
        List<ResourceLocation> items = existing != null ? existing.items() : List.of();
        guardSpawnerTemplates.put(id, new GuardSpawnerTemplate(id, name, entityType, delaySeconds, items));
        setDirty();
    }

    public void addGuardSpawnerTemplateItem(UUID id, ResourceLocation item) {
        GuardSpawnerTemplate t = guardSpawnerTemplates.get(id);
        if (t == null || t.items().contains(item)) {
            return;
        }
        List<ResourceLocation> items = new ArrayList<>(t.items());
        items.add(item);
        guardSpawnerTemplates.put(id, new GuardSpawnerTemplate(id, t.name(), t.entityType(), t.delaySeconds(), items));
        setDirty();
    }

    public void removeGuardSpawnerTemplateItem(UUID id, ResourceLocation item) {
        GuardSpawnerTemplate t = guardSpawnerTemplates.get(id);
        if (t == null) {
            return;
        }
        List<ResourceLocation> items = new ArrayList<>(t.items());
        if (items.remove(item)) {
            guardSpawnerTemplates.put(id, new GuardSpawnerTemplate(id, t.name(), t.entityType(), t.delaySeconds(), items));
            setDirty();
        }
    }

    public boolean deleteGuardSpawnerTemplate(UUID id) {
        boolean removed = guardSpawnerTemplates.remove(id) != null;
        if (removed) {
            setDirty();
        }
        return removed;
    }

    /** Overwrites a spawner block's entity/delay/items wholesale with a template's - the same three per-position maps {@code /class guardspawner <pos> config}/{@code item add}/{@code item remove} mutate one at a time. */
    public void applyGuardSpawnerTemplate(GlobalPos pos, GuardSpawnerTemplate template) {
        guardSpawnerEntity.put(pos, template.entityType());
        guardSpawnerDelaySeconds.put(pos, template.delaySeconds());
        guardSpawnerItems.put(pos, new ArrayList<>(template.items()));
        setDirty();
    }

    public boolean isGuardSpawningPaused() {
        return guardSpawningPaused;
    }

    public void setGuardSpawningPaused(boolean paused) {
        guardSpawningPaused = paused;
        setDirty();
    }

    // --- personal loadout (player self-service) ---

    /** Null means the player has never touched their loadout - equip-on-respawn leaves their inventory alone. */
    @Nullable
    public PersonalLoadout getPersonalLoadout(UUID player) {
        return personalLoadouts.get(player);
    }

    /**
     * Sets a single slot in the player's own loadout; a null item clears
     * that slot. The caller (the {@code /class assign} command, or an OP
     * force-assign path) is responsible for checking {@link #isWhitelisted}
     * and {@link #isLocked} before calling this - this method itself
     * doesn't re-validate, so it stays usable for the OP override path
     * (which must be able to bypass both).
     */
    public void setSlot(MinecraftServer server, ServerPlayer player, LoadoutSlot slot, @Nullable ResourceLocation item) {
        PersonalLoadout current = personalLoadouts.getOrDefault(player.getUUID(), PersonalLoadout.EMPTY);
        personalLoadouts.put(player.getUUID(), current.withSlot(slot, item));
        setDirty();
        sendTo(server, player);
    }

    /** Copies a preset's ten items into the player's own loadout as a starting point. Returns false if the preset doesn't exist. Doesn't respect locked slots - see {@link #applyPresetSelfService} for the self-service path that does. */
    public boolean applyPreset(MinecraftServer server, ServerPlayer player, UUID classId) {
        ClassDefinition def = classes.get(classId);
        if (def == null) {
            return false;
        }
        personalLoadouts.put(player.getUUID(), PersonalLoadout.fromClass(def));
        setDirty();
        sendTo(server, player);
        return true;
    }

    /** Same as {@link #applyPreset}, but any slot the player has locked keeps its current (OP-forced) value instead of taking the preset's - see {@link #isLocked}. Used by the self-service {@code /class select}. */
    public boolean applyPresetSelfService(MinecraftServer server, ServerPlayer player, UUID classId, boolean ammoBox) {
        ClassDefinition def = classes.get(classId);
        if (def == null) {
            return false;
        }
        applySelfService(server, player, def, ammoBox);
        return true;
    }

    private void applySelfService(MinecraftServer server, ServerPlayer player, ClassDefinition def, boolean ammoBox) {
        PersonalLoadout current = personalLoadouts.getOrDefault(player.getUUID(), PersonalLoadout.EMPTY);
        personalLoadouts.put(player.getUUID(), keepLockedSlots(player.getUUID(), current, PersonalLoadout.fromClass(def), ammoBox));
        setDirty();
        sendTo(server, player);
    }

    // --- personal presets (player self-service, capped, private to their own owner) ---

    public static final int MAX_PERSONAL_PRESETS = 2;

    public List<ClassDefinition> getPersonalPresets(UUID player) {
        return personalPresets.getOrDefault(player, List.of());
    }

    /** Snapshots the player's current personal loadout as a new named preset. False (no-op) if they're already at {@link #MAX_PERSONAL_PRESETS}. */
    public boolean savePersonalPreset(MinecraftServer server, ServerPlayer player, String name) {
        List<ClassDefinition> existing = personalPresets.computeIfAbsent(player.getUUID(), p -> new ArrayList<>());
        if (existing.size() >= MAX_PERSONAL_PRESETS) {
            return false;
        }
        PersonalLoadout loadout = personalLoadouts.getOrDefault(player.getUUID(), PersonalLoadout.EMPTY);
        ClassDefinition def = new ClassDefinition(UUID.randomUUID(), name, null,
                loadout.main(), loadout.sidearm(), loadout.throwable(), loadout.gadget(), loadout.gadget2(), loadout.melee(),
                loadout.helmet(), loadout.chestplate(), loadout.leggings(), loadout.boots());
        existing.add(def);
        setDirty();
        sendTo(server, player);
        return true;
    }

    public boolean deletePersonalPreset(MinecraftServer server, ServerPlayer player, UUID id) {
        List<ClassDefinition> existing = personalPresets.get(player.getUUID());
        boolean removed = existing != null && existing.removeIf(d -> d.id().equals(id));
        if (removed) {
            setDirty();
            sendTo(server, player);
        }
        return removed;
    }

    /** Same locked-slot handling as {@link #applyPresetSelfService}, but looking the id up in the player's own {@link #personalPresets} instead of the OP-managed {@link #classes} - a player can only ever select their own. */
    public boolean selectPersonalPreset(MinecraftServer server, ServerPlayer player, UUID id, boolean ammoBox) {
        ClassDefinition def = getPersonalPresets(player.getUUID()).stream()
                .filter(d -> d.id().equals(id)).findFirst().orElse(null);
        if (def == null) {
            return false;
        }
        applySelfService(server, player, def, ammoBox);
        return true;
    }

    public static final int MAX_SHARED_PRESETS = 2;

    public enum ReceiveResult { OK, NOT_FOUND, FULL }

    /**
     * Pull-based sharing: {@code presetId} is any player's personal preset id (shown to its owner
     * as a copyable "code" in {@code LoadoutScreen} - see {@code classloadout.gui.mypreset_code}),
     * handed out out-of-band (chat, Discord, whatever). Anyone who has the code can redeem it here
     * into their own {@link #sharedPresets} inbox (fresh id, same name/slots, capped at
     * {@link #MAX_SHARED_PRESETS}) - the original owner's copy is untouched, and doesn't need to
     * be online or even be told who redeemed it. See {@link #selectSharedPreset} to apply a
     * received copy, or the regular {@code /class mypreset save} to keep it permanently afterward.
     */
    public ReceiveResult receiveSharedPreset(MinecraftServer server, ServerPlayer player, UUID presetId) {
        ClassDefinition source = null;
        for (List<ClassDefinition> owned : personalPresets.values()) {
            for (ClassDefinition def : owned) {
                if (def.id().equals(presetId)) {
                    source = def;
                    break;
                }
            }
            if (source != null) {
                break;
            }
        }
        if (source == null) {
            return ReceiveResult.NOT_FOUND;
        }
        List<ClassDefinition> inbox = sharedPresets.computeIfAbsent(player.getUUID(), p -> new ArrayList<>());
        if (inbox.size() >= MAX_SHARED_PRESETS) {
            return ReceiveResult.FULL;
        }
        ClassDefinition copy = new ClassDefinition(UUID.randomUUID(), source.name(), source.icon(),
                source.main(), source.sidearm(), source.throwable(), source.gadget(), source.gadget2(), source.melee(),
                source.helmet(), source.chestplate(), source.leggings(), source.boots());
        inbox.add(copy);
        setDirty();
        sendTo(server, player);
        return ReceiveResult.OK;
    }

    public List<ClassDefinition> getSharedPresets(UUID player) {
        return sharedPresets.getOrDefault(player, List.of());
    }

    /** Same locked-slot handling as {@link #applyPresetSelfService}. False (no-op) if the player has no received preset with that id. */
    public boolean selectSharedPreset(MinecraftServer server, ServerPlayer player, UUID id, boolean ammoBox) {
        ClassDefinition def = getSharedPresets(player.getUUID()).stream()
                .filter(d -> d.id().equals(id)).findFirst().orElse(null);
        if (def == null) {
            return false;
        }
        applySelfService(server, player, def, ammoBox);
        return true;
    }

    public boolean clearSharedPreset(MinecraftServer server, ServerPlayer player, UUID id) {
        List<ClassDefinition> inbox = sharedPresets.get(player.getUUID());
        boolean removed = inbox != null && inbox.removeIf(d -> d.id().equals(id));
        if (removed) {
            setDirty();
            sendTo(server, player);
        }
        return removed;
    }

    /** Resets the player back to "never touched their loadout" (equip-on-respawn stops overwriting their hotbar). Doesn't respect locked slots - see {@link #clearPersonalLoadoutSelfService} for the self-service path that does. */
    public void clearPersonalLoadout(MinecraftServer server, ServerPlayer player) {
        if (personalLoadouts.remove(player.getUUID()) != null) {
            setDirty();
        }
        sendTo(server, player);
    }

    /** Same as {@link #clearPersonalLoadout}, but any slot the player has locked keeps its current (OP-forced) value instead of being wiped - see {@link #isLocked}. Used by the self-service {@code /class clear}. */
    public void clearPersonalLoadoutSelfService(MinecraftServer server, ServerPlayer player, boolean ammoBox) {
        PersonalLoadout current = personalLoadouts.getOrDefault(player.getUUID(), PersonalLoadout.EMPTY);
        if (keptSlots(player.getUUID(), current, ammoBox).isEmpty()) {
            clearPersonalLoadout(server, player);
            return;
        }
        PersonalLoadout cleared = keepLockedSlots(player.getUUID(), current, PersonalLoadout.EMPTY, ammoBox);
        personalLoadouts.put(player.getUUID(), cleared);
        setDirty();
        sendTo(server, player);
    }

    /** Overwrites every locked slot in {@code incoming} with that slot's value from {@code current}, leaving unlocked slots as {@code incoming} set them. */
    private PersonalLoadout keepLockedSlots(UUID playerId, PersonalLoadout current, PersonalLoadout incoming, boolean ammoBox) {
        PersonalLoadout result = incoming;
        for (LoadoutSlot slot : keptSlots(playerId, current, ammoBox)) {
            result = result.withSlot(slot, current.get(slot));
        }
        return result;
    }

    /** Locked slots, plus (when {@code ammoBox}) every slot of {@code current} that holds the placeable ammo box. */
    private Set<LoadoutSlot> keptSlots(UUID playerId, PersonalLoadout current, boolean ammoBox) {
        Set<LoadoutSlot> kept = new java.util.HashSet<>(getLockedSlots(playerId));
        if (ammoBox) {
            kept.addAll(ammoBoxSlots(current));
        }
        return kept;
    }

    /** Slots of {@code loadout} whose stored id is the placeable ammo box. */
    public Set<LoadoutSlot> ammoBoxSlots(PersonalLoadout loadout) {
        Set<LoadoutSlot> r = new java.util.HashSet<>();
        for (LoadoutSlot slot : LoadoutSlot.values()) {
            if (uk.iwaservice.classloadout.ItemResolver.isAmmoBox(loadout.get(slot), itemVariants)) {
                r.add(slot);
            }
        }
        return r;
    }

    // --- per-slot locks (OP-forced slots the player can't self-service-change) ---

    public boolean isLocked(UUID playerId, LoadoutSlot slot) {
        Set<LoadoutSlot> locked = lockedSlots.get(playerId);
        return locked != null && locked.contains(slot);
    }

    /** Never null - a player with nothing locked returns an empty set. */
    public Set<LoadoutSlot> getLockedSlots(UUID playerId) {
        return lockedSlots.getOrDefault(playerId, Set.of());
    }

    public void lockSlot(UUID playerId, LoadoutSlot slot) {
        if (lockedSlots.computeIfAbsent(playerId, id -> EnumSet.noneOf(LoadoutSlot.class)).add(slot)) {
            setDirty();
        }
    }

    /** No-op if the slot wasn't locked. Called automatically when an OP force-assigns {@code minecraft:air} to an already-locked slot - see {@code ClassCommand}. */
    public void unlockSlot(UUID playerId, LoadoutSlot slot) {
        Set<LoadoutSlot> locked = lockedSlots.get(playerId);
        if (locked != null && locked.remove(slot)) {
            setDirty();
            if (locked.isEmpty()) {
                lockedSlots.remove(playerId);
            }
        }
    }

    // --- team kits (OP-curated per-scoreboard-team force-assigns, see TeamKits) ---

    /** What a slot looked like before a team kit overrode it: the player's own chosen item (null = unset) and whether it was already locked (e.g. by a manual force assign). */
    public record PreviousSlot(@Nullable ResourceLocation item, boolean wasLocked) {}

    /** {@code hadLoadout}: whether the player had a personal loadout of their own before the kit applied. */
    public record AppliedTeamKit(String team, Map<LoadoutSlot, PreviousSlot> previous, boolean hadLoadout) {}

    public Map<String, Map<LoadoutSlot, ResourceLocation>> getTeamKits() {
        return teamKits;
    }

    /** Never null - a team with no kit returns an empty map. */
    public Map<LoadoutSlot, ResourceLocation> getTeamKit(String team) {
        return teamKits.getOrDefault(team, Map.of());
    }

    /** A null item removes the slot from the team's kit (and the whole entry once empty). Members are not re-synced here - see {@code TeamKits#resync}. */
    public void setTeamKitSlot(String team, LoadoutSlot slot, @Nullable ResourceLocation item) {
        if (item == null) {
            Map<LoadoutSlot, ResourceLocation> kit = teamKits.get(team);
            if (kit != null && kit.remove(slot) != null && kit.isEmpty()) {
                teamKits.remove(team);
            }
        } else {
            teamKits.computeIfAbsent(team, t -> new EnumMap<>(LoadoutSlot.class)).put(slot, item);
        }
        setDirty();
    }

    /** True if the team had a kit. */
    public boolean clearTeamKit(String team) {
        boolean removed = teamKits.remove(team) != null;
        if (removed) {
            setDirty();
        }
        return removed;
    }

    /** Null if no team kit is currently applied to the player. */
    @Nullable
    public String getAppliedTeamKitTeam(UUID playerId) {
        AppliedTeamKit applied = appliedTeamKits.get(playerId);
        return applied == null ? null : applied.team();
    }

    /**
     * The shared core of {@code /class force assign}: a non-null item locks the slot, null unlocks
     * it, then the slot is set. Does not equip or notify - callers do that once after all their slots.
     */
    public void forceSlot(MinecraftServer server, ServerPlayer player, LoadoutSlot slot, @Nullable ResourceLocation item) {
        // Lock/unlock before setSlot, not after - setSlot's own sync push (see sendTo)
        // needs the updated lock state to already be in place to reach the client in the same packet.
        if (item != null) {
            lockSlot(player.getUUID(), slot);
        } else {
            unlockSlot(player.getUUID(), slot);
        }
        setSlot(server, player, slot, item);
    }

    /**
     * Records the player's current item/lock state for each slot of {@code team}'s kit, then
     * force-slots the kit over them. Caller must have reverted any earlier kit first.
     */
    public void applyTeamKit(MinecraftServer server, ServerPlayer player, String team) {
        UUID id = player.getUUID();
        PersonalLoadout current = personalLoadouts.getOrDefault(id, PersonalLoadout.EMPTY);
        Map<LoadoutSlot, ResourceLocation> kit = getTeamKit(team);
        Map<LoadoutSlot, PreviousSlot> previous = new EnumMap<>(LoadoutSlot.class);
        for (LoadoutSlot slot : kit.keySet()) {
            previous.put(slot, new PreviousSlot(current.get(slot), isLocked(id, slot)));
        }
        appliedTeamKits.put(id, new AppliedTeamKit(team, previous, personalLoadouts.containsKey(id)));
        setDirty();
        for (Map.Entry<LoadoutSlot, ResourceLocation> e : kit.entrySet()) {
            forceSlot(server, player, e.getKey(), e.getValue());
        }
    }

    /**
     * Restores each overridden slot's previous item and lock state; no-op (null) if no kit is
     * applied. Doesn't equip. A player who had no loadout of their own before the kit, and still
     * has nothing else set, gets the kit-created loadout removed again, so respawns keep leaving
     * them alone. Returns the reverted record.
     */
    @Nullable
    public AppliedTeamKit revertTeamKit(MinecraftServer server, ServerPlayer player) {
        AppliedTeamKit applied = appliedTeamKits.remove(player.getUUID());
        if (applied == null) {
            return null;
        }
        setDirty();
        for (Map.Entry<LoadoutSlot, PreviousSlot> e : applied.previous().entrySet()) {
            PreviousSlot prev = e.getValue();
            if (prev.wasLocked()) {
                lockSlot(player.getUUID(), e.getKey());
            } else {
                unlockSlot(player.getUUID(), e.getKey());
            }
            setSlot(server, player, e.getKey(), prev.item());
        }
        if (!applied.hadLoadout() && PersonalLoadout.EMPTY.equals(personalLoadouts.get(player.getUUID()))) {
            clearPersonalLoadout(server, player);
        }
        return applied;
    }

    /**
     * A manual forceassign aimed at a slot the player's team kit currently owns doesn't win while
     * they stay on the team: it is stored as the slot's "previous" state instead (item, locked iff
     * non-null) and takes effect when they leave. Returns true if it was deferred that way.
     */
    public boolean deferToTeamKit(UUID playerId, LoadoutSlot slot, @Nullable ResourceLocation item) {
        AppliedTeamKit applied = appliedTeamKits.get(playerId);
        if (applied == null || !applied.previous().containsKey(slot)) {
            return false;
        }
        applied.previous().put(slot, new PreviousSlot(item, item != null));
        setDirty();
        return true;
    }

    // --- sync ---

    private void broadcastAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendTo(server, player);
        }
    }

    public void sendTo(MinecraftServer server, ServerPlayer player) {
        List<LoadoutSyncPacket.Entry> entries = new ArrayList<>(classes.size());
        for (ClassDefinition def : classes.values()) {
            entries.add(LoadoutSyncPacket.Entry.of(def));
        }
        List<LoadoutSyncPacket.Entry> personalPresetEntries = new ArrayList<>();
        for (ClassDefinition def : getPersonalPresets(player.getUUID())) {
            personalPresetEntries.add(LoadoutSyncPacket.Entry.of(def));
        }
        List<LoadoutSyncPacket.Entry> sharedPresetEntries = new ArrayList<>();
        for (ClassDefinition def : getSharedPresets(player.getUUID())) {
            sharedPresetEntries.add(LoadoutSyncPacket.Entry.of(def));
        }
        PersonalLoadout personal = personalLoadouts.getOrDefault(player.getUUID(), PersonalLoadout.EMPTY);

        Map<LoadoutSlot, List<ResourceLocation>> whitelistsBySlot = new EnumMap<>(LoadoutSlot.class);
        for (LoadoutSlot slot : LoadoutSlot.values()) {
            whitelistsBySlot.put(slot, new ArrayList<>(getWhitelist(slot)));
        }

        List<LoadoutSyncPacket.AmmoGrantEntry> ammoGrantEntries = new ArrayList<>();
        for (Map.Entry<LoadoutSlot, Map<ResourceLocation, Map<ResourceLocation, Integer>>> bySlot : ammoGrants.entrySet()) {
            for (Map.Entry<ResourceLocation, Map<ResourceLocation, Integer>> byItem : bySlot.getValue().entrySet()) {
                for (Map.Entry<ResourceLocation, Integer> e : byItem.getValue().entrySet()) {
                    ammoGrantEntries.add(new LoadoutSyncPacket.AmmoGrantEntry(
                            bySlot.getKey(), byItem.getKey(), e.getKey(), e.getValue()));
                }
            }
        }

        List<LoadoutSyncPacket.VariantEntry> variantEntries = new ArrayList<>(itemVariants.size());
        for (Map.Entry<ResourceLocation, CompoundTag> e : itemVariants.entrySet()) {
            variantEntries.add(new LoadoutSyncPacket.VariantEntry(e.getKey(), e.getValue(),
                    variantRegisteredAt.getOrDefault(e.getKey(), 0L), variantFolders.getOrDefault(e.getKey(), "")));
        }

        List<LoadoutSyncPacket.SpawnKitEntry> spawnKitEntries = new ArrayList<>(spawnKit.size());
        for (Map.Entry<ResourceLocation, Integer> e : spawnKit.entrySet()) {
            spawnKitEntries.add(new LoadoutSyncPacket.SpawnKitEntry(e.getKey(), e.getValue()));
        }

        List<LoadoutSyncPacket.PriceEntry> priceEntries = new ArrayList<>(itemPrices.size());
        for (Map.Entry<ResourceLocation, Integer> e : itemPrices.entrySet()) {
            priceEntries.add(new LoadoutSyncPacket.PriceEntry(e.getKey(), e.getValue()));
        }
        Set<ResourceLocation> purchased = purchasedItems.getOrDefault(player.getUUID(), Set.of());

        NetworkHandler.sendLoadoutSync(player, new LoadoutSyncPacket(entries,
                LoadoutSyncPacket.PersonalData.of(personal), LoadoutSyncPacket.Whitelists.of(whitelistsBySlot),
                ammoGrantEntries, variantEntries, new ArrayList<>(protectedItems), spawnKitEntries,
                new ArrayList<>(hammerBlocks), new ArrayList<>(getLockedSlots(player.getUUID())), whitelistEnabled,
                priceEntries, getPoints(player.getUUID()), new ArrayList<>(purchased), new ArrayList<>(bannedItems),
                personalPresetEntries, sharedPresetEntries));
    }

    // --- persistence ---

    public static LoadoutManager load(CompoundTag tag, HolderLookup.Provider registries) {
        LoadoutManager manager = new LoadoutManager();
        ListTag classList = tag.getList("Classes", Tag.TAG_COMPOUND);
        for (int i = 0; i < classList.size(); i++) {
            ClassDefinition def = ClassDefinition.load(classList.getCompound(i));
            manager.classes.put(def.id(), def);
        }
        ListTag personalList = tag.getList("PersonalLoadouts", Tag.TAG_COMPOUND);
        for (int i = 0; i < personalList.size(); i++) {
            CompoundTag p = personalList.getCompound(i);
            manager.personalLoadouts.put(p.getUUID("Player"), PersonalLoadout.load(p.getCompound("Loadout")));
        }
        ListTag personalPresetOwners = tag.getList("PersonalPresets", Tag.TAG_COMPOUND);
        for (int i = 0; i < personalPresetOwners.size(); i++) {
            CompoundTag owner = personalPresetOwners.getCompound(i);
            List<ClassDefinition> defs = new ArrayList<>();
            ListTag presetList = owner.getList("Presets", Tag.TAG_COMPOUND);
            for (int j = 0; j < presetList.size(); j++) {
                defs.add(ClassDefinition.load(presetList.getCompound(j)));
            }
            manager.personalPresets.put(owner.getUUID("Player"), defs);
        }
        ListTag sharedPresetOwners = tag.getList("SharedPresets", Tag.TAG_COMPOUND);
        for (int i = 0; i < sharedPresetOwners.size(); i++) {
            CompoundTag owner = sharedPresetOwners.getCompound(i);
            List<ClassDefinition> defs = new ArrayList<>();
            ListTag presetList = owner.getList("Presets", Tag.TAG_COMPOUND);
            for (int j = 0; j < presetList.size(); j++) {
                defs.add(ClassDefinition.load(presetList.getCompound(j)));
            }
            manager.sharedPresets.put(owner.getUUID("Player"), defs);
        }
        ListTag lockedSlotList = tag.getList("LockedSlots", Tag.TAG_COMPOUND);
        for (int i = 0; i < lockedSlotList.size(); i++) {
            CompoundTag l = lockedSlotList.getCompound(i);
            UUID playerId = l.getUUID("Player");
            Set<LoadoutSlot> slots = EnumSet.noneOf(LoadoutSlot.class);
            ListTag slotList = l.getList("Slots", Tag.TAG_STRING);
            for (Tag t : slotList) {
                LoadoutSlot slot = LoadoutSlot.byKey(t.getAsString());
                if (slot != null) {
                    slots.add(slot);
                }
            }
            if (!slots.isEmpty()) {
                manager.lockedSlots.put(playerId, slots);
            }
        }
        ListTag teamKitList = tag.getList("TeamKits", Tag.TAG_COMPOUND);
        for (int i = 0; i < teamKitList.size(); i++) {
            CompoundTag k = teamKitList.getCompound(i);
            Map<LoadoutSlot, ResourceLocation> kit = new EnumMap<>(LoadoutSlot.class);
            ListTag kitSlots = k.getList("Slots", Tag.TAG_COMPOUND);
            for (int j = 0; j < kitSlots.size(); j++) {
                CompoundTag s = kitSlots.getCompound(j);
                LoadoutSlot slot = LoadoutSlot.byKey(s.getString("Slot"));
                if (slot != null) {
                    kit.put(slot, ResourceLocation.parse(s.getString("Item")));
                }
            }
            if (!kit.isEmpty()) {
                manager.teamKits.put(k.getString("Team"), kit);
            }
        }
        ListTag appliedList = tag.getList("AppliedTeamKits", Tag.TAG_COMPOUND);
        for (int i = 0; i < appliedList.size(); i++) {
            CompoundTag a = appliedList.getCompound(i);
            Map<LoadoutSlot, PreviousSlot> previous = new EnumMap<>(LoadoutSlot.class);
            ListTag prevSlots = a.getList("Slots", Tag.TAG_COMPOUND);
            for (int j = 0; j < prevSlots.size(); j++) {
                CompoundTag s = prevSlots.getCompound(j);
                LoadoutSlot slot = LoadoutSlot.byKey(s.getString("Slot"));
                if (slot != null) {
                    previous.put(slot, new PreviousSlot(
                            s.contains("Item") ? ResourceLocation.parse(s.getString("Item")) : null, s.getBoolean("Locked")));
                }
            }
            manager.appliedTeamKits.put(a.getUUID("Player"), new AppliedTeamKit(a.getString("Team"), previous,
                    !a.contains("HadLoadout") || a.getBoolean("HadLoadout")));
        }
        ListTag whitelistList = tag.getList("Whitelists", Tag.TAG_COMPOUND);
        for (int i = 0; i < whitelistList.size(); i++) {
            CompoundTag w = whitelistList.getCompound(i);
            LoadoutSlot slot = LoadoutSlot.byKey(w.getString("Slot"));
            if (slot == null) {
                continue;
            }
            Set<ResourceLocation> items = new LinkedHashSet<>();
            ListTag itemList = w.getList("Items", Tag.TAG_STRING);
            for (Tag t : itemList) {
                items.add(ResourceLocation.parse(t.getAsString()));
            }
            manager.whitelists.put(slot, items);
        }
        ListTag ammoGrantList = tag.getList("AmmoGrants", Tag.TAG_COMPOUND);
        for (int i = 0; i < ammoGrantList.size(); i++) {
            CompoundTag g = ammoGrantList.getCompound(i);
            LoadoutSlot slot = LoadoutSlot.byKey(g.getString("Slot"));
            if (slot == null) {
                continue;
            }
            ResourceLocation item = ResourceLocation.parse(g.getString("Item"));
            ResourceLocation ammoItem = ResourceLocation.parse(g.getString("AmmoItem"));
            int count = g.getInt("Count");
            manager.ammoGrants.computeIfAbsent(slot, s -> new LinkedHashMap<>())
                    .computeIfAbsent(item, key -> new LinkedHashMap<>())
                    .put(ammoItem, count);
        }
        ListTag variantList = tag.getList("ItemVariants", Tag.TAG_COMPOUND);
        for (int i = 0; i < variantList.size(); i++) {
            CompoundTag v = variantList.getCompound(i);
            ResourceLocation id = ResourceLocation.parse(v.getString("Id"));
            manager.itemVariants.put(id, v.getCompound("Stack"));
            manager.variantRegisteredAt.put(id, v.getLong("RegisteredAt"));
            if (v.contains("Folder") && !v.getString("Folder").isBlank()) {
                manager.variantFolders.put(id, v.getString("Folder"));
            }
        }
        ListTag protectedList = tag.getList("ProtectedItems", Tag.TAG_STRING);
        for (Tag t : protectedList) {
            manager.protectedItems.add(ResourceLocation.parse(t.getAsString()));
        }
        ListTag bannedList = tag.getList("BannedItems", Tag.TAG_STRING);
        for (Tag t : bannedList) {
            manager.bannedItems.add(ResourceLocation.parse(t.getAsString()));
        }
        ListTag spawnKitList = tag.getList("SpawnKit", Tag.TAG_COMPOUND);
        for (int i = 0; i < spawnKitList.size(); i++) {
            CompoundTag s = spawnKitList.getCompound(i);
            manager.spawnKit.put(ResourceLocation.parse(s.getString("Item")), s.getInt("Count"));
        }
        ListTag hammerBlockList = tag.getList("HammerBlocks", Tag.TAG_STRING);
        for (Tag t : hammerBlockList) {
            manager.hammerBlocks.add(ResourceLocation.parse(t.getAsString()));
        }
        ListTag guardSpawnerList = tag.getList("GuardSpawners", Tag.TAG_COMPOUND);
        for (int i = 0; i < guardSpawnerList.size(); i++) {
            CompoundTag g = guardSpawnerList.getCompound(i);
            ResourceKey<Level> dim = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(g.getString("Dim")));
            GlobalPos pos = GlobalPos.of(dim, BlockPos.of(g.getLong("Pos")));
            manager.guardSpawnerEntity.put(pos, ResourceLocation.parse(g.getString("Entity")));
            manager.guardSpawnerDelaySeconds.put(pos, g.getInt("Delay"));
            List<ResourceLocation> items = new ArrayList<>();
            ListTag itemsList = g.getList("Items", Tag.TAG_STRING);
            for (Tag t : itemsList) {
                items.add(ResourceLocation.parse(t.getAsString()));
            }
            manager.guardSpawnerItems.put(pos, items);
            if (g.hasUUID("Guard")) {
                manager.guardSpawnerGuard.put(pos, g.getUUID("Guard"));
            }
        }
        manager.guardSpawningPaused = tag.getBoolean("GuardSpawningPaused");
        manager.whitelistEnabled = !tag.contains("WhitelistEnabled") || tag.getBoolean("WhitelistEnabled");
        manager.loadoutsEnabled = !tag.contains("LoadoutsEnabled") || tag.getBoolean("LoadoutsEnabled");
        ListTag pointsList = tag.getList("Points", Tag.TAG_COMPOUND);
        for (int i = 0; i < pointsList.size(); i++) {
            CompoundTag p = pointsList.getCompound(i);
            manager.points.put(p.getUUID("Player"), p.getInt("Amount"));
        }
        ListTag priceList = tag.getList("ItemPrices", Tag.TAG_COMPOUND);
        for (int i = 0; i < priceList.size(); i++) {
            CompoundTag p = priceList.getCompound(i);
            manager.itemPrices.put(ResourceLocation.parse(p.getString("Item")), p.getInt("Cost"));
        }
        ListTag purchasedList = tag.getList("PurchasedItems", Tag.TAG_COMPOUND);
        for (int i = 0; i < purchasedList.size(); i++) {
            CompoundTag p = purchasedList.getCompound(i);
            Set<ResourceLocation> items = new LinkedHashSet<>();
            ListTag itemList = p.getList("Items", Tag.TAG_STRING);
            for (Tag t : itemList) {
                items.add(ResourceLocation.parse(t.getAsString()));
            }
            manager.purchasedItems.put(p.getUUID("Player"), items);
        }
        ListTag templateList = tag.getList("GuardSpawnerTemplates", Tag.TAG_COMPOUND);
        for (int i = 0; i < templateList.size(); i++) {
            GuardSpawnerTemplate t = GuardSpawnerTemplate.load(templateList.getCompound(i));
            manager.guardSpawnerTemplates.put(t.id(), t);
        }
        return manager;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag classList = new ListTag();
        for (ClassDefinition def : classes.values()) {
            classList.add(def.save());
        }
        tag.put("Classes", classList);

        ListTag personalList = new ListTag();
        for (Map.Entry<UUID, PersonalLoadout> e : personalLoadouts.entrySet()) {
            CompoundTag p = new CompoundTag();
            p.putUUID("Player", e.getKey());
            p.put("Loadout", e.getValue().save());
            personalList.add(p);
        }
        tag.put("PersonalLoadouts", personalList);

        ListTag personalPresetOwners = new ListTag();
        for (Map.Entry<UUID, List<ClassDefinition>> e : personalPresets.entrySet()) {
            if (e.getValue().isEmpty()) {
                continue;
            }
            CompoundTag owner = new CompoundTag();
            owner.putUUID("Player", e.getKey());
            ListTag presetList = new ListTag();
            for (ClassDefinition def : e.getValue()) {
                presetList.add(def.save());
            }
            owner.put("Presets", presetList);
            personalPresetOwners.add(owner);
        }
        tag.put("PersonalPresets", personalPresetOwners);

        ListTag sharedPresetOwners = new ListTag();
        for (Map.Entry<UUID, List<ClassDefinition>> e : sharedPresets.entrySet()) {
            if (e.getValue().isEmpty()) {
                continue;
            }
            CompoundTag owner = new CompoundTag();
            owner.putUUID("Player", e.getKey());
            ListTag presetList = new ListTag();
            for (ClassDefinition def : e.getValue()) {
                presetList.add(def.save());
            }
            owner.put("Presets", presetList);
            sharedPresetOwners.add(owner);
        }
        tag.put("SharedPresets", sharedPresetOwners);

        ListTag lockedSlotList = new ListTag();
        for (Map.Entry<UUID, Set<LoadoutSlot>> e : lockedSlots.entrySet()) {
            CompoundTag l = new CompoundTag();
            l.putUUID("Player", e.getKey());
            ListTag slotList = new ListTag();
            for (LoadoutSlot slot : e.getValue()) {
                slotList.add(net.minecraft.nbt.StringTag.valueOf(slot.key()));
            }
            l.put("Slots", slotList);
            lockedSlotList.add(l);
        }
        tag.put("LockedSlots", lockedSlotList);

        ListTag teamKitList = new ListTag();
        for (Map.Entry<String, Map<LoadoutSlot, ResourceLocation>> e : teamKits.entrySet()) {
            CompoundTag k = new CompoundTag();
            k.putString("Team", e.getKey());
            ListTag kitSlots = new ListTag();
            for (Map.Entry<LoadoutSlot, ResourceLocation> s : e.getValue().entrySet()) {
                CompoundTag st = new CompoundTag();
                st.putString("Slot", s.getKey().key());
                st.putString("Item", s.getValue().toString());
                kitSlots.add(st);
            }
            k.put("Slots", kitSlots);
            teamKitList.add(k);
        }
        tag.put("TeamKits", teamKitList);

        ListTag appliedList = new ListTag();
        for (Map.Entry<UUID, AppliedTeamKit> e : appliedTeamKits.entrySet()) {
            CompoundTag a = new CompoundTag();
            a.putUUID("Player", e.getKey());
            a.putString("Team", e.getValue().team());
            ListTag prevSlots = new ListTag();
            for (Map.Entry<LoadoutSlot, PreviousSlot> s : e.getValue().previous().entrySet()) {
                CompoundTag st = new CompoundTag();
                st.putString("Slot", s.getKey().key());
                if (s.getValue().item() != null) {
                    st.putString("Item", s.getValue().item().toString());
                }
                st.putBoolean("Locked", s.getValue().wasLocked());
                prevSlots.add(st);
            }
            a.put("Slots", prevSlots);
            a.putBoolean("HadLoadout", e.getValue().hadLoadout());
            appliedList.add(a);
        }
        tag.put("AppliedTeamKits", appliedList);

        ListTag whitelistList = new ListTag();
        for (Map.Entry<LoadoutSlot, Set<ResourceLocation>> e : whitelists.entrySet()) {
            CompoundTag w = new CompoundTag();
            w.putString("Slot", e.getKey().key());
            ListTag itemList = new ListTag();
            for (ResourceLocation loc : e.getValue()) {
                itemList.add(net.minecraft.nbt.StringTag.valueOf(loc.toString()));
            }
            w.put("Items", itemList);
            whitelistList.add(w);
        }
        tag.put("Whitelists", whitelistList);

        ListTag ammoGrantList = new ListTag();
        for (Map.Entry<LoadoutSlot, Map<ResourceLocation, Map<ResourceLocation, Integer>>> bySlot : ammoGrants.entrySet()) {
            for (Map.Entry<ResourceLocation, Map<ResourceLocation, Integer>> byItem : bySlot.getValue().entrySet()) {
                for (Map.Entry<ResourceLocation, Integer> e : byItem.getValue().entrySet()) {
                    CompoundTag g = new CompoundTag();
                    g.putString("Slot", bySlot.getKey().key());
                    g.putString("Item", byItem.getKey().toString());
                    g.putString("AmmoItem", e.getKey().toString());
                    g.putInt("Count", e.getValue());
                    ammoGrantList.add(g);
                }
            }
        }
        tag.put("AmmoGrants", ammoGrantList);

        ListTag variantList = new ListTag();
        for (Map.Entry<ResourceLocation, CompoundTag> e : itemVariants.entrySet()) {
            CompoundTag v = new CompoundTag();
            v.putString("Id", e.getKey().toString());
            v.put("Stack", e.getValue());
            v.putLong("RegisteredAt", variantRegisteredAt.getOrDefault(e.getKey(), 0L));
            String folder = variantFolders.get(e.getKey());
            if (folder != null) {
                v.putString("Folder", folder);
            }
            variantList.add(v);
        }
        tag.put("ItemVariants", variantList);

        ListTag protectedList = new ListTag();
        for (ResourceLocation loc : protectedItems) {
            protectedList.add(net.minecraft.nbt.StringTag.valueOf(loc.toString()));
        }
        tag.put("ProtectedItems", protectedList);

        ListTag bannedList = new ListTag();
        for (ResourceLocation loc : bannedItems) {
            bannedList.add(net.minecraft.nbt.StringTag.valueOf(loc.toString()));
        }
        tag.put("BannedItems", bannedList);

        ListTag spawnKitList = new ListTag();
        for (Map.Entry<ResourceLocation, Integer> e : spawnKit.entrySet()) {
            CompoundTag s = new CompoundTag();
            s.putString("Item", e.getKey().toString());
            s.putInt("Count", e.getValue());
            spawnKitList.add(s);
        }
        tag.put("SpawnKit", spawnKitList);

        ListTag hammerBlockList = new ListTag();
        for (ResourceLocation loc : hammerBlocks) {
            hammerBlockList.add(net.minecraft.nbt.StringTag.valueOf(loc.toString()));
        }
        tag.put("HammerBlocks", hammerBlockList);

        ListTag guardSpawnerList = new ListTag();
        for (Map.Entry<GlobalPos, ResourceLocation> e : guardSpawnerEntity.entrySet()) {
            GlobalPos pos = e.getKey();
            CompoundTag g = new CompoundTag();
            g.putString("Dim", pos.dimension().location().toString());
            g.putLong("Pos", pos.pos().asLong());
            g.putString("Entity", e.getValue().toString());
            g.putInt("Delay", guardSpawnerDelaySeconds.getOrDefault(pos, 60));
            ListTag itemsList = new ListTag();
            for (ResourceLocation item : guardSpawnerItems.getOrDefault(pos, List.of())) {
                itemsList.add(net.minecraft.nbt.StringTag.valueOf(item.toString()));
            }
            g.put("Items", itemsList);
            UUID guard = guardSpawnerGuard.get(pos);
            if (guard != null) {
                g.putUUID("Guard", guard);
            }
            guardSpawnerList.add(g);
        }
        tag.put("GuardSpawners", guardSpawnerList);
        tag.putBoolean("GuardSpawningPaused", guardSpawningPaused);
        tag.putBoolean("WhitelistEnabled", whitelistEnabled);
        tag.putBoolean("LoadoutsEnabled", loadoutsEnabled);

        ListTag pointsList = new ListTag();
        for (Map.Entry<UUID, Integer> e : points.entrySet()) {
            CompoundTag p = new CompoundTag();
            p.putUUID("Player", e.getKey());
            p.putInt("Amount", e.getValue());
            pointsList.add(p);
        }
        tag.put("Points", pointsList);

        ListTag priceList = new ListTag();
        for (Map.Entry<ResourceLocation, Integer> e : itemPrices.entrySet()) {
            CompoundTag p = new CompoundTag();
            p.putString("Item", e.getKey().toString());
            p.putInt("Cost", e.getValue());
            priceList.add(p);
        }
        tag.put("ItemPrices", priceList);

        ListTag purchasedList = new ListTag();
        for (Map.Entry<UUID, Set<ResourceLocation>> e : purchasedItems.entrySet()) {
            CompoundTag p = new CompoundTag();
            p.putUUID("Player", e.getKey());
            ListTag itemList = new ListTag();
            for (ResourceLocation item : e.getValue()) {
                itemList.add(net.minecraft.nbt.StringTag.valueOf(item.toString()));
            }
            p.put("Items", itemList);
            purchasedList.add(p);
        }
        tag.put("PurchasedItems", purchasedList);

        ListTag templateList = new ListTag();
        for (GuardSpawnerTemplate t : guardSpawnerTemplates.values()) {
            templateList.add(t.save());
        }
        tag.put("GuardSpawnerTemplates", templateList);

        return tag;
    }
}
