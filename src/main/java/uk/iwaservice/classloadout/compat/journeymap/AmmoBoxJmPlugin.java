package uk.iwaservice.classloadout.compat.journeymap;

import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.common.JourneyMapPlugin;
import journeymap.api.v2.common.waypoint.Waypoint;
import journeymap.api.v2.common.waypoint.WaypointFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import uk.iwaservice.classloadout.ClassLoadoutMod;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Discovered by JourneyMap itself; shows allied ammo boxes as waypoints. Never loads without JourneyMap. */
@JourneyMapPlugin(apiVersion = "2.0.0")
public class AmmoBoxJmPlugin implements IClientPlugin {

    @Nullable
    private static IClientAPI api;
    private static final Map<UUID, Waypoint> SHOWN = new HashMap<>();

    @Override
    public void initialize(IClientAPI jmClientApi) {
        api = jmClientApi;
    }

    @Override
    public String getModId() {
        return ClassLoadoutMod.MODID;
    }

    public static void set(UUID id, boolean add, ResourceLocation dimension, BlockPos pos, int color) {
        if (api == null) {
            return;
        }
        Waypoint old = SHOWN.remove(id);
        if (old != null) {
            api.removeWaypoint(ClassLoadoutMod.MODID, old);
        }
        if (!add) {
            return;
        }
        Waypoint wp = WaypointFactory.createWaypoint(ClassLoadoutMod.MODID, pos,
                Component.translatable("item.classloadout.ammo_pack").getString(),
                ResourceKey.create(Registries.DIMENSION, dimension), false);
        wp.setColor(color);
        api.addWaypoint(ClassLoadoutMod.MODID, wp);
        SHOWN.put(id, wp);
    }
}
