package uk.iwaservice.classloadout;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import uk.iwaservice.classloadout.client.ResupplyPackRenderer;

/** Mod-bus client events: entity renderer registration (needs the mod bus, not the Forge bus). */
@EventBusSubscriber(modid = ClassLoadoutMod.MODID, value = Dist.CLIENT)
public final class ClientModEvents {

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModRegistry.HEALTH_PACK.get(),
                ctx -> new ResupplyPackRenderer<>(ctx, ModRegistry.HEALTH_PACK_ITEM));
        event.registerEntityRenderer(ModRegistry.AMMO_PACK.get(),
                ctx -> new ResupplyPackRenderer<>(ctx, ModRegistry.AMMO_PACK_ITEM));
    }

    private ClientModEvents() {}
}
