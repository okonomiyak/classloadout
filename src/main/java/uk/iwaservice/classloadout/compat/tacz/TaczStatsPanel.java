package uk.iwaservice.classloadout.compat.tacz;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.gui.components.refit.GunPropertyDiagrams;
import com.tacz.guns.resource.modifier.AttachmentCacheProperty;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Client only, and only when TACZ is present: the stats panel of TACZ's own refit screen, for any gun. */
public final class TaczStatsPanel {

    /** Fixed in {@link GunPropertyDiagrams#draw}. */
    public static final int WIDTH = 288;

    /** Draws it in the area's top left corner, as large as fits, never above its normal size. {@code gun} must be a private copy. */
    public static void draw(GuiGraphics graphics, ItemStack gun, int x, int y, int w, int h) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        IGun iGun = IGun.getIGunOrNull(gun);
        if (player == null || iGun == null) {
            return;
        }
        GunData data = TimelessAPI.getCommonGunIndex(iGun.getGunId(gun)).map(index -> index.getGunData()).orElse(null);
        if (data == null) {
            return;
        }
        if (!data.getFireModeSet().isEmpty()) {
            iGun.setFireMode(gun, data.getFireModeSet().get(0));
        }
        AttachmentCacheProperty properties = new AttachmentCacheProperty();
        properties.eval(gun, data);

        // TACZ only draws the held gun with the player's cached stats, so lend it ours for the call.
        IGunOperator operator = IGunOperator.fromLivingEntity(player);
        AttachmentCacheProperty oldProperties = operator.getCacheProperty();
        Inventory inventory = player.getInventory();
        int selected = inventory.selected;
        ItemStack oldHeld = inventory.items.get(selected);
        int height = GunPropertyDiagrams.getHidePropertyButtonYOffset();
        float scale = Math.min(1f, Math.min(w / (float) WIDTH, h / (float) height));
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(scale, scale, 1f);
        try {
            inventory.items.set(selected, gun);
            operator.updateCacheProperty(properties);
            // Its background stops 11 short, where TACZ's screen has a button.
            graphics.fill(0, height - 11, WIDTH, height, 0xAF222222);
            GunPropertyDiagrams.draw(graphics, mc.font, 0, 0);
        } finally {
            inventory.items.set(selected, oldHeld);
            operator.updateCacheProperty(oldProperties);
            graphics.pose().popPose();
        }
    }

    private TaczStatsPanel() {}
}
