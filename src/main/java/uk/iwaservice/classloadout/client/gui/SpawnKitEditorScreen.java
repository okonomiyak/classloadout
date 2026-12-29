package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import uk.iwaservice.classloadout.client.GuiBlurFix;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import uk.iwaservice.classloadout.ItemResolver;
import uk.iwaservice.classloadout.client.LoadoutClientData;
import uk.iwaservice.classloadout.compat.ItemZoomerCompat;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * OP-only screen for curating the spawn kit: item/count pairs given to
 * every player on every respawn, unconditionally (not tied to any loadout
 * slot or whitelist - see {@code ServerEvents}). Opened exclusively via
 * {@link uk.iwaservice.classloadout.network.OpenSpawnKitEditorPacket} that
 * follows a successful {@code /class spawnkit} command. Structurally the
 * same single global grid as {@link ProtectedItemsEditorScreen}: left-click
 * toggles an item in/out at a default count of 1, right-click opens
 * {@link SpawnKitCountScreen} to fine-tune the count.
 *
 * <p>Unlike the protected-items grid, item variants (OP-registered exact
 * held items) are left in the pool here: a spawn kit entry is resolved via
 * {@link ItemResolver} exactly like an ammo grant's item, so a variant id
 * works fine as a grant target.
 */
public class SpawnKitEditorScreen extends Screen {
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
    private static final int HEADER_H = 24;
    private static final int SEARCH_H = 20;
    private static final int CELL = 20;
    private static final int COLS = 9;
    private static final int ICON = 16;

    private static final int COLOR_PANEL_BG = 0xF4222222;
    private static final int COLOR_HEADER_BG = 0xFF1F2333;
    private static final int COLOR_OUTLINE = 0xFF454A66;
    private static final int COLOR_HOVER = 0x60FFFFFF;

    private List<ResourceLocation> allItems = List.of();
    private List<ResourceLocation> shown = List.of();
    private EditBox search;
    private boolean addedOnly;

    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int gridLeft;
    private int gridTop;
    private int gridHeight;
    private int scrollOffset;
    private int maxScroll;
    private int dataRevision = -1;

    @Nullable
    private final Screen parent;

    /** Opened directly by {@code /class spawnkit} - closing exits the GUI entirely (no parent to return to). */
    public SpawnKitEditorScreen() {
        this(null);
    }

    /** Opened via the class editor's nav bar - closing returns to {@code parent} instead of exiting. */
    public SpawnKitEditorScreen(@Nullable Screen parent) {
        super(Component.translatable("classloadout.gui.spawnkit_editor_title"));
        this.parent = parent;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    protected void init() {
        if (savedBlur < 0) savedBlur = GuiBlurFix.suppress();
        panelWidth = Math.max(PAD * 2 + COLS * CELL, 260);
        panelHeight = Math.min(280, this.height - 32);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;
        dataRevision = LoadoutClientData.getRevision();

        allItems = ItemCatalog.all(); // every time: a held item just added is a new entry

        int searchY = panelTop + HEADER_H + 6;
        String previousQuery = search != null ? search.getValue() : "";
        search = new EditBox(this.font, panelLeft + PAD, searchY,
                panelWidth - 2 * PAD - 88, SEARCH_H, Component.translatable("classloadout.gui.item_search"));
        search.setHint(Component.translatable("classloadout.gui.item_search"));
        search.setValue(previousQuery);
        search.setResponder(s -> updateShown());
        addRenderableWidget(search);
        int tabX = panelLeft + panelWidth - PAD - 84;
        addRenderableWidget(FlatButton.tab(Component.translatable("classloadout.gui.category_all"), b -> showAdded(false), tabX, searchY, 40, 20, () -> !addedOnly));
        addRenderableWidget(FlatButton.tab(Component.translatable("classloadout.gui.category_added"), b -> showAdded(true), tabX + 44, searchY, 40, 20, () -> addedOnly));

        gridLeft = panelLeft + PAD;
        gridTop = searchY + SEARCH_H + 6;
        gridHeight = panelTop + panelHeight - PAD - 24 - gridTop;

        int closeWidth = (panelWidth - 2 * PAD - 4) * 2 / 3;
        int addHeldWidth = panelWidth - 2 * PAD - 4 - closeWidth;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.close"), b -> onClose())
                .bounds(panelLeft + PAD, panelTop + panelHeight - PAD - 20, closeWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.whitelist_add_held"),
                        b -> { addHeldItem(); showAdded(true); })
                .bounds(panelLeft + PAD + closeWidth + 4, panelTop + panelHeight - PAD - 20, addHeldWidth, 20).build());

        updateShown();
    }

    /** Registers the OP's held item as a reusable variant and immediately adds it to the spawn kit at count 1 (fine-tune via right-click, same as any other entry). */
    private void addHeldItem() {
        UUID id = UUID.randomUUID();
        command("class variant register " + id);
        command("class spawnkit add classloadout:variant_" + id + " 1");
    }

    @Override
    public void tick() {
        if (dataRevision != LoadoutClientData.getRevision()) {
            this.init(this.minecraft, this.width, this.height);
        }
    }

    /** The "added" tab lists the saved entries themselves, so ones missing from the catalog (other mods' items) can be seen and removed too. */
    private void showAdded(boolean added) {
        addedOnly = added;
        scrollOffset = 0;
        updateShown();
    }

    private void updateShown() {
        shown = ItemCatalog.search(addedOnly ? LoadoutClientData.getSpawnKit().keySet().stream().sorted(java.util.Comparator.comparing(ResourceLocation::toString)).toList() : allItems, search.getValue());
        int rows = (shown.size() + COLS - 1) / COLS;
        int contentHeight = rows * CELL;
        maxScroll = Math.max(0, contentHeight - gridHeight);
        scrollOffset = Math.min(scrollOffset, maxScroll);
    }

    private int cellIndexAt(double mouseX, double mouseY) {
        if (mouseX < gridLeft || mouseX >= gridLeft + COLS * CELL || mouseY < gridTop || mouseY >= gridTop + gridHeight) {
            return -1;
        }
        int col = (int) ((mouseX - gridLeft) / CELL);
        int row = (int) ((mouseY - gridTop + scrollOffset) / CELL);
        int index = row * COLS + col;
        return index < shown.size() ? index : -1;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (HotbarBar.mouseClicked(minecraft, mouseX, mouseY)) {
            return true;
        }
        int index = cellIndexAt(mouseX, mouseY);
        if (index >= 0) {
            ResourceLocation item = shown.get(index);
            if (button == 1) {
                minecraft.setScreen(new SpawnKitCountScreen(this, item));
                return true;
            }
            boolean inKit = LoadoutClientData.getSpawnKit().containsKey(item);
            command("class spawnkit " + (inKit ? "remove " + item : "add " + item + " 1"));
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (maxScroll > 0) {
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - (int) (scrollY * CELL)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Don't hijack digit keys while the search box is focused.
        if (!search.isFocused() && HotbarBar.keyPressed(minecraft, keyCode, scanCode)) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
        graphics.drawString(this.font, this.title, l + PAD, t + 8, 0xFFFFFF);

        super.render(graphics, mouseX, mouseY, partialTick);

        Map<ResourceLocation, Integer> spawnKit = LoadoutClientData.getSpawnKit();

        graphics.enableScissor(gridLeft, gridTop, gridLeft + COLS * CELL, gridTop + gridHeight);
        ItemStack hoveredStack = null;
        int hoveredX = 0;
        int hoveredY = 0;
        Integer hoveredCount = null;
        for (int index = 0; index < shown.size(); index++) {
            int col = index % COLS;
            int row = index / COLS;
            int x = gridLeft + col * CELL;
            int y = gridTop + row * CELL - scrollOffset;
            if (y + CELL <= gridTop || y >= gridTop + gridHeight) {
                continue;
            }
            ResourceLocation loc = shown.get(index);
            Integer count = spawnKit.get(loc);
            boolean hovered = mouseX >= x && mouseX < x + CELL && mouseY >= y && mouseY < y + CELL
                    && mouseY >= gridTop && mouseY < gridTop + gridHeight;
            if (count != null) {
                graphics.fill(x, y, x + CELL, y + CELL, 0x4055AAFF);
                graphics.renderOutline(x, y, CELL, CELL, 0xFF55AAFF);
            }
            if (hovered) {
                graphics.fill(x, y, x + CELL, y + CELL, COLOR_HOVER);
            }
            ItemStack resolved = LoadoutClientData.displayStack(loc);
            ItemStack stack = resolved != null ? resolved : new ItemStack(Items.BARRIER);
            graphics.renderItem(stack, x + (CELL - ICON) / 2, y + (CELL - ICON) / 2);
            if (count != null) {
                Component countText = Component.literal(Integer.toString(count));
                graphics.drawString(this.font, countText, x + CELL - this.font.width(countText) - 1, y + CELL - 8,
                        0xFFFFFF, true);
            }
            if (hovered) {
                hoveredStack = stack;
                hoveredX = mouseX;
                hoveredY = mouseY;
                hoveredCount = count;
            }
        }
        graphics.disableScissor();

        ItemZoomerCompat.hover(this, hoveredStack, panelLeft, panelTop, panelWidth, panelHeight);
        if (hoveredStack != null) {
            Component name = hoveredStack.getHoverName().copy().append(hoveredCount != null
                    ? Component.translatable("classloadout.gui.spawnkit_on", hoveredCount)
                    : Component.translatable("classloadout.gui.spawnkit_off"));
            graphics.renderTooltip(this.font, name, hoveredX, hoveredY);
        }

        if (maxScroll > 0) {
            int trackX = gridLeft + COLS * CELL + 4;
            graphics.fill(trackX, gridTop, trackX + 2, gridTop + gridHeight, 0x40FFFFFF);
            int thumbHeight = Math.max(10, gridHeight * gridHeight / Math.max(1, gridHeight + maxScroll));
            int thumbY = gridTop + (gridHeight - thumbHeight) * scrollOffset / Math.max(1, maxScroll);
            graphics.fill(trackX, thumbY, trackX + 2, thumbY + thumbHeight, 0xB0FFFFFF);
        }

        HotbarBar.render(graphics, this.minecraft);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
