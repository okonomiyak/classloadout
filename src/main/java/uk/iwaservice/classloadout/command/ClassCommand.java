package uk.iwaservice.classloadout.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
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
import uk.iwaservice.classloadout.ModRegistry;
import uk.iwaservice.classloadout.ServerEvents;
import uk.iwaservice.classloadout.compat.TaczCompat;
import uk.iwaservice.classloadout.resupply.AmmoPackEntity;
import uk.iwaservice.classloadout.loadout.ClassDefinition;
import uk.iwaservice.classloadout.loadout.ConfigFiles;
import net.minecraft.world.level.block.state.BlockState;
import uk.iwaservice.classloadout.GuardSpawnerBlock;
import uk.iwaservice.classloadout.loadout.GuardSpawnerTemplate;
import uk.iwaservice.classloadout.loadout.LoadoutManager;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;
import uk.iwaservice.classloadout.loadout.PersonalLoadout;
import uk.iwaservice.classloadout.loadout.ShopTrials;
import uk.iwaservice.classloadout.loadout.TeamKits;
import uk.iwaservice.classloadout.network.NetworkHandler;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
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
 * actual enforcement boundary. Everything a normal player may do lives in
 * {@link #PLAYER_ACTIONS} and can't be typed; {@code /class} itself is OP-only.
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

    private static final SuggestionProvider<CommandSourceStack> CONFIG_FILES = (ctx, b) ->
            SharedSuggestionProvider.suggest(ConfigFiles.list(), b);

    private static final SuggestionProvider<CommandSourceStack> ALL_ATTACHMENTS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(TaczCompat.allAttachmentIds(), b);
    private static final SuggestionProvider<CommandSourceStack> ALLOWED_ATTACHMENTS = (ctx, b) ->
            SharedSuggestionProvider.suggestResource(mgr(ctx).getAllowedAttachments(), b);

    private static final SuggestionProvider<CommandSourceStack> ATTACHMENT_TYPES = (ctx, b) ->
            SharedSuggestionProvider.suggest(Stream.concat(Stream.of("all"), TaczCompat.ATTACHMENT_TYPES.stream()), b);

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

    /**
     * What any player may do, from the mod's own screens only: never registered as commands, so none of it can be typed.
     * Arrives through {@link uk.iwaservice.classloadout.network.PlayerActionPacket}.
     */
    private static final CommandDispatcher<CommandSourceStack> PLAYER_ACTIONS = new CommandDispatcher<>();

    static {
        PLAYER_ACTIONS.register(Commands.literal("class")
                .then(Commands.literal("buy")
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(ctx -> buy(ctx))))
                .then(Commands.literal("trial")
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(ctx -> trial(ctx, false))
                                .then(Commands.argument("type", StringArgumentType.word())
                                .then(Commands.argument("attachment", ResourceLocationArgument.id())
                                        .executes(ctx -> trial(ctx, true))))))
                .then(Commands.literal("random")
                        .executes(ctx -> random(ctx, false, false))
                        .then(Commands.literal("ammobox").executes(ctx -> random(ctx, true, false)))
                        .then(Commands.literal("undo")
                                .executes(ctx -> random(ctx, false, true))
                                .then(Commands.literal("ammobox").executes(ctx -> random(ctx, true, true)))))
                .then(Commands.literal("assign")
                        .then(Commands.argument("slot", StringArgumentType.word())
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(ctx -> assign(ctx, false))
                                .then(Commands.literal("ammobox").executes(ctx -> assign(ctx, true))))))
                .then(Commands.literal("attach")
                        .then(Commands.literal("unlock")
                                .then(Commands.argument("slot", StringArgumentType.word())
                                        .executes(ctx -> attachUnlock(ctx, false))
                                        .then(Commands.literal("ammobox").executes(ctx -> attachUnlock(ctx, true)))))
                        .then(Commands.literal("custom")
                                .then(Commands.argument("slot", StringArgumentType.word())
                                .then(Commands.argument("number", IntegerArgumentType.integer(1, LoadoutManager.MAX_CUSTOMS))
                                        .executes(ctx -> attachCustom(ctx, false))
                                        .then(Commands.literal("ammobox").executes(ctx -> attachCustom(ctx, true))))))
                        .then(Commands.literal("share")
                                .then(Commands.argument("slot", StringArgumentType.word())
                                        .executes(ctx -> attachShare(ctx))))
                        .then(Commands.literal("receive")
                                .then(Commands.argument("code", StringArgumentType.word())
                                        .executes(ctx -> attachReceive(ctx, false))
                                        .then(Commands.literal("ammobox").executes(ctx -> attachReceive(ctx, true)))))
                        .then(Commands.argument("slot", StringArgumentType.word())
                        .then(Commands.argument("type", StringArgumentType.word())
                        .then(Commands.argument("attachment", ResourceLocationArgument.id())
                                .executes(ctx -> attach(ctx, false))
                                .then(Commands.literal("ammobox").executes(ctx -> attach(ctx, true)))))))
                .then(Commands.literal("select")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(ctx -> select(ctx, false))
                                .then(Commands.literal("ammobox").executes(ctx -> select(ctx, true)))))
                .then(Commands.literal("equip")
                        .executes(ctx -> equip(ctx, false))
                        .then(Commands.literal("ammobox").executes(ctx -> equip(ctx, true))))
                .then(Commands.literal("resupply")
                        .then(Commands.literal("ammobox").executes(ctx -> resupply(ctx))))
                .then(Commands.literal("clear")
                        .executes(ctx -> clear(ctx, false))
                        .then(Commands.literal("ammobox").executes(ctx -> clear(ctx, true))))
                .then(Commands.literal("mypreset")
                        .then(Commands.literal("save")
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(ctx -> myPresetSave(ctx))))
                        .then(Commands.literal("select")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(ctx -> myPresetSelect(ctx, false))
                                        .then(Commands.literal("ammobox").executes(ctx -> myPresetSelect(ctx, true)))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(ctx -> myPresetDelete(ctx))))
                        .then(Commands.literal("receive")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(ctx -> myPresetReceive(ctx))))
                        .then(Commands.literal("shared")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .then(Commands.literal("select")
                                                .executes(ctx -> myPresetSelectShared(ctx, false))
                                                .then(Commands.literal("ammobox").executes(ctx -> myPresetSelectShared(ctx, true))))
                                        .then(Commands.literal("clear").executes(ctx -> myPresetClearShared(ctx)))))));
    }

    public static void runPlayerAction(ServerPlayer player, String action) {
        try {
            PLAYER_ACTIONS.execute(action, player.createCommandSourceStack());
        } catch (CommandSyntaxException e) {
            player.sendSystemMessage(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
        }
    }

    /** Players whose loadout changed since it was last put on. */
    private static final Set<UUID> CHANGED = new HashSet<>();

    /**
     * Sent once when the player leaves the mod's screens, so that trying things out there doesn't refill them each time.
     * Only where the screens offer it, the client's word isn't enough; else the change waits for the respawn.
     */
    private static int equip(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!CHANGED.remove(player.getUUID()) || player.isDeadOrDying()) {
            return 0; // the respawn equips anyway
        }
        boolean allowed = ammoBox ? AmmoPackEntity.claimResupply(player) : nearStation(player);
        if (allowed) {
            ServerEvents.equipLoadout(player, ammoBox);
        }
        player.displayClientMessage(Component.translatable(allowed ? "classloadout.msg.equipped" : "classloadout.msg.equip_later"), allowed);
        return 1;
    }

    private static boolean nearStation(ServerPlayer player) {
        return BlockPos.betweenClosedStream(player.getBoundingBox().inflate(8))
                .anyMatch(pos -> player.level().getBlockState(pos).is(ModRegistry.LOADOUT_STATION.get()));
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("class")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("export")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(ctx -> exportConfig(ctx))))
                .then(Commands.literal("import")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(CONFIG_FILES)
                                .executes(ctx -> importConfig(ctx))))
                .then(Commands.literal("transfer")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> transferScreen(ctx)))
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
                .then(Commands.literal("sale")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.literal("off").executes(ctx -> saleSet(ctx, 0, mgr(ctx).getSalePercent())))
                        .then(Commands.argument("count", IntegerArgumentType.integer(0))
                                .then(Commands.argument("percent", IntegerArgumentType.integer(1, 99))
                                        .executes(ctx -> saleSet(ctx, IntegerArgumentType.getInteger(ctx, "count"),
                                                IntegerArgumentType.getInteger(ctx, "percent"))))))
                .then(Commands.literal("usage")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> usageScreen(ctx))
                        .then(Commands.literal("reset").executes(ctx -> usageReset(ctx))))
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
                                .then(Commands.literal("facing").executes(ctx -> guardSpawnerFacing(ctx)))
                                .then(Commands.literal("test").executes(ctx -> guardSpawnerTest(ctx)))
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
                .then(Commands.literal("attachments")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> attachmentsEditor(ctx))
                        .then(Commands.literal("add")
                                .then(Commands.argument("id", ResourceLocationArgument.id()).suggests(ALL_ATTACHMENTS)
                                        .executes(ctx -> attachmentsAdd(ctx))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", ResourceLocationArgument.id()).suggests(ALLOWED_ATTACHMENTS)
                                        .executes(ctx -> attachmentsRemove(ctx))))
                        .then(Commands.literal("all").executes(ctx -> attachmentsSet(ctx, TaczCompat.allAttachmentIds())))
                        .then(Commands.literal("none").executes(ctx -> attachmentsSet(ctx, List.of())))
                        .then(Commands.literal("price")
                                .then(Commands.literal("type")
                                        .then(Commands.argument("type", StringArgumentType.word()).suggests(ATTACHMENT_TYPES)
                                        .then(Commands.argument("cost", IntegerArgumentType.integer(0))
                                                .executes(ctx -> attachmentsPriceType(ctx)))))
                                .then(Commands.argument("id", ResourceLocationArgument.id()).suggests(ALL_ATTACHMENTS)
                                .then(Commands.argument("cost", IntegerArgumentType.integer(0))
                                        .executes(ctx -> attachmentsPrice(ctx))))))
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
                    manager.getBuyPrice(item), manager.getPoints(player.getUUID()));
        };
    }

    /**
     * Player self-service: a free, marked copy of an unpurchased shop item (plus that slot's ammo
     * grants) while on one of {@code shop.trialTeams}; {@link ShopTrials#sweep} takes it back later.
     */
    /** {@code part}: also changes one part of the trial gun first; what it costs doesn't matter here. */
    private static int trial(CommandContext<CommandSourceStack> ctx, boolean part) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!ShopTrials.canTrial(player)) {
            return fail(ctx, "classloadout.msg.trial_range_only");
        }
        ResourceLocation item = ResourceLocationArgument.getId(ctx, "item");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        // Free items too, for trying unpaid parts on them.
        if (!manager.isUsable(item) || manager.getPrice(item) <= 0
                && Stream.of(LoadoutSlot.values()).noneMatch(slot -> manager.getWhitelist(slot).contains(item))) {
            return fail(ctx, "classloadout.msg.not_for_sale", item.toString());
        }
        ItemStack stack = ItemResolver.resolve(item, manager.getItemVariants());
        if (part) {
            if (!TaczCompat.isGun(stack)) {
                return fail(ctx, "classloadout.msg.not_a_gun");
            }
            String type = StringArgumentType.getString(ctx, "type");
            ResourceLocation attachment = noneIfAir(ResourceLocationArgument.getId(ctx, "attachment"));
            if (!partFits(ctx, manager, stack, type, attachment)) {
                return 0;
            }
            manager.setAttachment(ctx.getSource().getServer(), player, item, type, attachment);
            CHANGED.add(player.getUUID());
            ServerEvents.giveTrialGun(player, item, manager);
            return 1;
        }
        if (TaczCompat.isGun(stack)) {
            ServerEvents.giveTrialGun(player, item, manager);
        } else {
            ServerEvents.giveItem(player, item, 1, manager, false, true);
        }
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

    /** Turns the spawner the way the sender is looking (see {@link GuardSpawnerBlock#facing}). */
    private static int guardSpawnerFacing(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(ctx, "pos");
        BlockState state = ctx.getSource().getLevel().getBlockState(pos);
        if (!(state.getBlock() instanceof GuardSpawnerBlock)) {
            return fail(ctx, "classloadout.msg.guardspawner_none_here");
        }
        BlockState turned = GuardSpawnerBlock.facing(state, ctx.getSource().getRotation().y);
        ctx.getSource().getLevel().setBlockAndUpdate(pos, turned);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_facing",
                Math.round(GuardSpawnerBlock.yaw(turned))), true);
        return 1;
    }

    private static int guardSpawnerTest(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        String error = ServerEvents.testGuardSpawner(ctx.getSource().getLevel(), BlockPosArgument.getLoadedBlockPos(ctx, "pos"));
        if (error != null) {
            return fail(ctx, error);
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.guardspawner_tested"), true);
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
     * set until they free it. The change is only saved here,
     * see {@link #equip}.
     */
    private static int assign(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        ResourceLocation item = noneIfAir(ResourceLocationArgument.getId(ctx, "item"));
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        if (!mayChange(ctx, manager, player, slot, item, ammoBox)) {
            return 0;
        }
        manager.setSlot(ctx.getSource().getServer(), player, slot, item);
        return finishChange(player);
    }

    /** The restrictions on a player (re)choosing {@code item} for {@code slot}; sends the failure itself. Shared by assign and attach. */
    private static boolean mayChange(CommandContext<CommandSourceStack> ctx, LoadoutManager manager, ServerPlayer player,
            LoadoutSlot slot, @Nullable ResourceLocation item, boolean ammoBox) {
        if (manager.isLocked(player.getUUID(), slot)) {
            fail(ctx, "classloadout.msg.slot_locked",
                    Component.translatable("classloadout.gui.slot_" + slot.key()));
            return false;
        }
        if (ammoBox && (ItemResolver.isAmmoBox(item, manager.getItemVariants())
                || ItemResolver.isAmmoBox(manager.getPersonalLoadout(player.getUUID()) == null ? null
                        : manager.getPersonalLoadout(player.getUUID()).get(slot), manager.getItemVariants()))) {
            fail(ctx, "classloadout.msg.ammo_box_slot_locked");
            return false;
        }
        if (item != null && !ItemResolver.isAvailable(item, manager.getItemVariants())) {
            fail(ctx, "classloadout.msg.item_gone", item.toString());
            return false;
        }
        if (item != null && !manager.isWhitelisted(slot, item)) {
            fail(ctx, "classloadout.msg.not_whitelisted", item.toString());
            return false;
        }
        if (item != null && !manager.canEquip(player.getUUID(), item)) {
            fail(ctx, "classloadout.msg.not_purchased", item.toString());
            return false;
        }
        return true;
    }

    private static int random(CommandContext<CommandSourceStack> ctx, boolean ammoBox, boolean undo) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (undo) {
            mgr(ctx).undoRandom(ctx.getSource().getServer(), player, ammoBox);
        } else {
            mgr(ctx).randomSelfService(ctx.getSource().getServer(), player, ammoBox);
        }
        return finishChange(player);
    }

    /** Whether {@code part} (null = none) may go on {@code gun}; sends the failure itself. */
    private static boolean partFits(CommandContext<CommandSourceStack> ctx, LoadoutManager manager, ItemStack gun, String type,
            @Nullable ResourceLocation part) {
        if (part != null && !manager.getAllowedAttachments().contains(part)) {
            fail(ctx, "classloadout.msg.attachment_not_allowed", part.toString());
            return false;
        }
        if (part != null ? !TaczCompat.canAttach(gun, type, part) : !TaczCompat.attachmentTypes(gun).contains(type)) {
            fail(ctx, "classloadout.msg.attachment_incompatible");
            return false;
        }
        return true;
    }

    private static int finishChange(ServerPlayer player) {
        CHANGED.add(player.getUUID());
        return 1;
    }

    /**
     * Player self-service: puts an OP-allowed attachment on the gun in one of their own slots
     * (minecraft:air forgets the choice). Same restrictions and equip behaviour as {@link #assign}.
     */
    private static int attach(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        LoadoutManager manager = mgr(ctx);
        PersonalLoadout loadout = manager.getPersonalLoadout(player.getUUID());
        ResourceLocation gun = loadout == null ? null : loadout.get(slot);
        if (!mayChange(ctx, manager, player, slot, gun, ammoBox)) {
            return 0;
        }
        ItemStack stack = gun == null ? null : ItemResolver.resolve(gun, manager.getItemVariants());
        if (stack == null || !TaczCompat.isGun(stack)) {
            return fail(ctx, "classloadout.msg.not_a_gun");
        }
        String type = StringArgumentType.getString(ctx, "type");
        ResourceLocation item = noneIfAir(ResourceLocationArgument.getId(ctx, "attachment"));
        if (!partFits(ctx, manager, stack, type, item)) {
            return 0;
        }
        manager.setAttachment(ctx.getSource().getServer(), player, gun, type, item);
        return finishChange(player);
    }

    @Nullable
    private static ResourceLocation slotItem(LoadoutManager manager, ServerPlayer player, LoadoutSlot slot) {
        PersonalLoadout loadout = manager.getPersonalLoadout(player.getUUID());
        return loadout == null ? null : loadout.get(slot);
    }

    /** A fresh stack of the gun {@code id} stands for, or null if it isn't a gun. */
    @Nullable
    private static ItemStack gunStack(LoadoutManager manager, @Nullable ResourceLocation id) {
        ItemStack stack = id == null ? null : ItemResolver.resolve(id, manager.getItemVariants());
        return stack != null && TaczCompat.isGun(stack) ? stack : null;
    }

    /** Those of {@code chosen} the player still has to buy for this gun. */
    private static List<ResourceLocation> locked(LoadoutManager manager, ServerPlayer player, ItemStack gun,
            Map<String, ResourceLocation> chosen) {
        ResourceLocation gunId = ItemResolver.idOf(gun);
        return chosen.values().stream().filter(id -> !manager.isUnlocked(player.getUUID(), gunId, id)).toList();
    }

    /** Buys every chosen-but-locked attachment of the gun in {@code slot}, all or nothing. */
    private static int attachUnlock(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        LoadoutManager manager = mgr(ctx);
        ResourceLocation gun = slotItem(manager, player, slot);
        if (!mayChange(ctx, manager, player, slot, gun, ammoBox)) {
            return 0;
        }
        ItemStack stack = gunStack(manager, gun);
        if (stack == null) {
            return fail(ctx, "classloadout.msg.not_a_gun");
        }
        List<ResourceLocation> ids = locked(manager, player, stack,
                manager.usableAttachments(stack, manager.getAttachments(player.getUUID(), gun)));
        if (ids.isEmpty()) {
            return fail(ctx, "classloadout.msg.attach_nothing_to_unlock");
        }
        long cost = manager.attachmentCost(ids);
        if (!manager.unlockAttachments(ctx.getSource().getServer(), player, ItemResolver.idOf(stack), ids)) {
            return fail(ctx, "classloadout.msg.insufficient_funds", cost, manager.getPoints(player.getUUID()));
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.attach_unlocked",
                ids.size(), cost, manager.getPoints(player.getUUID())), false);
        return finishChange(player);
    }

    /** Switches the gun in {@code slot} to another of the player's saved customs. */
    private static int attachCustom(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        LoadoutManager manager = mgr(ctx);
        ResourceLocation gun = slotItem(manager, player, slot);
        if (!mayChange(ctx, manager, player, slot, gun, ammoBox)) {
            return 0;
        }
        if (gunStack(manager, gun) == null) {
            return fail(ctx, "classloadout.msg.not_a_gun");
        }
        manager.switchCustom(ctx.getSource().getServer(), player, gun, IntegerArgumentType.getInteger(ctx, "number") - 1);
        return finishChange(player);
    }

    /** Hands out a code for the customisation of the gun in {@code slot}, locked parts included. */
    private static int attachShare(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutSlot slot = parseSlot(ctx);
        if (slot == null) {
            return fail(ctx, "classloadout.msg.unknown_slot", StringArgumentType.getString(ctx, "slot"));
        }
        LoadoutManager manager = mgr(ctx);
        ResourceLocation gun = slotItem(manager, player, slot);
        ItemStack stack = gunStack(manager, gun);
        if (stack == null) {
            return fail(ctx, "classloadout.msg.not_a_gun");
        }
        Map<String, ResourceLocation> chosen = manager.usableAttachments(stack, manager.getAttachments(player.getUUID(), gun));
        if (chosen.isEmpty()) {
            return fail(ctx, "classloadout.msg.attach_share_empty");
        }
        String code = manager.shareAttachments(ItemResolver.idOf(stack), chosen);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.attach_shared", TaczCompat.gunName(stack), code)
                .withStyle(style -> style
                        .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, code))
                        .withColor(ChatFormatting.AQUA)), false);
        return 1;
    }

    /** Takes over someone's shared customisation for that gun; unlocks don't come with it. */
    private static int attachReceive(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutManager manager = mgr(ctx);
        String code = StringArgumentType.getString(ctx, "code").trim().toUpperCase(Locale.ROOT);
        LoadoutManager.AttachmentShare share = manager.getAttachmentShare(code);
        if (share == null) {
            return fail(ctx, "classloadout.msg.attach_unknown_code", code);
        }
        ItemStack plain = gunStack(manager, share.gun());
        if (plain == null) {
            return fail(ctx, "classloadout.msg.attach_receive_nothing");
        }
        // Choices are stored under the slot's own id, maybe a variant of the gun. A locked slot only if there is no other.
        LoadoutSlot slot = null;
        for (LoadoutSlot s : LoadoutSlot.values()) {
            ItemStack stack = gunStack(manager, slotItem(manager, player, s));
            if (stack != null && ItemResolver.idOf(stack).equals(share.gun())
                    && (slot == null || manager.isLocked(player.getUUID(), slot))) {
                slot = s;
            }
        }
        if (slot == null) {
            return fail(ctx, "classloadout.msg.attach_receive_no_gun", TaczCompat.gunName(plain));
        }
        ResourceLocation key = slotItem(manager, player, slot);
        if (!mayChange(ctx, manager, player, slot, key, ammoBox)) {
            return 0;
        }
        ItemStack gun = gunStack(manager, key);
        Map<String, ResourceLocation> chosen = manager.usableAttachments(gun, share.chosen());
        if (chosen.isEmpty()) {
            return fail(ctx, "classloadout.msg.attach_receive_nothing");
        }
        manager.setAttachments(ctx.getSource().getServer(), player, key, chosen);
        finishChange(player);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.attach_received", TaczCompat.gunName(gun)), false);
        List<ResourceLocation> missing = locked(manager, player, gun, chosen);
        if (!missing.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.attach_received_locked",
                    missing.size(), manager.attachmentCost(missing)), false);
        }
        return 1;
    }

    private static int attachmentsPrice(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "id");
        if (!TaczCompat.allAttachmentIds().contains(id)) {
            return fail(ctx, "classloadout.msg.unknown_attachment", id.toString());
        }
        int cost = IntegerArgumentType.getInteger(ctx, "cost");
        mgr(ctx).setAttachmentPrice(ctx.getSource().getServer(), id, cost);
        ctx.getSource().sendSuccess(() -> cost <= 0
                ? Component.translatable("classloadout.msg.attachment_price_cleared", id.toString())
                : Component.translatable("classloadout.msg.attachment_price_set", id.toString(), cost), true);
        return 1;
    }

    /** Prices (0 = clears) every known attachment of one type, or all of them. */
    private static int attachmentsPriceType(CommandContext<CommandSourceStack> ctx) {
        String type = StringArgumentType.getString(ctx, "type");
        if (!type.equals("all") && !TaczCompat.ATTACHMENT_TYPES.contains(type)) {
            return fail(ctx, "classloadout.msg.unknown_attachment_type", type);
        }
        int cost = IntegerArgumentType.getInteger(ctx, "cost");
        List<ResourceLocation> ids = TaczCompat.allAttachmentIds().stream()
                .filter(id -> type.equals("all") || type.equals(TaczCompat.attachmentType(id))).toList();
        mgr(ctx).setAttachmentPrices(ctx.getSource().getServer(), ids, cost);
        Component name = Component.translatable(type.equals("all")
                ? "classloadout.gui.category_all" : "classloadout.gui.attachment_type." + type);
        ctx.getSource().sendSuccess(() -> cost <= 0
                ? Component.translatable("classloadout.msg.attachment_type_price_cleared", ids.size(), name)
                : Component.translatable("classloadout.msg.attachment_type_price_set", ids.size(), name, cost), true);
        return ids.size();
    }

    private static int saleSet(CommandContext<CommandSourceStack> ctx, int count, int percent) {
        mgr(ctx).setSale(ctx.getSource().getServer(), count, percent);
        ctx.getSource().sendSuccess(() -> count <= 0 ? Component.translatable("classloadout.msg.sale_off")
                : Component.translatable("classloadout.msg.sale_set", count, percent), true);
        return 1;
    }

    private static int usageScreen(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenUsage(ctx.getSource().getPlayerOrException(), mgr(ctx).usageRows());
        return 1;
    }

    private static int usageReset(CommandContext<CommandSourceStack> ctx) {
        mgr(ctx).resetUsage();
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.usage_reset"), true);
        return 1;
    }

    private static int attachmentsEditor(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendOpenAttachmentsEditor(ctx.getSource().getPlayerOrException());
        return 1;
    }

    private static int attachmentsAdd(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "id");
        if (!TaczCompat.allAttachmentIds().contains(id)) {
            return fail(ctx, "classloadout.msg.unknown_attachment", id.toString());
        }
        mgr(ctx).addAllowedAttachment(ctx.getSource().getServer(), id);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.attachment_added", id.toString()), true);
        return 1;
    }

    private static int attachmentsRemove(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "id");
        mgr(ctx).removeAllowedAttachment(ctx.getSource().getServer(), id);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.attachment_removed", id.toString()), true);
        return 1;
    }

    private static int attachmentsSet(CommandContext<CommandSourceStack> ctx, List<ResourceLocation> ids) {
        mgr(ctx).setAllowedAttachments(ctx.getSource().getServer(), ids);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.attachments_set", ids.size()), true);
        return 1;
    }

    /**
     * Applies a preset to the player's own loadout as a starting point (they can keep tweaking
     * individual slots afterward). Any slot the player has locked (see {@code
     * LoadoutManager#isLocked}) keeps its OP-forced value instead of taking the preset's. See
     * {@link #equip} for when it is put on.
     */
    private static int select(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        LoadoutManager manager = LoadoutManager.get(ctx.getSource().getServer());
        ClassDefinition def = manager.get(id);
        if (def == null) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        manager.applyPresetSelfService(ctx.getSource().getServer(), player, id, ammoBox);
        CHANGED.add(player.getUUID());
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
        CHANGED.remove(player.getUUID());
        ServerEvents.equipLoadout(player, true);
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.ammo_box_resupplied"), false);
        return 1;
    }

    /** Locked slots (see {@code LoadoutManager#isLocked}) keep their OP-forced value instead of being wiped. See {@link #equip}. */
    private static int clear(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        LoadoutManager.get(ctx.getSource().getServer()).clearPersonalLoadoutSelfService(ctx.getSource().getServer(), player, ammoBox);
        CHANGED.add(player.getUUID());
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

    /** Self-service: applies one of the player's own personal presets. */
    private static int myPresetSelect(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).selectPersonalPreset(server, player, id, ammoBox)) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        CHANGED.add(player.getUUID());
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

    /** Self-service: applies one of the player's own received shared presets. */
    private static int myPresetSelectShared(CommandContext<CommandSourceStack> ctx, boolean ammoBox) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        UUID id = UuidArgument.getUuid(ctx, "id");
        MinecraftServer server = ctx.getSource().getServer();
        if (!LoadoutManager.get(server).selectSharedPreset(server, player, id, ammoBox)) {
            return fail(ctx, "classloadout.msg.class_not_found");
        }
        CHANGED.add(player.getUUID());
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

    private static int exportConfig(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        if (!ConfigFiles.isValidName(name)) {
            return fail(ctx, "classloadout.msg.bad_file_name");
        }
        boolean overwritten;
        try {
            overwritten = ConfigFiles.export(mgr(ctx), name);
        } catch (IOException e) {
            return fail(ctx, "classloadout.msg.export_failed", name, e.toString());
        }
        ctx.getSource().sendSuccess(() -> Component.translatable(
                overwritten ? "classloadout.msg.export_overwritten" : "classloadout.msg.exported", name), true);
        refreshTransferScreen(ctx);
        return 1;
    }

    private static int importConfig(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        if (!ConfigFiles.isValidName(name)) {
            return fail(ctx, "classloadout.msg.bad_file_name");
        }
        try {
            ConfigFiles.importFile(ctx.getSource().getServer(), name);
        } catch (Exception e) {
            return fail(ctx, "classloadout.msg.import_failed", name, String.valueOf(e.getMessage()));
        }
        ctx.getSource().sendSuccess(() -> Component.translatable("classloadout.msg.imported", name, ConfigFiles.BACKUP), true);
        refreshTransferScreen(ctx);
        return 1;
    }

    private static void refreshTransferScreen(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player != null) {
            NetworkHandler.sendTransferScreen(player, ConfigFiles.list(), false);
        }
    }

    private static int transferScreen(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        NetworkHandler.sendTransferScreen(ctx.getSource().getPlayerOrException(), ConfigFiles.list(), true);
        return 1;
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String key, Object... args) {
        ctx.getSource().sendFailure(Component.translatable(key, args));
        return 0;
    }

    private ClassCommand() {}
}
