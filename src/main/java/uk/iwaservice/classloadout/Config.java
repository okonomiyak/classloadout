package uk.iwaservice.classloadout;

import net.minecraftforge.common.ForgeConfigSpec;

public final class Config {

    public static final ForgeConfigSpec SPEC;

    public static final ForgeConfigSpec.IntValue RESUPPLY_RADIUS;
    public static final ForgeConfigSpec.IntValue RESUPPLY_INTERVAL_SECONDS;
    public static final ForgeConfigSpec.IntValue RESUPPLY_HEALTH_PER_TICK;
    public static final ForgeConfigSpec.IntValue RESUPPLY_AMMO_PER_TICK;
    public static final ForgeConfigSpec.IntValue HEALTH_PACK_INTERVAL_TICKS;
    public static final ForgeConfigSpec.IntValue KILL_AMMO_DROP_AMOUNT;
    public static final ForgeConfigSpec.IntValue PACK_LIFETIME_SECONDS;
    public static final ForgeConfigSpec.IntValue HEALTH_PACK_LIFETIME_SECONDS;
    public static final ForgeConfigSpec.IntValue MAX_ACTIVE_PACKS_PER_PLAYER;
    public static final ForgeConfigSpec.BooleanValue AMMO_PACK_TEAM_WAYPOINT;
    public static final ForgeConfigSpec.BooleanValue AMMO_PACK_LARGE;




    public static final ForgeConfigSpec.BooleanValue CLEAR_INVENTORY_ON_DEATH;

    public static final ForgeConfigSpec.IntValue HAMMER_AOE_RADIUS;
    public static final ForgeConfigSpec.IntValue GUARD_ABANDONED_SECONDS;

    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> REFILL_REMOVE_ENTITIES;
    public static final ForgeConfigSpec.BooleanValue REMOVE_PLACED_ON_RESPAWN;

    public static final ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> SHOP_TRIAL_TEAMS;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();

        b.push("resupply");
        RESUPPLY_RADIUS = b
                .comment("Radius in blocks around a placed resupply pack within which players are affected.")
                .defineInRange("resupplyRadius", 4, 1, 32);
        RESUPPLY_INTERVAL_SECONDS = b
                .comment("Seconds between each resupply tick (heal/ammo application) while a pack is active.")
                .defineInRange("resupplyIntervalSeconds", 2, 1, 60);
        RESUPPLY_HEALTH_PER_TICK = b
                .comment("Health points restored per resupply tick by a health pack (1 point = half a heart).")
                .defineInRange("resupplyHealthPerTick", 3, 1, 20);
        RESUPPLY_AMMO_PER_TICK = b
                .comment("Ammo units restored per resupply tick by an ammo pack. Shared across weapon mods:",
                        "for TACZ this is the dummy-ammo amount added per tick; for SuperbWarfare it's the",
                        "amount added to each of the 5 ammo pools per tick.")
                .defineInRange("resupplyAmmoPerTick", 10, 1, 1000);
        HEALTH_PACK_INTERVAL_TICKS = b
                .comment("Ticks between heals for a placed health pack (20 = 1s). Heals resupplyHealthPerTick each time.")
                .defineInRange("healthPackIntervalTicks", 5, 1, 1200);
        KILL_AMMO_DROP_AMOUNT = b
                .comment("Ammo units restored by picking up the pickup dropped when a player kills another player",
                        "(same units as resupplyAmmoPerTick). 0 disables the drop.")
                .defineInRange("killAmmoDropAmount", 30, 0, 1000);
        PACK_LIFETIME_SECONDS = b
                .comment("Seconds a placed ammo pack lasts before it self-destructs (see healthPackLifetimeSeconds).")
                .defineInRange("packLifetimeSeconds", 20, 5, 3600);
        HEALTH_PACK_LIFETIME_SECONDS = b
                .comment("Seconds a placed health pack lasts before it self-destructs (packLifetimeSeconds covers the ammo pack).")
                .defineInRange("healthPackLifetimeSeconds", 10, 1, 3600);
        MAX_ACTIVE_PACKS_PER_PLAYER = b
                .comment("Maximum resupply packs a single player may have active at once.")
                .defineInRange("maxActivePacksPerPlayer", 1, 1, 20);
        AMMO_PACK_TEAM_WAYPOINT = b
                .comment("If true, a placed ammo pack appears as a JourneyMap waypoint (in the team's color) for the",
                        "placer's vanilla team only - or just the placer if they have no team. Needs JourneyMap on the client.")
                .define("ammoPackTeamWaypoint", false);
        AMMO_PACK_LARGE = b
                .comment("If true, a placed ammo pack is twice the size (model and hitbox).")
                .define("ammoPackLarge", false);
        b.pop();

        b.push("death");
        CLEAR_INVENTORY_ON_DEATH = b
                .comment("If true, a player's entire inventory (main inventory, armor, offhand) is wiped on",
                        "respawn, except items on the OP-curated protected-items list (/class protect). Runs",
                        "before the personal loadout is re-equipped into hotbar slots 0-5, so loadout gear",
                        "always reappears regardless of this setting. Intended for use with the keepInventory",
                        "gamerule turned on - if it's off, vanilla already drops (and permanently loses) items,",
                        "protected or not, before this ever runs.")
                .define("clearInventoryOnDeath", true);
        b.pop();

        b.push("refill");
        REFILL_REMOVE_ENTITIES = b
                .comment("Entity type ids (modid:path) of owner-tracked placed devices that get removed from the world",
                        "when their owner refills at a loadout station / re-equips immediately (same path as",
                        "/class select etc.), so the refilled gadget replaces the old one instead of piling up.",
                        "Only entities owned by the refilling player are removed. An empty list disables this.")
                .defineListAllowEmpty("removePlacedOnRefill",
                        java.util.List.of("superbwarfare:claymore", "superbwarfare:c4"),
                        o -> o instanceof String);
        REMOVE_PLACED_ON_RESPAWN = b
                .comment("If true, the same devices (removePlacedOnRefill list) owned by a player are also",
                        "removed when that player respawns. Independent of the personal-loadout gate.")
                .define("removePlacedOnRespawn", false);
        b.pop();

        b.push("hammer");
        HAMMER_AOE_RADIUS = b
                .comment("Cube radius (in blocks) around a block broken with a SuperbWarfare hammer",
                        "(anything in the #forge:tools/hammer item tag) that also gets destroyed, like a",
                        "small explosion - but only for block types on the OP-curated list (/class hammerblocks).",
                        "The broken block itself must also be on that list, or no bonus blocks break at all.",
                        "0 disables the area effect entirely (still a normal single-block break).")
                .defineInRange("hammerAoeRadius", 1, 0, 4);
        b.pop();

        b.push("guardSpawner");
        GUARD_ABANDONED_SECONDS = b
                .comment("A guard spawner's vehicle that a player has ridden is removed after this many seconds without",
                        "any player in it, so the spawner brings a new one. One nobody has ridden yet stays. 0 = off.")
                .defineInRange("abandonedSeconds", 120, 0, 86400);
        b.pop();

        b.push("shop");
        SHOP_TRIAL_TEAMS = b
                .comment("Vanilla scoreboard team names whose members may right-click an unpurchased shop item",
                        "to get a trial copy (plus that slot's ammo grants). Trial items are removed once the",
                        "player leaves those teams. An empty list disables trials.")
                .defineListAllowEmpty("trialTeams", java.util.List.of("conquest_range"), o -> o instanceof String);
        b.pop();

        SPEC = b.build();
    }

    private Config() {}
}
