package uk.iwaservice.classloadout.compat;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sole gateway into the TACZ (gun mod) integration. The guard classes under
 * {@code compat.tacz} reference TACZ API types and are only classloaded
 * behind the {@code isLoaded} check below, so the mod works unchanged when
 * TACZ is not installed.
 *
 * <p>TACZ doesn't register one Minecraft item per gun - every gun is the
 * same generic item (e.g. {@code tacz:modern_kinetic_gun}) with a
 * {@code GunId} NBT tag selecting which one it actually is, resolved via
 * TACZ's data-driven gun index. {@link #isGunId} / {@link #buildGunStack} /
 * {@link #allGunIds} let the rest of the mod treat a gun id exactly like any
 * other selectable {@link ResourceLocation}. Ammo works the same way (one
 * generic ammo item + an {@code AmmoId} NBT tag) - {@link #isAmmoId} /
 * {@link #buildAmmoStack} / {@link #allAmmoIds} are the ammo equivalents.
 */
public final class TaczCompat {

    public static boolean isLoaded() {
        return ModList.get().isLoaded("tacz");
    }

    /** No-op (and safe to call unconditionally) when TACZ isn't installed. */
    public static void resupply(ServerPlayer player, int amount) {
        if (!isLoaded()) {
            return;
        }
        uk.iwaservice.classloadout.compat.tacz.TaczAmmoResupplier.resupply(player, amount);
    }

    /** True if {@code id} is a registered TACZ gun id (as opposed to a plain item id). */
    public static boolean isGunId(ResourceLocation id) {
        return isLoaded() && uk.iwaservice.classloadout.compat.tacz.TaczGunResolver.isGunId(id);
    }

    /** Builds a fully-configured ItemStack for the given gun id, or null if it isn't a known gun (or TACZ isn't installed). */
    @Nullable
    public static ItemStack buildGunStack(ResourceLocation id) {
        if (!isLoaded() || !uk.iwaservice.classloadout.compat.tacz.TaczGunResolver.isGunId(id)) {
            return null;
        }
        return uk.iwaservice.classloadout.compat.tacz.TaczGunResolver.buildStack(id);
    }

    /** Every registered TACZ gun id; empty if TACZ isn't installed. */
    public static List<ResourceLocation> allGunIds() {
        if (!isLoaded()) {
            return List.of();
        }
        return uk.iwaservice.classloadout.compat.tacz.TaczGunResolver.allGunIds();
    }

    /** True if {@code id} is a registered TACZ ammo id (as opposed to a plain item id). */
    public static boolean isAmmoId(ResourceLocation id) {
        return isLoaded() && uk.iwaservice.classloadout.compat.tacz.TaczAmmoResolver.isAmmoId(id);
    }

    /** Builds a fully-configured ItemStack for the given ammo id, or null if it isn't a known ammo type (or TACZ isn't installed). */
    @Nullable
    public static ItemStack buildAmmoStack(ResourceLocation id) {
        if (!isLoaded() || !uk.iwaservice.classloadout.compat.tacz.TaczAmmoResolver.isAmmoId(id)) {
            return null;
        }
        return uk.iwaservice.classloadout.compat.tacz.TaczAmmoResolver.buildStack(id);
    }

    /** Every registered TACZ ammo id; empty if TACZ isn't installed. */
    public static List<ResourceLocation> allAmmoIds() {
        if (!isLoaded()) {
            return List.of();
        }
        return uk.iwaservice.classloadout.compat.tacz.TaczAmmoResolver.allAmmoIds();
    }

    /** Extra tooltip lines (gun id, ammo, attachments) for a TACZ gun stack; empty if TACZ isn't installed or the stack isn't a gun. */
    public static List<Component> describeGunTooltip(ItemStack stack) {
        if (!isLoaded()) {
            return List.of();
        }
        return uk.iwaservice.classloadout.compat.tacz.TaczGunResolver.describeGunTooltip(stack);
    }

    /** Extra tooltip line (loaded ammo type + count) for a TACZ ammo box stack; empty if TACZ isn't installed or the stack isn't an ammo box. */
    public static List<Component> describeAmmoBoxTooltip(ItemStack stack) {
        if (!isLoaded()) {
            return List.of();
        }
        return uk.iwaservice.classloadout.compat.tacz.TaczAmmoResolver.describeAmmoBoxTooltip(stack);
    }

    /** Extra tooltip line (raw ammo id, a reliable fallback for TACZ's own sometimes-generic display name) for a standalone TACZ ammo stack; empty if TACZ isn't installed or the stack isn't ammo. */
    public static List<Component> describeAmmoTooltip(ItemStack stack) {
        if (!isLoaded()) {
            return List.of();
        }
        return uk.iwaservice.classloadout.compat.tacz.TaczAmmoResolver.describeAmmoTooltip(stack);
    }

    /** The gun or ammo id a stack stands for; null for anything that isn't a TACZ gun or ammo. */
    @Nullable
    public static ResourceLocation idOf(ItemStack stack) {
        return isLoaded() ? uk.iwaservice.classloadout.compat.tacz.TaczGunResolver.idOf(stack) : null;
    }

    // --- attachments (every type is a lower-case TACZ AttachmentType name); all empty/no-op without TACZ ---

    public static List<ResourceLocation> allAttachmentIds() {
        return isLoaded() ? uk.iwaservice.classloadout.compat.tacz.TaczAttachments.allIds() : List.of();
    }

    /** The attachment types a player can change. */
    public static final List<String> ATTACHMENT_TYPES = List.of("scope", "muzzle", "stock", "grip", "laser", "extended_mag");

    /** The type of attachment {@code id} (one of {@link #ATTACHMENT_TYPES}), or null. */
    @Nullable
    public static String attachmentType(ResourceLocation id) {
        return isLoaded() ? uk.iwaservice.classloadout.compat.tacz.TaczAttachments.typeOf(id) : null;
    }

    /** Ids of the attachments on {@code gun}; empty for anything else. */
    public static List<ResourceLocation> installedAttachments(ItemStack gun) {
        return isLoaded() ? uk.iwaservice.classloadout.compat.tacz.TaczAttachments.installed(gun) : List.of();
    }

    @Nullable
    public static ItemStack buildAttachmentStack(ResourceLocation id) {
        return isLoaded() ? uk.iwaservice.classloadout.compat.tacz.TaczAttachments.buildStack(id) : null;
    }

    public static boolean isGun(ItemStack stack) {
        return isLoaded() && uk.iwaservice.classloadout.compat.tacz.TaczAttachments.isGun(stack);
    }

    /** {@code gun} must be a gun. */
    public static Component gunName(ItemStack gun) {
        return isLoaded() ? uk.iwaservice.classloadout.compat.tacz.TaczAttachments.gunName(gun) : gun.getHoverName();
    }

    public static List<String> attachmentTypes(ItemStack gun) {
        return isLoaded() ? uk.iwaservice.classloadout.compat.tacz.TaczAttachments.types(gun) : List.of();
    }

    public static boolean canAttach(ItemStack gun, String type, ResourceLocation id) {
        return isLoaded() && uk.iwaservice.classloadout.compat.tacz.TaczAttachments.canAttach(gun, type, id);
    }

    /** {@code gun} is modified: pass a fresh stack or a copy, never a shared one. */
    public static boolean applyAttachments(ItemStack gun, Map<String, ResourceLocation> chosen, Set<ResourceLocation> allowed) {
        return isLoaded() && uk.iwaservice.classloadout.compat.tacz.TaczAttachments.apply(gun, chosen, allowed);
    }

    /** Only for a gun {@link #applyAttachments} returned true for. */
    public static void lockAttachments(ItemStack gun) {
        uk.iwaservice.classloadout.compat.tacz.TaczAttachments.lock(gun);
    }

    public static void refreshHeldGun(ServerPlayer player) {
        if (isLoaded()) {
            uk.iwaservice.classloadout.compat.tacz.TaczAttachments.refreshHeld(player);
        }
    }

    private TaczCompat() {}
}
