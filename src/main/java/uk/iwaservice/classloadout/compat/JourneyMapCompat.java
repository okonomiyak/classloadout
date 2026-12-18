package uk.iwaservice.classloadout.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;
import uk.iwaservice.classloadout.ClassLoadoutMod;

import java.util.UUID;

/**
 * Sole gateway into the JourneyMap integration (client only). {@code compat.journeymap} references JourneyMap API
 * types and is only classloaded behind the isLoaded check, so the mod works unchanged without JourneyMap.
 */
public final class JourneyMapCompat {

    private static Boolean loaded;
    private static boolean broken;

    public static void ammoBox(UUID id, boolean add, ResourceLocation dimension, BlockPos pos, int color) {
        if (loaded == null) {
            loaded = ModList.get().isLoaded("journeymap");
        }
        if (!loaded || broken) {
            return;
        }
        try {
            uk.iwaservice.classloadout.compat.journeymap.AmmoBoxJmPlugin.set(id, add, dimension, pos, color);
        } catch (Throwable t) {
            broken = true;
            ClassLoadoutMod.LOGGER.error("JourneyMap integration failed, disabling it for this session", t);
        }
    }

    private JourneyMapCompat() {}
}
