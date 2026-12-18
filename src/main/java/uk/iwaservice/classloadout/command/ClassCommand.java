package uk.iwaservice.classloadout.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import uk.iwaservice.classloadout.ItemResolver;
import uk.iwaservice.classloadout.ServerEvents;
import uk.iwaservice.classloadout.resupply.AmmoPackEntity;
import uk.iwaservice.classloadout.loadout.ClassDefinition;
import uk.iwaservice.classloadout.loadout.GuardSpawnerTemplate;
import uk.iwaservice.classloadout.loadout.LoadoutManager;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;
import uk.iwaservice.classloadout.loadout.PersonalLoadout;
import uk.iwaservice.classloadout.loadout.ShopTrials;
import uk.iwaservice.classloadout.loadout.TeamKits;
import uk.iwaservice.classloadout.network.NetworkHandler;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * {@code /class} command tree. All loadout operations enter the server
 * exclusively through here (no C2S packets), so the permission checks below
 * are the single line of defense.
 *
 * <p>Three independent things live under here: OP-managed <b>presets</b>
 * (editor/save/delete), OP-curated per-slot <b>whitelists</b> (whitelist
 * .../add/remove), and each player's own self-service <b>personal
 * loadout</b> (assign/select/clear) - the personal loadout, not any preset,
 * is what actually gets equipped, immediately (via {@link ServerEvents#equipLoadout})
 * as well as on every respawn. {@code select} applies a
 * preset's six items into the player's own loadout as a starting point.
 * {@code assign} is checked against that slot's whitelist server-side -
 * the item picker only ever offers whitelisted items, but this is the
 * actual enforcement boundary (a hand-typed command can't bypass it).
 */
public final class ClassCommand {

    private static final SuggestionProvider<CommandSourceStack> SLOT_KEYS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(Arrays.stream(LoadoutSlot.values()).map(LoadoutSlot::key), builder);
    /** Existing scoreboard teams only as suggestions - any name is accepted, so kits can be preconfigured for teams that don't exist yet. */
    private static final SuggestionProvider<CommandSourceStack> TEAM_NAMES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(ctx.getSource().getServer().getScoreboard().getTeamNames(), builder);
    /** Only the OP-registered held-item variants (exact item + data, e.g. a dyed helmet) - what a team kit is meant to hand out. */
    private static final SuggestionProvider<CommandSourceStack> VARIANT_FOLDERS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(LoadoutManager.get(ctx.getSource().getServer()).getVariantFolderNames(), builder);
    private static final SuggestionProvider<CommandSourceStack> VARIANT_IDS = (ctx, builder) ->
            SharedSuggestionProvider.suggestResource(LoadoutManager.get(ctx.getSource().getServer()).getItemVariants().keySet(), builder);
    private static final SuggestionProvider<CommandSourceStack> CLASS_SLOT_KEYS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(
                    java.util.stream.Stream.concat(java.util.stream.Stream.of("icon"),
                            Arrays.stream(LoadoutSlot.values()).map(LoadoutSlot::key)),
                    builder);

    private static final SuggestionProvider<CommandSourceStack> ALL_ITEMS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(allItems(ctx), b);
    private static final SuggestionProvider<CommandSourceStack> ALL_BLOCKS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(ForgeRegistries.BLOCKS.getKeys().stream(), b);
    private static final SuggestionProvider<CommandSourceStack> ENTITY_TYPES = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(ForgeRegistries.ENTITY_TYPES.getKeys().stream(), b);
    private static final SuggestionProvider<CommandSourceStack> WHITELIST_ITEMS = (ctx, b) -> {
        LoadoutSlot slot = slotArg(ctx);
        return SharedSuggestionProvider.suggestResource(slot == null ? Stream.<ResourceLocation>empty() : mgr(ctx).getWhitelist(slot).stream(), b);
    };
    /** Exactly what the player may pick: the slot's whitelist plus whitelisted variants (everything when enforcement is off). */
    private static final SuggestionProvider<CommandSourceStack> ASSIGN_ITEMS = (ctx, b) -> {
        LoadoutSlot slot = slotArg(ctx);
        if (slot == null) return b.buildFuture();
        LoadoutManager m = mgr(ctx);
        return SharedSuggestionProvider.suggestResource((m.isWhitelistEnabled()
                ? Stream.concat(m.getWhitelist(slot).stream(), m.getItemVariants().keySet().stream().filter(v -> m.isWhitelisted(slot, v)))
                : allItems(ctx)).distinct(), b);
    };
    private static final SuggestionProvider<CommandSourceStack> PROTECTED_ITEMS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(mgr(ctx).getProtectedItems(), b);
    private static final SuggestionProvider<CommandSourceStack> BANNED_ITEMS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(mgr(ctx).getBannedItems(), b);
    private static final SuggestionProvider<CommandSourceStack> SPAWNKIT_ITEMS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(mgr(ctx).getSpawnKit().keySet(), b);
    private static final SuggestionProvider<CommandSourceStack> HAMMER_BLOCKS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(mgr(ctx).getHammerBlocks(), b);
    private static final SuggestionProvider<CommandSourceStack> SPAWNER_ITEMS = (ctx, b) -> {
        GlobalPos gp = GlobalPos.of(ctx.getSource().getLevel().dimension(), BlockPosArgument.getBlockPos(ctx, "pos"));
        return SharedSuggestionProvider.suggestResource(mgr(ctx).getGuardSpawnerItems(gp), b);
    };
    private static final SuggestionProvider<CommandSourceStack> TEMPLATE_ITEMS = (ctx, b) -> {
        GuardSpawnerTemplate t = mgr(ctx).getGuardSpawnerTemplate(UuidArgument.getUuid(ctx, "id"));
        return SharedSuggestionProvider.suggestResource(t == null ? List.<ResourceLocation>of() : t.items(), b);
    };
    private static final SuggestionProvider<CommandSourceStack> PRESET_IDS = (ctx, b) -> suggestDefs(mgr(ctx).list(), b);
    private static final SuggestionProvider<CommandSourceStack> TEMPLATE_IDS = (ctx, b) -> {
        mgr(ctx).listGuardSpawnerTemplates().forEach(t -> b.suggest(t.id().toString(), Component.literal(t.name())));
        return b.buildFuture();
    };
    private static final SuggestionProvider<CommandSourceStack> MY_PRESET_IDS = (ctx, b) ->
            suggestDefs(mgr(ctx).getPersonalPresets(ctx.getSource().getPlayerOrException().getUUID()), b);
    private static final SuggestionProvider<CommandSourceStack> SHARED_PRESET_IDS = (ctx, b) ->
            suggestDefs(mgr(ctx).getSharedPresets(ctx.getSource().getPlayerOrException().getUUID()), b);

    private static LoadoutManager mgr(CommandContext<CommandSourceStack> ctx) {
        return LoadoutManager.get(ctx.getSource().getServer());
    }

    @Nullable
    private static LoadoutSlot slotArg(CommandContext<CommandSourceStack> ctx) {
        return LoadoutSlot.byKey(StringArgumentType.getString(ctx, "slot"));
    }

    private static Stream<ResourceLocation> allItems(CommandContext<CommandSourceStack> ctx) {
        return Stream.concat(ForgeRegistries.ITEMS.getKeys().stream(), mgr(ctx).getItemVariants().keySet().stream());
    }

    private static CompletableFuture<Suggestions> suggestDefs(Collection<ClassDefinition> defs, SuggestionsBuilder b) {
        defs.forEach(d -> b.suggest(d.id().toString(), Component.literal(d.name())));
        return b.buildFuture();
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("class")
                .then(Commands.literal("editor")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> editor(ctx)))
                .then(Commands.literal("disable")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> loadoutsDisable(ctx)))
                .then(Commands.literal("enable")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> loadoutsEnable(ctx)))
                .then(Commands.literal("whitelist")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> whitelistEditor(ctx))
                        .then(Commands.literal("add")
                                .then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOT_KEYS)
                                .then(Commands.literal("held").executes(ctx -> whitelistAddHeld(ctx)))
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                        .executes(ctx -> whitelistAdd(ctx)))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOT_KEYS)
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(WHITELIST_ITEMS)
                                        .executes(ctx -> whitelistRemove(ctx)))))
                        .then(Commands.literal("disable").executes(ctx -> whitelistDisable(ctx)))
                        .then(Commands.literal("enable").executes(ctx -> whitelistEnable(ctx))))
                .then(Commands.literal("protect")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> protectEditor(ctx))
                        .then(Commands.literal("add")
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                        .executes(ctx -> protectAdd(ctx))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(PROTECTED_ITEMS)
                                        .executes(ctx -> protectRemove(ctx)))))
                .then(Commands.literal("ban")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("add")
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                        .executes(ctx -> banAdd(ctx))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(BANNED_ITEMS)
                                        .executes(ctx -> banRemove(ctx)))))
                .then(Commands.literal("spawnkit")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> spawnKitEditor(ctx))
                        .then(Commands.literal("add")
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                .then(Commands.argument("count", IntegerArgumentType.integer(0))
                                        .executes(ctx -> spawnKitAdd(ctx)))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(SPAWNKIT_ITEMS)
                                        .executes(ctx -> spawnKitRemove(ctx)))))
                .then(Commands.literal("hammerblocks")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> hammerBlocksEditor(ctx))
                        .then(Commands.literal("add")
                                .then(Commands.argument("block", ResourceLocationArgument.id()).suggests(ALL_BLOCKS)
                                        .executes(ctx -> hammerBlocksAdd(ctx))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("block", ResourceLocationArgument.id()).suggests(HAMMER_BLOCKS)
                                        .executes(ctx -> hammerBlocksRemove(ctx)))))
                .then(Commands.literal("price")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> priceEditor(ctx))
                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                        .then(Commands.argument("cost", IntegerArgumentType.integer(0))
                                .executes(ctx -> priceSet(ctx)))))
                .then(Commands.literal("points")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("add")
                                .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("amount", IntegerArgumentType.integer())
                                        .executes(ctx -> pointsAdd(ctx)))))
                        .then(Commands.literal("set")
                                .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(0))
                                        .executes(ctx -> pointsSet(ctx))))))
                .then(Commands.literal("buy")
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(ctx -> buy(ctx))))
                .then(Commands.literal("trial")
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(ctx -> trial(ctx))))
                .then(Commands.literal("guardspawner")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("pause").executes(ctx -> guardSpawnerPause(ctx)))
                        .then(Commands.literal("resume").executes(ctx -> guardSpawnerResume(ctx)))
                        .then(Commands.literal("clear").executes(ctx -> guardSpawnerClear(ctx)))
                        .then(Commands.literal("template")
                                .then(Commands.argument("id", UuidArgument.uuid()).suggests(TEMPLATE_IDS)
                                        .then(Commands.literal("save")
                                                .then(Commands.argument("entityType", ResourceLocationArgument.id()).suggests(ENTITY_TYPES)
                                                .then(Commands.argument("delaySeconds", IntegerArgumentType.integer(1))
                                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                                        .executes(ctx -> guardSpawnerTemplateSave(ctx))))))
                                        .then(Commands.literal("item")
                                                .then(Commands.literal("add")
                                                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                                                .executes(ctx -> guardSpawnerTemplateAddItem(ctx))))
                                                .then(Commands.literal("remove")
                                                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(TEMPLATE_ITEMS)
                                                                .executes(ctx -> guardSpawnerTemplateRemoveItem(ctx)))))
                                        .then(Commands.literal("delete").executes(ctx -> guardSpawnerTemplateDelete(ctx)))))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(Commands.literal("config")
                                        .then(Commands.argument("entityType", ResourceLocationArgument.id()).suggests(ENTITY_TYPES)
                                        .then(Commands.argument("delaySeconds", IntegerArgumentType.integer(1))
                                                .executes(ctx -> guardSpawnerConfig(ctx)))))
                                .then(Commands.literal("item")
                                        .then(Commands.literal("add")
                                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                                        .executes(ctx -> guardSpawnerAddItem(ctx))))
                                        .then(Commands.literal("remove")
                                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(SPAWNER_ITEMS)
                                                        .executes(ctx -> guardSpawnerRemoveItem(ctx)))))
                                .then(Commands.literal("template")
                                        .then(Commands.argument("id", UuidArgument.uuid()).suggests(TEMPLATE_IDS)
                                                .executes(ctx -> guardSpawnerTemplateApply(ctx))))))
                .then(Commands.literal("assign")
                        .then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOT_KEYS)
                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ASSIGN_ITEMS)
                                .executes(ctx -> assign(ctx, true, false))
                                .then(Commands.literal("defer").executes(ctx -> assign(ctx, false, false)))
                                .then(Commands.literal("ammobox").executes(ctx -> assign(ctx, true, true))))))
                .then(Commands.literal("select")
                        .then(Commands.argument("id", UuidArgument.uuid()).suggests(PRESET_IDS)
                                .executes(ctx -> select(ctx, true, false))
                                .then(Commands.literal("defer").executes(ctx -> select(ctx, false, false)))
                                .then(Commands.literal("ammobox").executes(ctx -> select(ctx, true, true)))))
                .then(Commands.literal("resupply")
                        .then(Commands.literal("ammobox").executes(ctx -> resupply(ctx))))
                .then(Commands.literal("clear")
                        .executes(ctx -> clear(ctx, true, false))
                        .then(Commands.literal("defer").executes(ctx -> clear(ctx, false, false)))
                        .then(Commands.literal("ammobox").executes(ctx -> clear(ctx, true, true))))
                .then(Commands.literal("mypreset")
                        .then(Commands.literal("save")
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(ctx -> myPresetSave(ctx))))
                        .then(Commands.literal("select")
                                .then(Commands.argument("id", UuidArgument.uuid()).suggests(MY_PRESET_IDS)
                                        .executes(ctx -> myPresetSelect(ctx, true, false))
                                        .then(Commands.literal("defer").executes(ctx -> myPresetSelect(ctx, false, false)))
                                        .then(Commands.literal("ammobox").executes(ctx -> myPresetSelect(ctx, true, true)))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("id", UuidArgument.uuid()).suggests(MY_PRESET_IDS)
                                        .executes(ctx -> myPresetDelete(ctx))))
                        .then(Commands.literal("receive")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(ctx -> myPresetReceive(ctx))))
                        .then(Commands.literal("shared")
                                .then(Commands.argument("id", UuidArgument.uuid()).suggests(SHARED_PRESET_IDS)
                                        .then(Commands.literal("select")
                                                .executes(ctx -> myPresetSelectShared(ctx, true, false))
                                                .then(Commands.literal("defer").executes(ctx -> myPresetSelectShared(ctx, false, false)))
                                                .then(Commands.literal("ammobox").executes(ctx -> myPresetSelectShared(ctx, true, true))))
                                        .then(Commands.literal("clear").executes(ctx -> myPresetClearShared(ctx))))))
                .then(Commands.literal("teamkit")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("list").executes(ctx -> teamKitList(ctx)))
                        .then(Commands.argument("team", StringArgumentType.word()).suggests(TEAM_NAMES)
                                .then(Commands.literal("clear").executes(ctx -> teamKitClear(ctx)))
                                .then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOT_KEYS)
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(VARIANT_IDS)
                                        .executes(ctx -> teamKitSet(ctx))))))
                .then(Commands.literal("variant")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("register")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(ctx -> whitelistRegisterHeld(ctx))))
                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(VARIANT_IDS)
                                .then(Commands.literal("delete").executes(ctx -> whitelistDeleteVariant(ctx)))
                                .then(Commands.literal("folder")
                                        .then(Commands.literal("clear").executes(ctx -> whitelistClearFolder(ctx)))
                                        .then(Commands.argument("folder", StringArgumentType.greedyString()).suggests(VARIANT_FOLDERS)
                                                .executes(ctx -> whitelistSetFolder(ctx))))))
                .then(Commands.literal("ammo")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOT_KEYS)
                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                        .then(Commands.argument("ammoItem", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                        .then(Commands.argument("count", IntegerArgumentType.integer(0))
                                .executes(ctx -> whitelistAmmo(ctx)))))))
                .then(Commands.literal("preset")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("id", UuidArgument.uuid()).suggests(PRESET_IDS)
                                .then(Commands.literal("name")
                                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                                .executes(ctx -> saveName(ctx))))
                                .then(Commands.literal("slot")
                                        .then(Commands.argument("slot", StringArgumentType.word()).suggests(CLASS_SLOT_KEYS)
                                        .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                                .executes(ctx -> saveSlot(ctx)))))
                                .then(Commands.literal("delete").executes(ctx -> delete(ctx)))))
                .then(Commands.literal("force")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> forceEditor(ctx))
                        .then(Commands.literal("select")
                                .then(Commands.argument("players", EntityArgument.players())
                                .then(Commands.argument("id", UuidArgument.uuid()).suggests(PRESET_IDS)
                                        .executes(ctx -> forceSelect(ctx)))))
                        .then(Commands.literal("assign")
                                .then(Commands.argument("players", EntityArgument.players())
                                .then(Commands.argument("slot", StringArgumentType.word()).suggests(SLOT_KEYS)
                                .then(Commands.argument("item", ResourceLocationArgument.id()).suggests(ALL_ITEMS)
                                        .executes(ctx -> forceAssign(ctx))))))));
    }

    /** Opens the OP-only preset editor client-side; permission already enforced by the command node. */
    private static int editor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenClassEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    /** Opens the OP-only force-loadout editor client-side (GUI front end for {@code force select}/{@code force assign}); permission already enforced by the command node. */
    private static int forceEditor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenForceLoadoutEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    /**
     * Creates (with all slots empty) or renames a preset, keeping its existing slots if it
     * already exists. Split from slot assignment (see {@link #saveSlot}) because the editor
     * used to send id+icon+all six slots+name as a single command - fine for bare item ids,
     * but an OP-registered held-item variant id (~58 chars each) across seven slots easily built
     * a command longer than the 256-character limit vanilla enforces on chat/command packets,
     * disconnecting the client with an EncoderException. Seven small commands instead of one big
     * one sidesteps that ceiling entirely (matches how every other multi-value edit in this mod
     * - whitelist/spawn kit/hammer blocks - is already one command per item, never a batch).
     */
    private static int saveName(CommandContext<CommandSourceStack> ctx) {
        UUID id = UuidArgument.getUuid(ctx, "id");
        String name = StringArgumentType.getString(ctx, "name");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        ClassDefinition existing = manager.get(id);
        ClassDefinition def = existing != null
                ? existing.withName(name)
                : new ClassDefinition(id, name, null, null, null, null, null, null, null, null, null, null, null);
        manager.saveOrUpdate(ctx.getSource().getServer(), def);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.class_saved", name), true);
        return 1;
    }

    /** Sets one slot (or {@code icon}) of an already-created preset - see {@link #saveName}. */
    private static int saveSlot(CommandContext<CommandSourceStack> ctx) {
        UUID id = UuidArgument.getUuid(ctx, "id");
        String slotKey = StringArgumentType.getString(ctx, "slot");
        ResourceLocation item = noneIfAir(ResourceLocationArgument.getId(ctx, "item"));
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        ClassDefinition existing = manager.get(id);
        if (existing == null) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        ClassDefinition def;
        if ("icon".equals(slotKey)) {
            def = existing.withIcon(item);
        } else {
            LoadoutSlot slot = LoadoutSlot.byKey(slotKey);
            if (slot == null) {
                return fail(ctx, "classloadout.msg.unknown_slot", slotKey);
            }
            def = existing.withSlot(slot, item);
        }
        manager.saveOrUpdate(ctx.getSource().getServer(), def);
        return 1;
    }

    /** minecraft:air is the "no item" sentinel sent by the item picker's clear slot. */
    @Nullable
    private static ResourceLocation noneIfAir(ResourceLocation loc) {
        return "minecraft".equals(loc.getNamespace()) && "air".equals(loc.getPath()) ? null : loc;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx) {
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).delete(server, id)) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.class_deleted"), true);
        return 1;
    }

    /** Opens the OP-only whitelist editor client-side; permission already enforced by the command node. */
    private static int whitelistEditor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenWhitelistEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    @Nullable
    private static LoadoutSlot parseSlot(CommandContext<CommandSourceStack> ctx) {
        return LoadoutSlot.byKey(StringArgumentType.getString(ctx, "slot"));
    }

    private static int whitelistAdd(CommandContext<CommandSourceStack> ctx) {
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).addToWhitelist(ctx.getSource().getServer(), slot, item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.whitelist_added", item.toString()), true);
        return 1;
    }

    private static int whitelistRemove(CommandContext<CommandSourceStack> ctx) {
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).removeFromWhitelist(ctx.getSource().getServer(), slot, item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.whitelist_removed", item.toString()), true);
        return 1;
    }

    /**
     * Whitelists the exact item (item, count and full tag - enchantments, custom name,
     * TACZ gun attachments, ...) currently in the OP's main hand, under a fresh synthetic
     * id, instead of just the bare item type. Sent by the whitelist editor's "Add Held
     * Item" button, not typed by hand.
     */
    private static int whitelistAddHeld(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            return fail(ctx, "classloadout.msg.hand_empty");
        }
        Component heldName = held.getHoverName();
        LoadoutManager.get(ctx.getSource().getServer()).addHeldItemToWhitelist(ctx.getSource().getServer(), slot, held);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.held_item_whitelisted", heldName), true);
        return 1;
    }

    /**
     * Registers the exact item in the OP's main hand as a reusable NBT-bearing variant,
     * under a client-supplied id (so the ammo grant popup that sent this command knows the
     * resulting id right away), without whitelisting it anywhere - used to pick a specific
     * NBT-bearing ammo item for an ammo grant's {@code ammoItem}, not a whitelist entry.
     */
    private static int whitelistRegisterHeld(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty()) {
            return fail(ctx, "classloadout.msg.hand_empty");
        }
        Component heldName = held.getHoverName();
        LoadoutManager.get(ctx.getSource().getServer()).registerItemVariant(ctx.getSource().getServer(), id, held);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.held_item_registered", heldName), true);
        return 1;
    }

    /** Permanently removes a registered held-item variant from the catalog (see {@link LoadoutManager#deleteItemVariant}). */
    private static int whitelistDeleteVariant(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).deleteItemVariant(ctx.getSource().getServer(), id);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.variant_deleted", id.toString()), true);
        return 1;
    }

    private static int whitelistSetFolder(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        String folder = StringArgumentType.getString(ctx, "folder");
        LoadoutManager.get(ctx.getSource().getServer()).setVariantFolder(ctx.getSource().getServer(), item, folder);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.variant_folder_set", item.toString(), folder), true);
        return 1;
    }

    private static int whitelistClearFolder(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).setVariantFolder(ctx.getSource().getServer(), item, "");
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.variant_folder_cleared", item.toString()), true);
        return 1;
    }

    /**
     * Adds (or, with count 0, removes) one ammo-grant entry on an already-whitelisted (slot,
     * item) pair: equipping that item (on respawn, or immediately via the loadout
     * station/locker) also gives the player {@code count} of {@code ammoItem} into their general
     * inventory. An item can have any number of these, one per distinct {@code ammoItem} - this
     * only ever touches the single (item, ammoItem) pair given, leaving any other ammo grants
     * already on {@code item} alone.
     */
    private static int whitelistAmmo(CommandContext<CommandSourceStack> ctx) {
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        if (!manager.isWhitelisted(slot, item)) {
            return fail(ctx, "classloadout.msg.not_whitelisted", item.toString());
        }
        ResourceLocation ammoItem = ResourceLocationArgument.getId(ctx, "ammoItem");
        int count = IntegerArgumentType.getInteger(ctx, "count");
        if (count <= 0) {
            manager.removeAmmoGrantEntry(ctx.getSource().getServer(), slot, item, ammoItem);
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.ammo_grant_cleared",
                    ammoItem.toString(), item.toString()), true);
        } else {
            manager.setAmmoGrantEntry(ctx.getSource().getServer(), slot, item, ammoItem, count);
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.ammo_grant_set",
                    item.toString(), count, ammoItem.toString()), true);
        }
        return 1;
    }

    /**
     * Temporarily lets every item pass the whitelist check on every slot, without touching the
     * whitelists themselves (see {@link LoadoutManager#isWhitelisted}) - for events/testing where
     * OPs want to open things up for a while and flip it back after, rather than clearing and
     * re-populating every slot's whitelist.
     */
    private static int loadoutsDisable(CommandContext<CommandSourceStack> ctx) {
        LoadoutManager.get(ctx.getSource().getServer()).setLoadoutsEnabled(false);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.loadouts_disabled"), true);
        return 1;
    }

    private static int loadoutsEnable(CommandContext<CommandSourceStack> ctx) {
        LoadoutManager.get(ctx.getSource().getServer()).setLoadoutsEnabled(true);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.loadouts_enabled"), true);
        return 1;
    }

    private static int whitelistDisable(CommandContext<CommandSourceStack> ctx) {
        LoadoutManager.get(ctx.getSource().getServer()).setWhitelistEnabled(ctx.getSource().getServer(), false);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.whitelist_disabled"), true);
        return 1;
    }

    private static int whitelistEnable(CommandContext<CommandSourceStack> ctx) {
        LoadoutManager.get(ctx.getSource().getServer()).setWhitelistEnabled(ctx.getSource().getServer(), true);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.whitelist_enabled"), true);
        return 1;
    }

    /** Opens the OP-only protected-items editor client-side; permission already enforced by the command node. */
    private static int protectEditor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenProtectedItemsEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    private static int protectAdd(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).addProtectedItem(ctx.getSource().getServer(), item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.protect_added", item.toString()), true);
        return 1;
    }

    private static int protectRemove(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).removeProtectedItem(ctx.getSource().getServer(), item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.protect_removed", item.toString()), true);
        return 1;
    }

    private static int banAdd(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).addBannedItem(ctx.getSource().getServer(), item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.ban_added", item.toString()), true);
        return 1;
    }

    private static int banRemove(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).removeBannedItem(ctx.getSource().getServer(), item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.ban_removed", item.toString()), true);
        return 1;
    }

    /** Opens the OP-only spawn kit editor client-side; permission already enforced by the command node. */
    private static int spawnKitEditor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenSpawnKitEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    /** count 0 removes the entry instead (matches /class ammo's convention). */
    private static int spawnKitAdd(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        int count = IntegerArgumentType.getInteger(ctx, "count");
        LoadoutManager.get(ctx.getSource().getServer()).setSpawnKitEntry(ctx.getSource().getServer(), item, count);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.spawnkit_set", count, item.toString()), true);
        return 1;
    }

    private static int spawnKitRemove(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).removeSpawnKitEntry(ctx.getSource().getServer(), item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.spawnkit_removed", item.toString()), true);
        return 1;
    }

    /** Opens the OP-only hammer-blocks editor client-side; permission already enforced by the command node. */
    private static int hammerBlocksEditor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenHammerBlocksEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    private static int hammerBlocksAdd(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation block = ResourceLocationArgument.getId(ctx, "block");
        LoadoutManager.get(ctx.getSource().getServer()).addHammerBlock(ctx.getSource().getServer(), block);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.hammerblocks_added", block.toString()), true);
        return 1;
    }

    private static int hammerBlocksRemove(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation block = ResourceLocationArgument.getId(ctx, "block");
        LoadoutManager.get(ctx.getSource().getServer()).removeHammerBlock(ctx.getSource().getServer(), block);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.hammerblocks_removed", block.toString()), true);
        return 1;
    }

    /** Opens the OP-only shop price editor client-side; permission already enforced by the command node. */
    private static int priceEditor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenPriceEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    /** {@code cost 0} removes the item's price (see {@link LoadoutManager#setPrice}). */
    private static int priceSet(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        int cost = IntegerArgumentType.getInteger(ctx, "cost");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        manager.setPrice(ctx.getSource().getServer(), item, cost);
        if (cost <= 0) {
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.price_cleared", item.toString()), true);
        } else {
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.price_set", item.toString(), cost), true);
        }
        return 1;
    }

    private static int pointsAdd(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = EntityArgument.getPlayer(ctx, "player");
        int amount = IntegerArgumentType.getInteger(ctx, "amount");
        String name = player.getGameProfile().getName();
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        manager.addPoints(ctx.getSource().getServer(), player, amount);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.points_added",
                amount, name, manager.getPoints(player.getUUID())), true);
        return 1;
    }

    private static int pointsSet(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = EntityArgument.getPlayer(ctx, "player");
        int amount = IntegerArgumentType.getInteger(ctx, "amount");
        String name = player.getGameProfile().getName();
        LoadoutManager.get(ctx.getSource().getServer()).setPoints(ctx.getSource().getServer(), player, amount);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.points_set", name, amount), true);
        return 1;
    }

    /**
     * Player self-service: spends points to permanently unlock a shop item (see
     * {@link LoadoutManager#buy}). Doesn't touch or require slot whitelisting - the item still
     * has to be whitelisted for a slot (or whitelist enforcement disabled) to actually be
     * assignable there afterward.
     */
    private static int buy(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        LoadoutManager.PurchaseResult result = manager.buy(ctx.getSource().getServer(), player, item);
        return switch (result) {
            case OK -> {
                ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.purchase_ok",
                        item.toString(), manager.getPoints(player.getUUID())), false);
                yield 1;
            }
            case NOT_FOR_SALE -> fail(ctx, "classloadout.msg.not_for_sale", item.toString());
            case ALREADY_OWNED -> fail(ctx, "classloadout.msg.already_owned", item.toString());
            case INSUFFICIENT_FUNDS -> fail(ctx, "classloadout.msg.insufficient_funds",
                    manager.getPrice(item), manager.getPoints(player.getUUID()));
        };
    }

    /**
     * Player self-service: a free, marked copy of an unpurchased shop item (plus that slot's ammo
     * grants) while on one of {@code shop.trialTeams}; {@link ShopTrials#sweep} takes it back later.
     */
    private static int trial(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!ShopTrials.canTrial(player)) {
            return fail(ctx, "classloadout.msg.trial_range_only");
        }
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        if (manager.getPrice(item) <= 0) {
            return fail(ctx, "classloadout.msg.not_for_sale", item.toString());
        }
        ServerEvents.giveItem(player, item, 1, manager, false, true);
        for (LoadoutSlot slot : LoadoutSlot.values()) {
            var grants = manager.getAmmoGrants(slot, item);
            if (!grants.isEmpty()) {
                for (var grant : grants.entrySet()) {
                    ServerEvents.giveItem(player, grant.getKey(), grant.getValue(), manager, false, true);
                }
                break;
            }
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.trial_given", item.toString()), false);
        return 1;
    }

    private static int guardSpawnerConfig(CommandContext<CommandSourceStack> ctx) {
        BlockPos pos = BlockPosArgument.getBlockPos(ctx, "pos");
        ResourceLocation entityType = ResourceLocationArgument.getId(ctx, "entityType");
        int delaySeconds = IntegerArgumentType.getInteger(ctx, "delaySeconds");
        GlobalPos gpos = GlobalPos.of(ctx.getSource().getLevel().dimension(), pos);
        LoadoutManager.get(ctx.getSource().getServer()).setGuardSpawnerConfig(gpos, entityType, delaySeconds);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_configured",
                entityType.toString(), delaySeconds), true);
        return 1;
    }

    private static int guardSpawnerAddItem(CommandContext<CommandSourceStack> ctx) {
        BlockPos pos = BlockPosArgument.getBlockPos(ctx, "pos");
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        GlobalPos gpos = GlobalPos.of(ctx.getSource().getLevel().dimension(), pos);
        LoadoutManager.get(ctx.getSource().getServer()).addGuardSpawnerItem(gpos, item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_item_added", item.toString()), true);
        return 1;
    }

    private static int guardSpawnerRemoveItem(CommandContext<CommandSourceStack> ctx) {
        BlockPos pos = BlockPosArgument.getBlockPos(ctx, "pos");
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        GlobalPos gpos = GlobalPos.of(ctx.getSource().getLevel().dimension(), pos);
        LoadoutManager.get(ctx.getSource().getServer()).removeGuardSpawnerItem(gpos, item);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_item_removed", item.toString()), true);
        return 1;
    }

    /** Stops every guard spawner's watch/respawn tick globally, without touching per-block config. Existing spawned guards are left alone - see {@link #guardSpawnerClear}. */
    private static int guardSpawnerPause(CommandContext<CommandSourceStack> ctx) {
        LoadoutManager.get(ctx.getSource().getServer()).setGuardSpawningPaused(true);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_paused"), true);
        return 1;
    }

    private static int guardSpawnerResume(CommandContext<CommandSourceStack> ctx) {
        LoadoutManager.get(ctx.getSource().getServer()).setGuardSpawningPaused(false);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_resumed"), true);
        return 1;
    }

    /** Despawns every loaded entity any guard spawner has ever spawned (identified by its tag), everywhere, and resets guard ownership so spawners respawn after their delay (a living guard in an unloaded chunk isn't discarded and may end up duplicated). Doesn't pause or otherwise change spawner config - pair with {@code /class guardspawner pause} first if they shouldn't just come back. */
    private static int guardSpawnerClear(CommandContext<CommandSourceStack> ctx) {
        int removed = ServerEvents.clearGuardSpawnerEntities(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_cleared", removed), true);
        return 1;
    }

    /** Creates a new template (id minted client-side, like presets) or renames/reconfigures an existing one - its item list is untouched here, see {@link #guardSpawnerTemplateAddItem}/{@link #guardSpawnerTemplateRemoveItem}. */
    private static int guardSpawnerTemplateSave(CommandContext<CommandSourceStack> ctx) {
        UUID id = UuidArgument.getUuid(ctx, "id");
        ResourceLocation entityType = ResourceLocationArgument.getId(ctx, "entityType");
        int delaySeconds = IntegerArgumentType.getInteger(ctx, "delaySeconds");
        String name = StringArgumentType.getString(ctx, "name");
        LoadoutManager.get(ctx.getSource().getServer()).saveGuardSpawnerTemplate(id, name, entityType, delaySeconds);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_template_saved", name), true);
        return 1;
    }

    private static int guardSpawnerTemplateAddItem(CommandContext<CommandSourceStack> ctx) {
        UUID id = UuidArgument.getUuid(ctx, "id");
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).addGuardSpawnerTemplateItem(id, item);
        return 1;
    }

    private static int guardSpawnerTemplateRemoveItem(CommandContext<CommandSourceStack> ctx) {
        UUID id = UuidArgument.getUuid(ctx, "id");
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager.get(ctx.getSource().getServer()).removeGuardSpawnerTemplateItem(id, item);
        return 1;
    }

    private static int guardSpawnerTemplateDelete(CommandContext<CommandSourceStack> ctx) {
        UUID id = UuidArgument.getUuid(ctx, "id");
        boolean removed = LoadoutManager.get(ctx.getSource().getServer()).deleteGuardSpawnerTemplate(id);
        if (removed) {
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_template_deleted"), true);
        }
        return 1;
    }

    /** Overwrites the spawner block at {@code pos} with a saved template's entity/delay/items wholesale. */
    private static int guardSpawnerTemplateApply(CommandContext<CommandSourceStack> ctx) {
        BlockPos pos = BlockPosArgument.getBlockPos(ctx, "pos");
        UUID id = UuidArgument.getUuid(ctx, "id");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        GuardSpawnerTemplate template = manager.getGuardSpawnerTemplate(id);
        if (template == null) {
            return fail(ctx, "classloadout.msg.guardspawner_template_not_found");
        }
        GlobalPos gpos = GlobalPos.of(ctx.getSource().getLevel().dimension(), pos);
        manager.applyGuardSpawnerTemplate(gpos, template);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_template_applied", template.name()), true);
        return 1;
    }

    /**
     * Player self-service: assigns (or, with minecraft:air, clears) one slot
     * of their own loadout. The item must be on that slot's OP-curated
     * whitelist - this is the actual enforcement, not just the GUI filter.
     * If the item has a shop price (see {@code LoadoutManager#canEquip}), the
     * player must have already bought it via {@code /class buy} too - a
     * second, independent OP-curated gate on top of the whitelist.
     * Fails if an OP has locked this slot via {@code force assign} (see
     * {@code LoadoutManager#isLocked}) - it stays fixed to whatever the OP
     * set until they free it. {@code immediate} equips the change into the
     * hotbar right away (the regular loadout station); with {@code false}
     * (the "defer" command variant, sent by the deferred loadout locker)
     * only the saved data changes and the hotbar is left alone until the
     * next respawn.
     */
    private static int assign(CommandContext<CommandSourceStack> ctx, boolean immediate, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ResourceLocation item = noneIfAir(ResourceLocationArgument.getId(ctx, "item"));
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        if (manager.isLocked(player.getUUID(), slot)) {
            return fail(ctx, "classloadout.msg.slot_locked",
                    Component.translatable("classloadout.gui.slot_" + slot.key()));
        }
        if (ammoBox && (ItemResolver.isAmmoBox(item, manager.getItemVariants())
                || ItemResolver.isAmmoBox(manager.getPersonalLoadout(player.getUUID()) == null ? null
                        : manager.getPersonalLoadout(player.getUUID()).get(slot), manager.getItemVariants()))) {
            return fail(ctx, "classloadout.msg.ammo_box_slot_locked");
        }
        if (item != null && !manager.isWhitelisted(slot, item)) {
            return fail(ctx, "classloadout.msg.not_whitelisted", item.toString());
        }
        if (item != null && !manager.canEquip(player.getUUID(), item)) {
            return fail(ctx, "classloadout.msg.not_purchased", item.toString());
        }
        manager.setSlot(ctx.getSource().getServer(), player, slot, item);
        if (immediate) {
            ServerEvents.equipLoadout(player, ammoBox);
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.slot_set",
                Component.translatable("classloadout.gui.slot_" + slot.key())), false);
        return 1;
    }

    /**
     * Applies a preset to the player's own loadout as a starting point (they can keep tweaking
     * individual slots afterward). Any slot the player has locked (see {@code
     * LoadoutManager#isLocked}) keeps its OP-forced value instead of taking the preset's. See
     * {@link #assign} for {@code immediate}.
     */
    private static int select(CommandContext<CommandSourceStack> ctx, boolean immediate, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        ClassDefinition def = manager.get(id);
        if (def == null) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        manager.applyPresetSelfService(ctx.getSource().getServer(), player, id, ammoBox);
        if (immediate) {
            ServerEvents.equipLoadout(player, ammoBox);
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.preset_applied", def.name()), false);
        return 1;
    }

    /**
     * OP-only: applies a preset onto another player's personal loadout and equips it
     * immediately (same {@link ServerEvents#equipLoadout(ServerPlayer)} path as the loadout
     * station - inventory clear and ammo grants included, per that method's own rules) without
     * the target needing to touch anything themselves. Unlike {@link #select}, there's no
     * {@code defer} variant here - a target picked by an OP has no "locker" use case.
     */
    private static int forceSelect(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Collection<ServerPlayer> targets = EntityArgument.getPlayers(ctx, "players");
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        ClassDefinition def = LoadoutManager.get(server).get(id);
        if (def == null) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        for (ServerPlayer target : targets) {
            applyForceSelect(server, target, def);
        }
        Component who = targets.size() == 1
                ? Component.literal(targets.iterator().next().getGameProfile().getName())
                : Component.translatable("classloadout.msg.force_assign_players", targets.size());
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.force_select_applied",
                def.name(), who), true);
        return targets.size();
    }

    /**
     * Also locks every slot the preset gives a value to (see {@code LoadoutManager#lockSlot}) -
     * the player can't self-service-change it back until an OP frees it. Locks before applying
     * the preset, not after - {@code applyPreset}'s own sync push needs the updated lock state
     * already in place to reach the client in the same packet.
     */
    private static void applyForceSelect(MinecraftServer server, ServerPlayer target, ClassDefinition def) {
        LoadoutManager manager = LoadoutManager.get(server);
        PersonalLoadout applied = PersonalLoadout.fromClass(def);
        for (LoadoutSlot slot : LoadoutSlot.values()) {
            if (applied.get(slot) != null) {
                manager.lockSlot(target.getUUID(), slot);
            }
        }
        manager.applyPreset(server, target, def.id());
        ServerEvents.equipLoadout(target);
        target.sendSystemMessage(Component.translatable("classloadout.msg.force_select_notice", def.name()));
    }

    /**
     * OP-only: force-sets a single slot of another player's loadout and equips it immediately -
     * the single-slot counterpart to {@link #forceSelect}, for touching up one item (e.g. just
     * the helmet) without overwriting the rest of their loadout with a whole preset. Bypasses
     * that slot's whitelist, same as {@link #forceSelect}/presets in general - an OP action, not
     * player self-service, so the whitelist (which exists to constrain the self-service picker)
     * doesn't apply here either.
     */
    private static int forceAssign(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Collection<ServerPlayer> targets = EntityArgument.getPlayers(ctx, "players");
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ResourceLocation item = noneIfAir(ResourceLocationArgument.getId(ctx, "item"));
        MinecraftServer server = ctx.getSource().getServer();
        for (ServerPlayer target : targets) {
            applyForceAssign(server, target, slot, item);
        }
        Component slotName = Component.translatable("classloadout.gui.slot_" + slot.key());
        Component who = targets.size() == 1
                ? Component.literal(targets.iterator().next().getGameProfile().getName())
                : Component.translatable("classloadout.msg.force_assign_players", targets.size());
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.force_assign_applied",
                slotName, who), true);
        return targets.size();
    }

    /**
     * A non-air item locks the slot (see {@code LoadoutManager#lockSlot}) so the player can't
     * self-service-change it back; force-assigning {@code minecraft:air} to an already-locked
     * slot unlocks it instead - the intended way for an OP to free one back up. While the target
     * is on a team whose kit covers this slot, the change is deferred until they leave the team.
     */
    private static void applyForceAssign(MinecraftServer server, ServerPlayer target, LoadoutSlot slot,
            @Nullable ResourceLocation item) {
        LoadoutManager manager = LoadoutManager.get(server);
        // A slot currently owned by the player's team kit isn't touched - see LoadoutManager#deferToTeamKit.
        if (manager.deferToTeamKit(target.getUUID(), slot, item)) {
            return;
        }
        manager.forceSlot(server, target, slot, item);
        ServerEvents.equipLoadout(target);
        Component slotName = Component.translatable("classloadout.gui.slot_" + slot.key());
        target.sendSystemMessage(Component.translatable("classloadout.msg.force_assign_notice", slotName));
    }

    /** Sets (or, for {@code minecraft:air}, removes) one slot of a team's standard kit, then re-syncs that team's online members - see {@link TeamKits}. */
    private static int teamKitSet(CommandContext<CommandSourceStack> ctx) {
        String team = StringArgumentType.getString(ctx, "team");
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ResourceLocation item = noneIfAir(ResourceLocationArgument.getId(ctx, "item"));
        MinecraftServer server = ctx.getSource().getServer();
        LoadoutManager.get(server).setTeamKitSlot(team, slot, item);
        TeamKits.resync(server, team);
        Component slotName = Component.translatable("classloadout.gui.slot_" + slot.key());
        ctx.getSource().sendSuccess(() -> item == null
                ? Component.translatable("classloadout.msg.teamkit_removed", slotName, team)
                : Component.translatable("classloadout.msg.teamkit_set", slotName, team, item.toString()), true);
        return 1;
    }

    private static int teamKitClear(CommandContext<CommandSourceStack> ctx) {
        String team = StringArgumentType.getString(ctx, "team");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).clearTeamKit(team)) {
            return fail(ctx, "classloadout.msg.teamkit_none", team);
        }
        TeamKits.resync(server, team);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.teamkit_cleared", team), true);
        return 1;
    }

    private static int teamKitList(CommandContext<CommandSourceStack> ctx) {
        var kits = LoadoutManager.get(ctx.getSource().getServer()).getTeamKits();
        if (kits.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.teamkit_list_empty"), false);
            return 0;
        }
        kits.forEach((team, kit) -> {
            StringBuilder sb = new StringBuilder();
            kit.forEach((slot, item) -> sb.append(sb.length() == 0 ? "" : ", ").append(slot.key()).append('=').append(item));
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.teamkit_list_entry", team, sb.toString()), false);
        });
        return kits.size();
    }

    /** Ammo box "keep as is": re-equips the unchanged loadout, whose ammo grants act as the resupply. */
    private static int resupply(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!AmmoPackEntity.claimResupply(player)) {
            ctx.getSource().sendFailure(Component.translatable("classloadout.msg.ammo_box_no_session"));
            return 0;
        }
        ServerEvents.equipLoadout(player, true);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.ammo_box_resupplied"), false);
        return 1;
    }

    /** Locked slots (see {@code LoadoutManager#isLocked}) keep their OP-forced value instead of being wiped. See {@link #assign} for {@code immediate}. */
    private static int clear(CommandContext<CommandSourceStack> ctx, boolean immediate, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutManager.get(ctx.getSource().getServer()).clearPersonalLoadoutSelfService(ctx.getSource().getServer(), player, ammoBox);
        if (immediate) {
            ServerEvents.equipLoadout(player, ammoBox);
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.class_cleared"), false);
        return 1;
    }

    /** Self-service, no OP permission needed - snapshots the player's own current loadout as a new named preset, capped at {@code LoadoutManager#MAX_PERSONAL_PRESETS}. */
    private static int myPresetSave(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        String name = StringArgumentType.getString(ctx, "name");
        boolean saved = LoadoutManager.get(ctx.getSource().getServer())
                .savePersonalPreset(ctx.getSource().getServer(), player, name);
        if (!saved) {
            return fail(ctx, "classloadout.msg.mypreset_full", LoadoutManager.MAX_PERSONAL_PRESETS);
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.mypreset_saved", name), false);
        return 1;
    }

    /** Self-service: applies one of the player's own personal presets. Same {@code immediate}/{@code defer} split as {@link #select}. */
    private static int myPresetSelect(CommandContext<CommandSourceStack> ctx, boolean immediate, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).selectPersonalPreset(server, player, id, ammoBox)) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        if (immediate) {
            ServerEvents.equipLoadout(player, ammoBox);
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.mypreset_applied"), false);
        return 1;
    }

    private static int myPresetDelete(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).deletePersonalPreset(server, player, id)) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.mypreset_deleted"), false);
        return 1;
    }

    /**
     * Self-service, no OP permission needed - redeems any player's personal preset "code" (their
     * preset's own id, shown to them in {@link uk.iwaservice.classloadout.client.gui.LoadoutScreen}
     * as copyable text) into the caller's own shared-preset slot. The code's original owner isn't
     * looked up by name - anyone holding the code can redeem it, and doesn't need the owner online.
     */
    private static int myPresetReceive(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        LoadoutManager.ReceiveResult result = LoadoutManager.get(server).receiveSharedPreset(server, player, id);
        if (result == LoadoutManager.ReceiveResult.FULL) {
            return fail(ctx, "classloadout.msg.sharedpreset_full", LoadoutManager.MAX_SHARED_PRESETS);
        }
        if (result == LoadoutManager.ReceiveResult.NOT_FOUND) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.mypreset_received_self"), false);
        return 1;
    }

    /** Self-service: applies one of the player's own received shared presets. Same {@code immediate}/{@code defer} split as {@link #select}. */
    private static int myPresetSelectShared(CommandContext<CommandSourceStack> ctx, boolean immediate, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).selectSharedPreset(server, player, id, ammoBox)) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        if (immediate) {
            ServerEvents.equipLoadout(player, ammoBox);
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.mypreset_applied"), false);
        return 1;
    }

    private static int myPresetClearShared(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).clearSharedPreset(server, player, id)) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.mypreset_deleted"), false);
        return 1;
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String key, Object... args) {
        ctx.getSource().sendFailure(Component.translatable(key, args));
        return 0;
    }

    private ClassCommand() {}
}
