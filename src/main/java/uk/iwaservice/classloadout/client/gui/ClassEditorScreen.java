package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import uk.iwaservice.classloadout.client.GuiBlurFix;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import uk.iwaservice.classloadout.client.LoadoutClientData;
import uk.iwaservice.classloadout.compat.TaczCompat;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;
import uk.iwaservice.classloadout.network.LoadoutSyncPacket;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * OP-only class editor, opened exclusively via the {@link uk.iwaservice.classloadout.network.OpenClassEditorPacket}
 * that follows a successful {@code /class editor} command. Left column
 * lists existing classes (from {@link LoadoutClientData}); the right column
 * edits one class at a time in local "pending" state that is only committed
 * to the server, atomically, when Save is pressed.
 */
public class ClassEditorScreen extends Screen {
    private int savedBlur = -1;

    @Override
    public void removed() {
        if (savedBlur >= 0) {
            GuiBlurFix.restore(savedBlur);
            savedBlur = -1;
        }
        super.removed();
    }


    private static final int PAD = 10;
    /** Title bar only - the two nav button rows render below it (see {@link #contentTop}), not inside it, so the title text never shares space with a button. */
    private static final int HEADER_H = 24;
    private static final int LEFT_W = 150;
    private static final int ROW_H = 22;
    private static final int MAX_ROWS = 8;
    private static final int SLOT = 36;

    private static final int COLOR_PANEL_BG = 0xF4222222;
    private static final int COLOR_HEADER_BG = 0xFF1F2333;
    private static final int COLOR_OUTLINE = 0xFF454A66;
    private static final int COLOR_TEXT = 0xFFFFFF;
    private static final int COLOR_TEXT_DIM = 0xA0A8C0;
    private static final int COLOR_SLOT_BG = 0x60000000;

    private record RowInfo(LoadoutSyncPacket.Entry entry, int y) {}

    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    /** Where the left/right columns' content starts - below the title bar AND the two nav button rows (see {@link #init}). */
    private int contentTop;
    private int dataRevision = -1;

    private final List<RowInfo> listRows = new ArrayList<>();

    // --- pending edit state (only sent to the server on Save) ---
    private boolean editing;
    private boolean editingExisting;
    private UUID pendingId;
    private String pendingName = "";
    @Nullable
    private ResourceLocation pendingIcon;
    @Nullable
    private ResourceLocation pendingMain;
    @Nullable
    private ResourceLocation pendingSidearm;
    @Nullable
    private ResourceLocation pendingThrowable;
    @Nullable
    private ResourceLocation pendingGadget;
    @Nullable
    private ResourceLocation pendingGadget2;
    @Nullable
    private ResourceLocation pendingMelee;
    @Nullable
    private ResourceLocation pendingHelmet;
    @Nullable
    private ResourceLocation pendingChestplate;
    @Nullable
    private ResourceLocation pendingLeggings;
    @Nullable
    private ResourceLocation pendingBoots;

    private int iconX;
    private int iconY;
    private final int[] slotX = new int[6];
    private int slotY;
    private final int[] armorX = new int[4];
    private int armorY;
    private EditBox nameBox;

    public ClassEditorScreen() {
        super(Component.translatable("classloadout.gui.class_editor_title"));
    }

    @Override
    protected void init() {
        if (savedBlur < 0) savedBlur = GuiBlurFix.suppress();
        panelWidth = Math.min(520, this.width - 16);
        panelHeight = Math.min(412, this.height - 32);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;
        dataRevision = LoadoutClientData.getRevision();

        // Two rows of four nav buttons, evenly filling the panel width, below the title bar.
        int navGap = 4;
        int navW = (panelWidth - 2 * PAD - 3 * navGap) / 4;
        int navRow1Y = panelTop + HEADER_H + 4;
        int navRow2Y = navRow1Y + 20 + navGap;
        contentTop = navRow2Y + 20 + PAD;
        List<Button> nav = new ArrayList<>(List.of(
                navButton("protect_button", () -> minecraft.setScreen(new ProtectedItemsEditorScreen(this))),
                navButton("whitelist_button", () -> minecraft.setScreen(new WhitelistEditorScreen(this))),
                navButton("spawnkit_button", () -> minecraft.setScreen(new SpawnKitEditorScreen(this))),
                navButton("hammerblocks_button", () -> minecraft.setScreen(new HammerBlocksEditorScreen(this))),
                navButton("force_button", () -> minecraft.setScreen(new ForceLoadoutScreen(this))),
                navButton("price_button", () -> minecraft.setScreen(new PriceEditorScreen(this))),
                navButton("transfer_button", () -> command("class transfer"))));
        if (TaczCompat.isLoaded()) {
            nav.add(navButton("attachments_button", () -> minecraft.setScreen(new AttachmentsEditorScreen(this))));
        }
        for (int i = 0; i < nav.size(); i++) {
            Button button = nav.get(i);
            button.setX(panelLeft + PAD + i % 4 * (navW + navGap));
            button.setY(i < 4 ? navRow1Y : navRow2Y);
            button.setWidth(navW);
            addRenderableWidget(button);
        }

        // In the title bar: the two nav rows are full, a third would push the content down.
        Component usage = Component.translatable("classloadout.gui.usage_button");
        int usageW = this.font.width(usage) + 12;
        addRenderableWidget(Button.builder(usage, b -> command("class usage"))
                .bounds(panelLeft + panelWidth - PAD - usageW, panelTop + 4, usageW, 16).build());

        buildLeftColumn();
        if (editing) {
            buildRightColumn();
        }
    }

    @Override
    public void tick() {
        if (dataRevision != LoadoutClientData.getRevision()) {
            this.init(this.minecraft, this.width, this.height);
        }
    }

    /** Positioned by init(). */
    private Button navButton(String key, Runnable action) {
        return Button.builder(Component.translatable("classloadout.gui." + key), b -> action.run()).build();
    }

    private void buildLeftColumn() {
        listRows.clear();
        List<LoadoutSyncPacket.Entry> classes = LoadoutClientData.getClasses();
        int y = contentTop;
        int shown = Math.min(classes.size(), MAX_ROWS);
        for (int i = 0; i < shown; i++) {
            LoadoutSyncPacket.Entry entry = classes.get(i);
            listRows.add(new RowInfo(entry, y));
            int bx = panelLeft + LEFT_W - 2 * 40;
            addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.edit"),
                            b -> startEdit(entry))
                    .bounds(bx, y, 40, 18).build());
            addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.delete"),
                            b -> deleteClass(entry.id()))
                    .bounds(bx + 40, y, 40, 18).build());
            y += ROW_H;
        }
        y += 6;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.class_new"), b -> startNew())
                .bounds(panelLeft + PAD, y, LEFT_W - PAD, 20).build());
    }

    private void startNew() {
        editing = true;
        editingExisting = false;
        pendingId = UUID.randomUUID();
        pendingName = "";
        pendingIcon = null;
        pendingMain = null;
        pendingSidearm = null;
        pendingThrowable = null;
        pendingGadget = null;
        pendingGadget2 = null;
        pendingMelee = null;
        pendingHelmet = null;
        pendingChestplate = null;
        pendingLeggings = null;
        pendingBoots = null;
        this.init(this.minecraft, this.width, this.height);
    }

    private void startEdit(LoadoutSyncPacket.Entry entry) {
        editing = true;
        editingExisting = true;
        pendingId = entry.id();
        pendingName = entry.name();
        pendingIcon = entry.icon();
        pendingMain = entry.main();
        pendingSidearm = entry.sidearm();
        pendingThrowable = entry.throwable();
        pendingGadget = entry.gadget();
        pendingGadget2 = entry.gadget2();
        pendingMelee = entry.melee();
        pendingHelmet = entry.helmet();
        pendingChestplate = entry.chestplate();
        pendingLeggings = entry.leggings();
        pendingBoots = entry.boots();
        this.init(this.minecraft, this.width, this.height);
    }

    private void cancelEdit() {
        editing = false;
        this.init(this.minecraft, this.width, this.height);
    }

    private void deleteClass(UUID id) {
        command("class preset " + id + " delete");
        if (editing && id.equals(pendingId)) {
            editing = false;
        }
        this.init(this.minecraft, this.width, this.height);
    }

    /**
     * Sent as one command per field (name, then each of the ten slots) rather than a single
     * command carrying all of them - a held-item variant id is long enough (~58 chars) that
     * several of them plus the name in one command could exceed the 256-character limit vanilla
     * enforces on chat/command packets, disconnecting the client. See {@code ClassCommand
     * #saveName}/{@code #saveSlot}.
     */
    private void save() {
        if (pendingName.isBlank()) {
            return;
        }
        command("class preset " + pendingId + " name " + pendingName);
        command("class preset " + pendingId + " slot icon " + rl(pendingIcon));
        command("class preset " + pendingId + " slot main " + rl(pendingMain));
        command("class preset " + pendingId + " slot sidearm " + rl(pendingSidearm));
        command("class preset " + pendingId + " slot throwable " + rl(pendingThrowable));
        command("class preset " + pendingId + " slot gadget " + rl(pendingGadget));
        command("class preset " + pendingId + " slot gadget2 " + rl(pendingGadget2));
        command("class preset " + pendingId + " slot melee " + rl(pendingMelee));
        command("class preset " + pendingId + " slot helmet " + rl(pendingHelmet));
        command("class preset " + pendingId + " slot chestplate " + rl(pendingChestplate));
        command("class preset " + pendingId + " slot leggings " + rl(pendingLeggings));
        command("class preset " + pendingId + " slot boots " + rl(pendingBoots));
        editing = false;
        this.init(this.minecraft, this.width, this.height);
    }

    private static String rl(@Nullable ResourceLocation loc) {
        return loc == null ? "minecraft:air" : loc.toString();
    }

    private void buildRightColumn() {
        int rightX = panelLeft + LEFT_W + PAD;
        int rightWidth = panelWidth - LEFT_W - 2 * PAD;
        int y = contentTop;

        nameBox = new EditBox(this.font, rightX, y, rightWidth, 18, Component.translatable("classloadout.gui.class_name"));
        nameBox.setMaxLength(32);
        nameBox.setValue(pendingName);
        nameBox.setResponder(s -> pendingName = s);
        addRenderableWidget(nameBox);
        y += 26;

        iconX = rightX;
        iconY = y;
        addRenderableWidget(slotButton(iconX, iconY, loc -> pendingIcon = loc, null));
        y += SLOT + 22;

        for (int i = 0; i < slotX.length; i++) {
            slotX[i] = rightX + i * (SLOT + 8);
        }
        slotY = y;
        addRenderableWidget(slotButton(slotX[0], slotY, loc -> pendingMain = loc, LoadoutClientData.getWhitelist(LoadoutSlot.MAIN)));
        addRenderableWidget(slotButton(slotX[1], slotY, loc -> pendingSidearm = loc, LoadoutClientData.getWhitelist(LoadoutSlot.SIDEARM)));
        addRenderableWidget(slotButton(slotX[2], slotY, loc -> pendingThrowable = loc, LoadoutClientData.getWhitelist(LoadoutSlot.THROWABLE)));
        addRenderableWidget(slotButton(slotX[3], slotY, loc -> pendingGadget = loc, LoadoutClientData.getWhitelist(LoadoutSlot.GADGET)));
        addRenderableWidget(slotButton(slotX[4], slotY, loc -> pendingGadget2 = loc, LoadoutClientData.getWhitelist(LoadoutSlot.GADGET2)));
        addRenderableWidget(slotButton(slotX[5], slotY, loc -> pendingMelee = loc, LoadoutClientData.getWhitelist(LoadoutSlot.MELEE)));
        y += SLOT + 22;

        for (int i = 0; i < armorX.length; i++) {
            armorX[i] = rightX + i * (SLOT + 8);
        }
        armorY = y;
        addRenderableWidget(slotButton(armorX[0], armorY, loc -> pendingHelmet = loc, LoadoutClientData.getWhitelist(LoadoutSlot.HELMET)));
        addRenderableWidget(slotButton(armorX[1], armorY, loc -> pendingChestplate = loc, LoadoutClientData.getWhitelist(LoadoutSlot.CHESTPLATE)));
        addRenderableWidget(slotButton(armorX[2], armorY, loc -> pendingLeggings = loc, LoadoutClientData.getWhitelist(LoadoutSlot.LEGGINGS)));
        addRenderableWidget(slotButton(armorX[3], armorY, loc -> pendingBoots = loc, LoadoutClientData.getWhitelist(LoadoutSlot.BOOTS)));
        y += SLOT + 30;

        int bw = (rightWidth - 8) / (editingExisting ? 3 : 2);
        int bx = rightX;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.save"), b -> save())
                .bounds(bx, y, bw, 20).build());
        bx += bw + 4;
        if (editingExisting) {
            addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.delete"),
                            b -> deleteClass(pendingId))
                    .bounds(bx, y, bw, 20).build());
            bx += bw + 4;
        }
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.cancel"), b -> cancelEdit())
                .bounds(bx, y, bw, 20).build());
    }

    /** {@code restrictTo} null means unrestricted (only used for the icon slot, which isn't a real loadout slot); the ten gear/armor slots pass that slot's whitelist so a preset can't be built from items players couldn't otherwise be assigned. */
    private Button slotButton(int x, int y, Consumer<ResourceLocation> setter, @Nullable List<ResourceLocation> restrictTo) {
        return Button.builder(Component.empty(), b -> minecraft.setScreen(new ItemPickerScreen(this,
                        loc -> setter.accept(isAir(loc) ? null : loc), restrictTo)))
                .bounds(x, y, SLOT, SLOT).build();
    }

    private static boolean isAir(ResourceLocation loc) {
        return "minecraft".equals(loc.getNamespace()) && "air".equals(loc.getPath());
    }

    private void command(String cmd) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand(cmd);
        }
    }

    // --- rendering ---

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(graphics);

        int l = panelLeft;
        int t = panelTop;
        int r = l + panelWidth;
        int b = t + panelHeight;
        graphics.fill(l - 1, t - 1, r + 1, b + 1, 0x90000000);
        graphics.fill(l, t, r, b, COLOR_PANEL_BG);
        graphics.fill(l, t, r, t + HEADER_H, COLOR_HEADER_BG);
        graphics.renderOutline(l - 1, t - 1, panelWidth + 2, panelHeight + 2, COLOR_OUTLINE);
        graphics.fill(l + LEFT_W, contentTop - PAD, l + LEFT_W + 1, b, COLOR_OUTLINE);
        graphics.drawString(this.font, this.title, l + PAD, t + 8, COLOR_TEXT);

        for (RowInfo row : listRows) {
            ResourceLocation icon = row.entry().icon();
            if (icon != null) {
                ItemStack stack = LoadoutClientData.displayStack(icon);
                if (stack != null) {
                    graphics.renderItem(stack, l + PAD, row.y() + 1);
                }
            }
            graphics.drawString(this.font, trim(row.entry().name(), 8), l + PAD + 18, row.y() + 5, COLOR_TEXT);
        }

        if (editing) {
            drawSlotIcon(graphics, iconX, iconY, pendingIcon, "classloadout.gui.slot_icon");
            drawSlotIcon(graphics, slotX[0], slotY, pendingMain, "classloadout.gui.slot_main");
            drawSlotIcon(graphics, slotX[1], slotY, pendingSidearm, "classloadout.gui.slot_sidearm");
            drawSlotIcon(graphics, slotX[2], slotY, pendingThrowable, "classloadout.gui.slot_throwable");
            drawSlotIcon(graphics, slotX[3], slotY, pendingGadget, "classloadout.gui.slot_gadget");
            drawSlotIcon(graphics, slotX[4], slotY, pendingGadget2, "classloadout.gui.slot_gadget2");
            drawSlotIcon(graphics, slotX[5], slotY, pendingMelee, "classloadout.gui.slot_melee");
            drawSlotIcon(graphics, armorX[0], armorY, pendingHelmet, "classloadout.gui.slot_helmet");
            drawSlotIcon(graphics, armorX[1], armorY, pendingChestplate, "classloadout.gui.slot_chestplate");
            drawSlotIcon(graphics, armorX[2], armorY, pendingLeggings, "classloadout.gui.slot_leggings");
            drawSlotIcon(graphics, armorX[3], armorY, pendingBoots, "classloadout.gui.slot_boots");
        } else {
            graphics.drawString(this.font, Component.translatable("classloadout.gui.class_editor_hint"),
                    l + LEFT_W + PAD, contentTop, COLOR_TEXT_DIM);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawSlotIcon(GuiGraphics graphics, int x, int y, @Nullable ResourceLocation loc, String labelKey) {
        graphics.fill(x, y, x + SLOT, y + SLOT, COLOR_SLOT_BG);
        if (loc != null) {
            ItemStack stack = LoadoutClientData.displayStack(loc);
            if (stack != null) {
                graphics.renderItem(stack, x + (SLOT - 16) / 2, y + (SLOT - 16) / 2);
            } else {
                graphics.drawCenteredString(this.font, "?", x + SLOT / 2, y + SLOT / 2 - 4, 0xFFFF5555);
            }
        }
        graphics.drawCenteredString(this.font, Component.translatable(labelKey), x + SLOT / 2, y + SLOT + 3, COLOR_TEXT_DIM);
    }

    private static String trim(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
