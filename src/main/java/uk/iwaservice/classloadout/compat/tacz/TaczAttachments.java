package uk.iwaservice.classloadout.compat.tacz;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AttachmentItemBuilder;
import com.tacz.guns.network.message.ServerMessageRefreshRefitScreen;
import com.tacz.guns.resource.modifier.AttachmentPropertyManager;
import com.tacz.guns.util.AttachmentDataUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Only classloaded by {@link uk.iwaservice.classloadout.compat.TaczCompat} when TACZ is present. Types are lower-case {@link AttachmentType} names. */
public final class TaczAttachments {

    public static List<ResourceLocation> allIds() {
        List<ResourceLocation> ids = new ArrayList<>();
        for (Map.Entry<ResourceLocation, ?> entry : TimelessAPI.getAllCommonAttachmentIndex()) {
            ids.add(entry.getKey());
        }
        ids.sort(null);
        return ids;
    }

    /** By the gun index: on a dedicated server {@code getHoverName()} is only the generic gun item's name. */
    public static Component gunName(ItemStack stack) {
        return TimelessAPI.getCommonGunIndex(IGun.getIGunOrNull(stack).getGunId(stack))
                .<Component>map(index -> Component.translatable(index.getPojo().getName()))
                .orElse(stack.getHoverName());
    }

    @Nullable
    public static ItemStack buildStack(ResourceLocation id) {
        return TimelessAPI.getCommonAttachmentIndex(id).isPresent()
                ? AttachmentItemBuilder.create().setId(id).build() : null;
    }

    @Nullable
    public static String typeOf(ResourceLocation id) {
        ItemStack stack = buildStack(id);
        IAttachment attachment = stack == null ? null : IAttachment.getIAttachmentOrNull(stack);
        return attachment == null ? null : attachment.getType(stack).name().toLowerCase(Locale.ROOT);
    }

    public static List<ResourceLocation> installed(ItemStack stack) {
        List<ResourceLocation> result = new ArrayList<>();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun != null) {
            for (AttachmentType type : AttachmentType.values()) {
                if (type == AttachmentType.NONE) {
                    continue;
                }
                ResourceLocation id = gun.getAttachmentId(stack, type);
                if (!DefaultAssets.isEmptyAttachmentId(id)) {
                    result.add(id);
                }
            }
        }
        return result;
    }

    /** The types this gun lets a player change: supported, not built in, and the gun not attachment-locked. */
    public static List<String> types(ItemStack stack) {
        List<String> result = new ArrayList<>();
        IGun gun = IGun.getIGunOrNull(stack);
        if (gun == null || gun.hasAttachmentLock(stack)) {
            return result;
        }
        for (AttachmentType type : AttachmentType.values()) {
            if (type != AttachmentType.NONE && gun.allowAttachmentType(stack, type)
                    && DefaultAssets.isEmptyAttachmentId(gun.getBuiltInAttachmentId(stack, type))) {
                result.add(type.name().toLowerCase(Locale.ROOT));
            }
        }
        return result;
    }

    public static boolean isGun(ItemStack stack) {
        return IGun.getIGunOrNull(stack) != null;
    }

    /** The attachment stack if {@code id} is of {@code type} and fits this gun, else null. */
    @Nullable
    private static ItemStack fitting(ItemStack gunStack, String type, ResourceLocation id) {
        ItemStack stack = types(gunStack).contains(type) ? buildStack(id) : null;
        if (stack == null) {
            return null;
        }
        IAttachment attachment = IAttachment.getIAttachmentOrNull(stack);
        return attachment != null && attachment.getType(stack).name().equalsIgnoreCase(type)
                && IGun.getIGunOrNull(gunStack).allowAttachment(gunStack, stack) ? stack : null;
    }

    public static boolean canAttach(ItemStack gunStack, String type, ResourceLocation id) {
        return fitting(gunStack, type, id) != null;
    }

    /** Installs every choice that is still allowed and compatible; {@code gunStack} must be a private copy. */
    public static boolean apply(ItemStack gunStack, Map<String, ResourceLocation> chosen, Set<ResourceLocation> allowed) {
        boolean[] installed = {false};
        IGun gun = IGun.getIGunOrNull(gunStack);
        boolean full = gun != null && gun.getCurrentAmmoCount(gunStack) >= magazineSize(gun, gunStack);
        chosen.forEach((type, id) -> {
            ItemStack attachment = allowed.contains(id) ? fitting(gunStack, type, id) : null;
            if (attachment != null) {
                IGun.getIGunOrNull(gunStack).installAttachment(uk.iwaservice.classloadout.ItemResolver.registryAccess(), gunStack, attachment);
                installed[0] = true;
            }
        });
        if (installed[0] && full) {
            gun.setCurrentAmmoCount(gunStack, magazineSize(gun, gunStack)); // an extended magazine comes full too
        }
        return installed[0];
    }

    private static int magazineSize(IGun gun, ItemStack gunStack) {
        return TimelessAPI.getCommonGunIndex(gun.getGunId(gunStack))
                .map(index -> AttachmentDataUtils.getAmmoCountWithAttachment(gunStack, index.getGunData())).orElse(0);
    }

    /** Keeps TACZ's own refit screen from moving parts to another gun. Nothing fits a locked gun, so never lock a preview. */
    public static void lock(ItemStack gunStack) {
        IGun.getIGunOrNull(gunStack).setAttachmentLock(gunStack, true);
    }

    /** What TACZ's own refit does after changing the held gun: recompute its stats on both sides. */
    public static void refreshHeld(ServerPlayer player) {
        ItemStack held = player.getMainHandItem();
        if (IGun.getIGunOrNull(held) != null) {
            AttachmentPropertyManager.postChangeEvent(player, held);
            // The client must have the new stack before it recomputes from it.
            player.inventoryMenu.broadcastChanges();
            com.tacz.guns.network.NetworkHandler.sendToClientPlayer(ServerMessageRefreshRefitScreen.INSTANCE, player);
        }
    }

    private TaczAttachments() {}
}
