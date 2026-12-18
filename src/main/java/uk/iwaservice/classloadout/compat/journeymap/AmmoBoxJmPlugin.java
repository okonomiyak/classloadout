package uk.iwaservice.classloadout.compat.journeymap;

import journeymap.client.api.ClientPlugin;
import journeymap.client.api.IClientAPI;
import journeymap.client.api.IClientPlugin;
import journeymap.client.api.display.Waypoint;
import journeymap.client.api.event.ClientEvent;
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
@ClientPlugin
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

    @Override
    public void onEvent(ClientEvent event) {
    }

    public static void set(UUID id, boolean add, ResourceLocation dimension, BlockPos pos, int color) throws Exception {
        if (api == null) {
            return;
        }
        Waypoint old = SHOWN.remove(id);
        if (old != null) {
            api.remove(old);
        }
        if (!add) {
            return;
        }
        Waypoint wp = new Waypoint(ClassLoadoutMod.MODID, "ammo_box_" + id,
                Component.translatable("item.classloadout.ammo_pack").getString(),
                ResourceKey.create(Registries.DIMENSION, dimension), pos)
                .setColor(color)
                .setPersistent(false)
                .setEditable(false);
        api.show(wp);
        SHOWN.put(id, wp);
    }
}
