package uk.iwaservice.classloadout.client.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import uk.iwaservice.classloadout.client.LoadoutClientData;
import uk.iwaservice.classloadout.compat.TaczCompat;
import uk.iwaservice.classloadout.compat.tacz.TaczStatsPanel;
import uk.iwaservice.classloadout.loadout.LoadoutManager;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;
import uk.iwaservice.classloadout.loadout.ShopTrials;
import uk.iwaservice.classloadout.network.NetworkHandler;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** A player's attachments for the gun in one loadout slot: a row per type, "none" first. */
public class AttachmentScreen extends Screen {

    private static final int PAD = 8;
    private static final int HEADER_H = 22;
    private static final int LABEL_W = 70;
    private static final int CELL = 20;
    private static final int TABS_H = 18;

    /** {@code y} is relative to the unscrolled list top; a null id is the "none" cell. */
    private record Cell(String type, @Nullable ResourceLocation id, @Nullable ItemStack stack, int x, int y, boolean current,
            boolean locked, boolean stays) {}

    private record Label(Component text, int y) {}

    private final Screen returnTo;
    /** Both null while trying out a shop gun ({@link ShopTrials}): any part, no buying, no customs. */
    @Nullable
    private final LoadoutScreen parent;
    @Nullable
    private final LoadoutSlot slot;
    private final ResourceLocation gun;
    private final List<Cell> cells = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();
    private Component gunName = Component.empty();
    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int listTop;
    private int listHeight;
    private int scroll;
    private int maxScroll;
    private int dataRevision = -1;
    /** Kept while the game runs, so it stays on from gun to gun. */
    private static boolean showStats;
    /** No room beside the panel: the stats are drawn over the list instead. */
    private boolean statsOverList;

    AttachmentScreen(LoadoutScreen parent, LoadoutSlot slot, ResourceLocation gun) {
        super(Component.translatable("classloadout.gui.attach_title"));
        this.returnTo = parent;
        this.parent = parent;
        this.slot = slot;
        this.gun = gun;
    }

    /** For the trial copy of {@code gun} the player was just given. */
    AttachmentScreen(Screen returnTo, ResourceLocation gun) {
        super(Component.translatable("classloadout.gui.trial_title"));
        this.returnTo = returnTo;
        this.parent = null;
        this.slot = null;
        this.gun = gun;
    }

    /** True if at least one allowed attachment fits this gun. */
    static boolean hasChoices(ItemStack gunStack) {
        List<String> types = TaczCompat.attachmentTypes(gunStack);
        return LoadoutClientData.getAllowedAttachments().stream()
                .anyMatch(id -> types.stream().anyMatch(type -> TaczCompat.canAttach(gunStack, type, id)));
    }

    @Override
    public void onClose() {
        minecraft.setScreen(returnTo);
    }

    @Override
    protected void init() {
        dataRevision = LoadoutClientData.getRevision();
        // Same size with or without the stats, so that turning them on moves nothing.
        boolean beside = this.width >= 540;
        statsOverList = showStats && !beside;
        panelWidth = beside ? Math.max(220, Math.min(320, this.width - 2 * (TaczStatsPanel.WIDTH + 16))) : Math.min(320, this.width - 16);
        panelLeft = (this.width - panelWidth) / 2;
        cells.clear();
        labels.clear();
        ItemStack stack = LoadoutClientData.displayStack(gun);
        int perRow = (panelWidth - 2 * PAD - LABEL_W) / CELL;
        int y = 0;
        if (stack != null) {
            gunName = stack.getHoverName();
            Map<String, ResourceLocation> chosen = LoadoutClientData.getAttachments(gun);
            for (String type : TaczCompat.attachmentTypes(stack)) {
                ResourceLocation owned = chosen.get(LoadoutManager.OWNED + type);
                List<ResourceLocation> fitting = LoadoutClientData.getAllowedAttachments().stream()
                        .filter(id -> TaczCompat.canAttach(stack, type, id)).toList();
                ResourceLocation current = chosen.get(type);
                if (!fitting.contains(current)) {
                    current = null;
                }
                boolean waiting = slot != null && current != null && !LoadoutClientData.isUnlocked(stack, current);
                labels.add(new Label(Component.translatable("classloadout.gui.attachment_type." + type), y));
                int left = panelLeft + PAD + LABEL_W;
                cells.add(new Cell(type, null, null, left, y, current == null, false, false));
                for (int i = 0; i < fitting.size(); i++) {
                    ResourceLocation id = fitting.get(i);
                    int n = i + 1;
                    cells.add(new Cell(type, id, TaczCompat.buildAttachmentStack(id), left + n % perRow * CELL,
                            y + n / perRow * CELL, id.equals(current), slot != null && !LoadoutClientData.isUnlocked(stack, id),
                            waiting && id.equals(owned)));
                }
                y += (fitting.size() / perRow + 1) * CELL + 2;
            }
        }
        List<Cell> missing = cells.stream().filter(c -> c.current() && c.locked()).toList();
        long cost = missing.stream().mapToLong(c -> LoadoutClientData.getAttachmentPrice(c.id())).sum();
        // The unlock button gets its own row above share / receive / close.
        int chrome = HEADER_H + TABS_H + PAD + 4 + (missing.isEmpty() ? 20 : 44) + PAD;
        panelHeight = Math.min(chrome + (beside ? y : Math.max(y, 190)), this.height - 16);
        panelTop = (this.height - panelHeight) / 2;
        listTop = panelTop + HEADER_H + TABS_H + PAD;
        // The one in use saves itself on every change; the others keep theirs.
        int tabW = (panelWidth - 2 * PAD) / (LoadoutManager.MAX_CUSTOMS + 1);
        for (int i = 0; slot != null && i < LoadoutManager.MAX_CUSTOMS; i++) {
            int n = i;
            addRenderableWidget(FlatButton.tab(Component.translatable(LoadoutClientData.isCustomEmpty(gun, n)
                    ? "classloadout.gui.attach_custom_empty" : "classloadout.gui.attach_custom", n + 1),
                    b -> parent.command("class attach custom " + slot.key() + " " + (n + 1)),
                    panelLeft + PAD + n * tabW, panelTop + HEADER_H + 4, tabW, TABS_H, () -> LoadoutClientData.getActiveCustom(gun) == n));
        }
        addRenderableWidget(FlatButton.tab(Component.translatable("classloadout.gui.attach_stats"), b -> {
            showStats = !showStats;
            rebuildWidgets();
        }, panelLeft + PAD + LoadoutManager.MAX_CUSTOMS * tabW, panelTop + HEADER_H + 4, tabW, TABS_H, () -> showStats));
        listHeight = panelHeight - chrome;
        maxScroll = Math.max(0, y - listHeight);
        scroll = Math.min(scroll, maxScroll);
        int btnY = panelTop + panelHeight - PAD - 20;
        if (!missing.isEmpty()) {
            boolean affordable = cost <= LoadoutClientData.getPoints();
            FlatButton unlock = new FlatButton(Component.translatable("classloadout.gui.attach_unlock", missing.size(), cost)
                    .withStyle(affordable ? ChatFormatting.WHITE : ChatFormatting.RED),
                    b -> parent.command("class attach unlock " + slot.key()),
                    panelLeft + PAD, btnY - 24, panelWidth - 2 * PAD, 20);
            unlock.active = affordable;
            addRenderableWidget(unlock);
        }
        if (slot == null) {
            addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.close"), b -> onClose(),
                    panelLeft + PAD, btnY, panelWidth - 2 * PAD, 20));
            return;
        }
        boolean trial = minecraft.player != null && ShopTrials.canTrial(minecraft.player);
        int buttons = trial ? 4 : 3;
        int btnW = (panelWidth - 2 * PAD - 4 * (buttons - 1)) / buttons;
        if (trial) {
            addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.trial_button"),
                    b -> send("class trial " + gun), panelLeft + PAD + 2 * (btnW + 4), btnY, btnW, 20));
        }
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.attach_share"),
                b -> send("class attach share " + slot.key()), panelLeft + PAD, btnY, btnW, 20));
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.attach_receive"),
                b -> minecraft.setScreen(new ReceiveSharedPresetScreen(this,
                        Component.translatable("classloadout.gui.attach_receive"),
                        code -> parent.command("class attach receive " + code))),
                panelLeft + PAD + btnW + 4, btnY, btnW, 20));
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.close"), b -> onClose(),
                panelLeft + PAD + (buttons - 1) * (btnW + 4), btnY, btnW, 20));
    }

    /** For actions that change nothing on the gun. */
    private void send(String cmd) {
        if (minecraft != null && minecraft.player != null) {
            NetworkHandler.sendPlayerAction(cmd);
        }
    }

    @Override
    public void tick() {
        if (dataRevision == LoadoutClientData.getRevision()) {
            return;
        }
        if (slot != null && !gun.equals(LoadoutScreen.locFor(LoadoutClientData.getPersonal(), slot))) {
            onClose(); // an OP or a team kit changed the gun meanwhile
        } else {
            rebuildWidgets();
        }
    }

    @Nullable
    private Cell cellAt(double mx, double my) {
        if (statsOverList || my < listTop || my >= listTop + listHeight) {
            return null;
        }
        for (Cell c : cells) {
            int y = listTop + c.y() - scroll;
            if (mx >= c.x() && mx < c.x() + CELL && my >= y && my < y + CELL) {
                return c;
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        Cell c = button == 0 ? cellAt(mx, my) : null;
        if (c == null) {
            return super.mouseClicked(mx, my, button);
        }
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        String part = c.type() + " " + (c.id() == null ? "minecraft:air" : c.id());
        if (slot == null) {
            send("class trial " + gun + " " + part);
        } else {
            parent.command("class attach " + slot.key() + " " + part);
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) (delta * CELL)));
        return true;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(graphics);
        graphics.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + panelHeight, 0xF0101418);
        FlatButton.drawBrackets(graphics, panelLeft, panelTop, panelWidth, panelHeight);
        graphics.fill(panelLeft, panelTop + HEADER_H, panelLeft + panelWidth, panelTop + HEADER_H + 1, FlatButton.COLOR_CARD_LINE);
        String heading = this.title.getString() + " - " + gunName.getString();
        Component points = Component.translatable("classloadout.gui.shop_balance", LoadoutClientData.getPoints());
        int pointsX = panelLeft + panelWidth - PAD - this.font.width(points);
        graphics.drawString(this.font, points, pointsX, panelTop + 7, FlatButton.COLOR_TEXT);
        graphics.drawString(this.font, this.font.plainSubstrByWidth(heading, pointsX - panelLeft - 2 * PAD),
                panelLeft + PAD, panelTop + 7, FlatButton.COLOR_TEXT_DIM);
        graphics.enableScissor(panelLeft, listTop, panelLeft + panelWidth, listTop + listHeight);
        for (Label l : labels) {
            graphics.drawString(this.font, this.font.plainSubstrByWidth(l.text().getString(), LABEL_W - 4),
                    panelLeft + PAD, listTop + l.y() - scroll + 6, FlatButton.COLOR_TEXT);
        }
        Cell hovered = cellAt(mouseX, mouseY);
        for (Cell c : cells) {
            int y = listTop + c.y() - scroll;
            FlatButton.drawCardFrame(graphics, c.x(), y, CELL, CELL, c == hovered);
            if (c.current() || c.stays()) { // stays: on the gun until the locked choice is bought
                graphics.renderOutline(c.x(), y, CELL, CELL, c.locked() ? 0xFFFFAA00 : 0xFF55FF55);
            }
            if (c.stack() != null) {
                graphics.renderItem(c.stack(), c.x() + 2, y + 2);
            } else {
                graphics.drawCenteredString(this.font, "-", c.x() + CELL / 2, y + 6, FlatButton.COLOR_TEXT_DIM);
            }
            if (c.locked()) {
                // Above the item icon: dim it and draw a small padlock in the corner.
                graphics.pose().pushPose();
                graphics.pose().translate(0, 0, 200);
                graphics.fill(c.x() + 1, y + 1, c.x() + CELL - 1, y + CELL - 1, 0x90000000);
                graphics.renderOutline(c.x() + 13, y + 10, 5, 5, 0xFFFFD040);
                graphics.fill(c.x() + 12, y + 13, c.x() + 19, y + 18, 0xFFFFD040);
                graphics.pose().popPose();
            }
        }
        graphics.disableScissor();
        super.render(graphics, mouseX, mouseY, partialTick);
        if (showStats) {
            drawStats(graphics, hovered);
        }
        if (hovered != null) {
            List<Component> lines = new ArrayList<>();
            lines.add(hovered.stack() != null ? hovered.stack().getHoverName()
                    : Component.translatable("classloadout.gui.attach_none"));
            int price = hovered.id() == null ? 0 : LoadoutClientData.getAttachmentPrice(hovered.id());
            if (price > 0) {
                lines.add(!LoadoutClientData.isUnlocked(LoadoutClientData.displayStack(gun), hovered.id()) ? Component.translatable("classloadout.gui.attach_price", price)
                        : Component.translatable("classloadout.gui.attach_unlocked"));
            }
            graphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
        }
    }

    /** Drawn by render() instead, so the default blur never covers the panel. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
    }

    // Direct use of a TACZ class is safe: this screen only opens for a TACZ gun.
    /** The gun as chosen (locked parts too, to compare before buying), with the hovered part tried on. */
    private void drawStats(GuiGraphics graphics, @Nullable Cell hovered) {
        ItemStack stack = LoadoutClientData.displayStack(gun);
        if (stack == null) {
            return;
        }
        stack = stack.copy();
        Map<String, ResourceLocation> parts = new HashMap<>(LoadoutClientData.getAttachments(gun));
        if (hovered != null) {
            if (hovered.id() == null) {
                parts.remove(hovered.type());
            } else {
                parts.put(hovered.type(), hovered.id());
            }
        }
        TaczCompat.applyAttachments(stack, parts, new HashSet<>(LoadoutClientData.getAllowedAttachments()));
        if (!statsOverList) {
            TaczStatsPanel.draw(graphics, stack, 8, 8, panelLeft - 16, this.height - 16);
            return;
        }
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 300); // above the item icons
        graphics.fill(panelLeft + 1, listTop, panelLeft + panelWidth - 1, listTop + listHeight, 0xFF101418);
        TaczStatsPanel.draw(graphics, stack, panelLeft + PAD, listTop, panelWidth - 2 * PAD, listHeight);
        graphics.pose().popPose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
