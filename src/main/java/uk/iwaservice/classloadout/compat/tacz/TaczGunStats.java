package uk.iwaservice.classloadout.compat.tacz;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.modifier.AttachmentCacheProperty;
import com.tacz.guns.resource.modifier.custom.AdsModifier;
import com.tacz.guns.resource.modifier.custom.AmmoSpeedModifier;
import com.tacz.guns.resource.modifier.custom.DamageModifier;
import com.tacz.guns.resource.modifier.custom.EffectiveRangeModifier;
import com.tacz.guns.resource.modifier.custom.InaccuracyModifier;
import com.tacz.guns.resource.modifier.custom.RecoilModifier;
import com.tacz.guns.resource.modifier.custom.RpmModifier;
import com.tacz.guns.resource.modifier.custom.WeightModifier;
import com.tacz.guns.api.modifier.ParameterizedCachePair;
import com.tacz.guns.resource.pojo.data.gun.ExtraDamage;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import com.tacz.guns.resource.pojo.data.gun.GunRecoilKeyFrame;
import com.tacz.guns.resource.pojo.data.gun.InaccuracyType;
import com.tacz.guns.util.AttachmentDataUtils;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.LinkedList;
import java.util.Locale;
import java.util.Map;

/**
 * Used by the client only, and only when TACZ is present: the numbers of TACZ's refit screen
 * ({@code GunPropertyDiagrams}) for any gun stack, read the way each modifier's diagram reads them.
 */
public final class TaczGunStats {

    private static final String PREFIX = "gui.tacz.gun_refit.property_diagrams.";
    /** Row labels, TACZ's own translations. */
    public static final String[] KEYS = {PREFIX + "damage", PREFIX + "rpm", PREFIX + "ammo_capacity",
            PREFIX + "effective_range", PREFIX + "ammo_speed", PREFIX + "ads", PREFIX + "pitch", PREFIX + "yaw",
            PREFIX + "hipfire_inaccuracy", PREFIX + "weight"};
    private static final String[] FORMATS = {"%.2f", "%.0f", "%.0f", "%.1fm", "%.0fm/s", "%.2fs", "%.2f", "%.2f", "%.2f", "%.2fkg"};
    /** From this row on, lower is better. */
    private static final int LOWER_IS_BETTER = 5;

    /** One value per {@link #KEYS} entry (NaN = none), or null if not a known gun. {@code gun} must be a private copy. */
    @Nullable
    public static double[] values(ItemStack gun) {
        IGun iGun = IGun.getIGunOrNull(gun);
        GunData data = iGun == null ? null
                : TimelessAPI.getCommonGunIndex(iGun.getGunId(gun)).map(index -> index.getGunData()).orElse(null);
        if (data == null) {
            return null;
        }
        if (!data.getFireModeSet().isEmpty()) {
            iGun.setFireMode(gun, data.getFireModeSet().get(0));
        }
        AttachmentCacheProperty p = new AttachmentCacheProperty();
        p.eval(gun, data);
        LinkedList<ExtraDamage.DistanceDamagePair> damage = p.getCache(DamageModifier.ID);
        Integer rpm = p.getCache(RpmModifier.ID);
        Float range = p.getCache(EffectiveRangeModifier.ID);
        Float speed = p.getCache(AmmoSpeedModifier.ID);
        Float ads = p.getCache(AdsModifier.ID);
        ParameterizedCachePair<Float, Float> recoil = p.getCache(RecoilModifier.ID);
        Map<InaccuracyType, Float> spread = p.getCache(InaccuracyModifier.ID);
        Float weight = p.getCache(WeightModifier.ID);
        return new double[]{
                damage.get(0).getDamage(),
                rpm,
                iGun.useInventoryAmmo(gun) ? Double.NaN : AttachmentDataUtils.getAmmoCountWithAttachment(gun, data),
                range,
                Math.round(speed),
                ads,
                recoil.left().eval(firstKick(data.getRecoil().getPitch())),
                recoil.right().eval(firstKick(data.getRecoil().getYaw())),
                spread.get(InaccuracyType.STAND),
                weight};
    }

    /** TACZ's private {@code RecoilModifier.getMaxInGunRecoilKeyFrame}. */
    private static float firstKick(@Nullable GunRecoilKeyFrame[] frames) {
        if (frames == null || frames.length == 0) {
            return 0;
        }
        float[] value = frames[0].getValue();
        return Math.max(Math.abs(value[0]), Math.abs(value[1]));
    }

    public static String format(int row, double value) {
        return Double.isNaN(value) ? "-" : String.format(Locale.ROOT, FORMATS[row], value);
    }

    /** 1 if {@code to} is better than {@code from}, -1 if worse, 0 if they read the same. */
    public static int compare(int row, double from, double to) {
        if (Double.isNaN(from) || Double.isNaN(to) || format(row, from).equals(format(row, to))) {
            return 0;
        }
        return (to > from) == (row < LOWER_IS_BETTER) ? 1 : -1;
    }

    public static String difference(int row, double from, double to) {
        return (to > from ? "+" : "") + format(row, to - from);
    }

    private TaczGunStats() {}
}
