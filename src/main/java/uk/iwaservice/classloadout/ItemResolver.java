package uk.iwaservice.classloadout;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import uk.iwaservice.classloadout.compat.TaczCompat;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Turns a stored slot {@link ResourceLocation} into an actual {@link ItemStack},
 * used everywhere a class/loadout/whitelist entry needs to be rendered or
 * equipped. Most ids are plain registered items - but a handful of weapon
 * mods don't register one item per weapon (or per ammo type), so this is the
 * one place that knows to ask a compat module instead. Currently only TACZ
 * needs this (its guns and ammo are each a single generic item selected by a
 * {@code GunId}/{@code AmmoId} NBT tag, not by registry id - see
 * {@link TaczCompat}); everything else, including SuperbWarfare, uses
 * ordinary registered items and needs no special case.
 */
public final class ItemResolver {

    /** Null if {@code id} can't be resolved on this side (e.g. its mod isn't installed). */
    @Nullable
    public static ItemStack resolve(ResourceLocation id) {
        ItemStack gunStack = TaczCompat.buildGunStack(id);
        if (gunStack != null) {
            return gunStack;
        }
        ItemStack ammoStack = TaczCompat.buildAmmoStack(id);
        if (ammoStack != null) {
            return ammoStack;
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        return item == null || item == Items.AIR ? null : new ItemStack(item);
    }

    /**
     * Same as {@link #resolve(ResourceLocation)}, but first checks {@code variants} - the
     * server's {@code LoadoutManager.getItemVariants()} or the client's
     * {@code LoadoutClientData.getItemVariants()} - for an OP-registered "exact held item"
     * whitelist entry (full item+count+tag, not just a bare item id). {@code variants} may be
     * null or not contain {@code id}, in which case this behaves exactly like the 1-arg overload.
     *
     * <p>{@code saved} is the single {@link CompoundTag} instance stored in {@code variants} for
     * this id, shared by every caller that resolves it. {@code ItemStack.of(CompoundTag)} doesn't
     * deep-copy the tag it's built from, it keeps a reference to it - so without {@link
     * ItemStack#copy()} here, every player issued this item ends up with an {@code ItemStack}
     * whose NBT is literally the same object as everyone else's: TACZ writing a gun's current
     * ammo count on one player's stack mutates that shared tag and instantly changes it for every
     * other player holding "their own" copy too.
     */
    @Nullable
    public static ItemStack resolve(ResourceLocation id, @Nullable Map<ResourceLocation, CompoundTag> variants) {
        CompoundTag saved = variants == null ? null : variants.get(id);
        if (saved == null) {
            return resolve(id);
        }
        ItemStack stack = ItemStack.parseOptional(registryAccess(), saved).copy();
        // The item itself, or the TACZ gun/ammo it stands for, may be gone since it was registered.
        ResourceLocation tacz = TaczCompat.idOf(stack);
        return stack.isEmpty() || tacz != null && !TaczCompat.isGunId(tacz) && !TaczCompat.isAmmoId(tacz) ? null : stack;
    }

    /**
     * Called from both sides: on a dedicated/integrated server (or singleplayer host) the
     * current {@link net.minecraft.server.MinecraftServer} is non-null and authoritative; on a
     * remote-multiplayer client it's null, so this falls back to the client's own level - which
     * is always loaded by the time a loadout/whitelist screen (the only other caller) can render.
     */
    public static HolderLookup.Provider registryAccess() {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            return server.registryAccess();
        }
        return net.minecraft.client.Minecraft.getInstance().level.registryAccess();
    }

    /** True if the saved slot id is the placeable ammo box (directly, or a held-item variant whose stack is one). Usable on both sides. */
    public static boolean isAmmoBox(@Nullable ResourceLocation id, @Nullable Map<ResourceLocation, CompoundTag> variants) {
        if (id == null) {
            return false;
        }
        if (id.equals(ModRegistry.AMMO_PACK_ITEM.getId())) {
            return true;
        }
        ItemStack s = resolve(id, variants);
        return s != null && s.is(ModRegistry.AMMO_PACK_ITEM.get());
    }

    public static boolean isAvailable(ResourceLocation id) {
        return TaczCompat.isGunId(id) || TaczCompat.isAmmoId(id) || BuiltInRegistries.ITEM.containsKey(id);
    }

    /** False once a registered item is gone: its mod or gun pack was removed, or the held-item registration deleted. */
    public static boolean isAvailable(ResourceLocation id, Map<ResourceLocation, CompoundTag> variants) {
        return variants.containsKey(id) ? resolve(id, variants) != null : isAvailable(id);
    }

    /** The id {@link #resolve(ResourceLocation)} would need to build this kind of stack: a TACZ gun/ammo id, else the item's own. */
    public static ResourceLocation idOf(ItemStack stack) {
        ResourceLocation id = TaczCompat.idOf(stack);
        return id != null ? id : BuiltInRegistries.ITEM.getKey(stack.getItem());
    }

    private ItemResolver() {}
}
