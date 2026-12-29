package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import uk.iwaservice.classloadout.client.GuiBlurFix;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import uk.iwaservice.classloadout.client.LoadoutClientData;
import uk.iwaservice.classloadout.loadout.GuardSpawnerTemplate;
import uk.iwaservice.classloadout.compat.ItemZoomerCompat;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * OP-only screen for configuring one guard spawner block: the entity type
 * to (re)spawn, the respawn delay in seconds, and which items are inserted
 * into the spawned entity's item-handler capability (see
 * {@code ServerEvents#tickGuardSpawners}). Opened by right-clicking a
 * {@code GuardSpawnerBlock}; unlike the other OP editors this one's data
 * isn't broadcast to every client, so the fields below are seeded once from
 * {@code OpenGuardSpawnerEditorPacket} and then updated optimistically as
 * the OP edits - every mutation here is OP-gated server-side too, so an
 * optimistic update can't drift from reality in practice.
 *
 * <p>The **Templates** button opens {@link GuardSpawnerTemplateScreen}, which
 * lets an OP save this spawner's config under a name and apply any saved
 * template to another spawner later - so several spawners can share a setup
 * without retyping it each time. That screen reaches back into this one's
 * package-private {@link #parseFields()}/{@link #applyTemplate} rather than
 * duplicating field state, since the "currently typed but not yet Saved"
 * values only exist here (this screen's data isn't broadcast, so there's
 * nowhere else to read them from).
 */
public class GuardSpawnerEditorScreen extends Screen {
    private int savedBlur = -1;

    @Override
    public void removed() {
        if (savedBlur >= 0) {
            GuiBlurFix.restore(savedBlur);
            savedBlur = -1;
        }
        super.removed();
    }


    /** One spawner's config as currently shown in the fields/grid - used both to validate before {@link #saveConfig} and as the payload {@link GuardSpawnerTemplateScreen} saves under a name. */
    record ParsedConfig(ResourceLocation entityType, int delaySeconds, List<ResourceLocation> items) {}

    private static final int PAD = 10;
    private static final int HEADER_H = 24;
    private static final int FIELD_H = 20;
    private static final int SEARCH_H = 20;
    private static final int CELL = 20;
    private static final int COLS = 9;
    private static final int ICON = 16;

    private static final int COLOR_PANEL_BG = 0xF4222222;
    private static final int COLOR_HEADER_BG = 0xFF1F2333;
    private static final int COLOR_OUTLINE = 0xFF454A66;
    private static final int COLOR_HOVER = 0x60FFFFFF;

    private final BlockPos pos;
    @Nullable
    private ResourceLocation entityType;
    private int delaySeconds;
    private final List<ResourceLocation> items;
    /** This client's local copy of the template roster - mutated optimistically by {@link GuardSpawnerTemplateScreen}, same pattern as {@link #items} above. */
    private final List<GuardSpawnerTemplate> templates;

    private List<ResourceLocation> allItems = List.of();
    private List<ResourceLocation> shown = List.of();
    private EditBox entityTypeBox;
    private EditBox delayBox;
    private EditBox search;

    private static final int ROW_H = 11;
    private static final int MAX_CANDIDATES = 6;
    private static List<String> allEntityIds;
    private final List<String> entityCandidates = new ArrayList<>();

    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int gridLeft;
    private int gridTop;
    private int gridHeight;
    private int scrollOffset;
    private int maxScroll;

    public GuardSpawnerEditorScreen(BlockPos pos, @Nullable ResourceLocation entityType, int delaySeconds,
            List<ResourceLocation> items, List<GuardSpawnerTemplate> templates) {
        super(Component.translatable("classloadout.gui.guardspawner_editor_title"));
        this.pos = pos;
        this.entityType = entityType;
        this.delaySeconds = delaySeconds;
        this.items = new ArrayList<>(items);
        this.templates = new ArrayList<>(templates);
    }

    @Override
    protected void init() {
        if (savedBlur < 0) savedBlur = GuiBlurFix.suppress();
        panelWidth = Math.max(PAD * 2 + COLS * CELL, 260);
        panelHeight = Math.min(364, this.height - 32);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;

        if (allItems.isEmpty()) {
            allItems = ItemCatalog.all();
        }

        // The way the OP is looking behind this screen.
        Component facing = Component.translatable("classloadout.gui.guardspawner_facing");
        int facingW = this.font.width(facing) + 12;
        addRenderableWidget(Button.builder(facing, b -> command("class guardspawner " + posArgs() + " facing"))
                .bounds(panelLeft + panelWidth - PAD - facingW, panelTop + 3, facingW, 18).build());

        int fieldsY = panelTop + HEADER_H + 6;
        int fieldWidth = (panelWidth - 2 * PAD - 4) / 2;

        String previousEntityType = entityTypeBox != null ? entityTypeBox.getValue()
                : (entityType == null ? "" : entityType.toString());
        entityTypeBox = new EditBox(this.font, panelLeft + PAD, fieldsY, fieldWidth, FIELD_H,
                Component.translatable("classloadout.gui.guardspawner_entity_type"));
        entityTypeBox.setHint(Component.translatable("classloadout.gui.guardspawner_entity_type"));
        entityTypeBox.setResponder(s -> refreshEntityCandidates());
        entityTypeBox.setValue(previousEntityType);
        refreshEntityCandidates();
        addRenderableWidget(entityTypeBox);

        String previousDelay = delayBox != null ? delayBox.getValue() : Integer.toString(delaySeconds);
        delayBox = new EditBox(this.font, panelLeft + PAD + fieldWidth + 4, fieldsY, fieldWidth, FIELD_H,
                Component.translatable("classloadout.gui.guardspawner_delay"));
        delayBox.setHint(Component.translatable("classloadout.gui.guardspawner_delay"));
        delayBox.setValue(previousDelay);
        addRenderableWidget(delayBox);

        int saveY = fieldsY + FIELD_H + 4;
        int half = (panelWidth - 2 * PAD - 4) / 2;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.guardspawner_save"), b -> saveConfig())
                .bounds(panelLeft + PAD, saveY, half, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.guardspawner_test"), b -> testSpawn())
                .bounds(panelLeft + PAD + half + 4, saveY, half, 20).build());

        int templatesY = saveY + 20 + 4;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.guardspawner_templates_button"),
                        b -> minecraft.setScreen(new GuardSpawnerTemplateScreen(this, templates)))
                .bounds(panelLeft + PAD, templatesY, panelWidth - 2 * PAD, 20).build());

        int searchY = templatesY + 20 + 6;
        String previousQuery = search != null ? search.getValue() : "";
        search = new EditBox(this.font, panelLeft + PAD, searchY, panelWidth - 2 * PAD, SEARCH_H,
                Component.translatable("classloadout.gui.item_search"));
        search.setHint(Component.translatable("classloadout.gui.item_search"));
        search.setValue(previousQuery);
        search.setResponder(s -> updateShown());
        addRenderableWidget(search);

        gridLeft = panelLeft + PAD;
        gridTop = searchY + SEARCH_H + 6;
        gridHeight = panelTop + panelHeight - PAD - 24 - gridTop;

        int closeWidth = (panelWidth - 2 * PAD - 4) * 2 / 3;
        int addHeldWidth = panelWidth - 2 * PAD - 4 - closeWidth;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.close"), b -> onClose())
                .bounds(panelLeft + PAD, panelTop + panelHeight - PAD - 20, closeWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.whitelist_add_held"),
                        b -> addHeldItem())
                .bounds(panelLeft + PAD + closeWidth + 4, panelTop + panelHeight - PAD - 20, addHeldWidth, 20).build());

        updateShown();
    }

    /** Parses the entity-type/delay fields (paired with the live item list), or null if either field is currently invalid - shared by {@link #saveConfig} and {@link GuardSpawnerTemplateScreen}'s "save as template". */
    @Nullable
    ParsedConfig parseFields() {
        String typeStr = entityTypeBox.getValue().trim();
        if (typeStr.isEmpty()) {
            return null;
        }
        int delay;
        try {
            delay = Math.max(1, Integer.parseInt(delayBox.getValue().trim()));
        } catch (NumberFormatException e) {
            return null;
        }
        return new ParsedConfig(ResourceLocation.parse(typeStr), delay, items);
    }

    private String posArgs() {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private void saveConfig() {
        ParsedConfig parsed = parseFields();
        if (parsed == null) {
            return;
        }
        entityType = parsed.entityType();
        delaySeconds = parsed.delaySeconds();
        command("class guardspawner " + posArgs() + " config " + entityType + " " + delaySeconds);
    }

    /** Saves what is typed and spawns it right away. */
    private void testSpawn() {
        if (parseFields() != null) {
            saveConfig();
            command("class guardspawner " + posArgs() + " test");
        }
    }

    /** Applies a saved template to this spawner: overwrites the entity type/delay fields and replaces this spawner's item list wholesale (remove every current item, then add every template item) via {@code /class guardspawner <pos> template}, a single command the server resolves against its own copy of the template. */
    void applyTemplate(GuardSpawnerTemplate template) {
        entityType = template.entityType();
        delaySeconds = template.delaySeconds();
        command("class guardspawner " + posArgs() + " template " + template.id());
        items.clear();
        items.addAll(template.items());
        this.init(this.minecraft, this.width, this.height);
    }

    /** Registers the OP's held item as a reusable variant and immediately adds it to this spawner's item list. */
    private void addHeldItem() {
        UUID id = UUID.randomUUID();
        command("class variant register " + id);
        ResourceLocation variant = ResourceLocation.fromNamespaceAndPath("classloadout", "variant_" + id);
        items.add(variant);
        command("class guardspawner " + posArgs() + " item add " + variant);
    }

    private void updateShown() {
        shown = ItemCatalog.search(allItems, search.getValue());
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

    private void refreshEntityCandidates() {
        entityCandidates.clear();
        if (allEntityIds == null) {
            allEntityIds = BuiltInRegistries.ENTITY_TYPE.keySet().stream().map(ResourceLocation::toString).sorted().toList();
        }
        String cur = entityTypeBox.getValue().trim().toLowerCase();
        if (!cur.isEmpty()) {
            List<String> prefix = new ArrayList<>();
            List<String> other = new ArrayList<>();
            for (String id : allEntityIds) {
                if (id.equals(cur)) {
                    continue;
                }
                if (id.startsWith(cur) || id.substring(id.indexOf(':') + 1).startsWith(cur)) {
                    prefix.add(id);
                } else if (id.contains(cur)) {
                    other.add(id);
                }
            }
            entityCandidates.addAll(prefix);
            entityCandidates.addAll(other);
            while (entityCandidates.size() > MAX_CANDIDATES) {
                entityCandidates.remove(entityCandidates.size() - 1);
            }
        }
        boolean ghost = !entityCandidates.isEmpty() && entityCandidates.get(0).startsWith(cur);
        entityTypeBox.setSuggestion(ghost ? entityCandidates.get(0).substring(cur.length()) : null);
    }

    private boolean dropdownVisible() {
        return entityTypeBox.isFocused() && !entityCandidates.isEmpty();
    }

    private int entityRowAt(double mx, double my) {
        if (!dropdownVisible()) {
            return -1;
        }
        int top = entityTypeBox.getY() + entityTypeBox.getHeight() + 1;
        if (mx < entityTypeBox.getX() || mx >= entityTypeBox.getX() + entityTypeBox.getWidth() || my < top) {
            return -1;
        }
        int i = (int) ((my - top) / ROW_H);
        return i < entityCandidates.size() ? i : -1;
    }

    private void pickEntity(String id) {
        entityTypeBox.setValue(id);
        entityTypeBox.moveCursorToEnd(false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int row = entityRowAt(mouseX, mouseY);
        if (row >= 0) {
            pickEntity(entityCandidates.get(row));
            setFocused(entityTypeBox);
            entityTypeBox.setFocused(true);
            return true;
        }
        if (HotbarBar.mouseClicked(minecraft, mouseX, mouseY)) {
            return true;
        }
        int index = cellIndexAt(mouseX, mouseY);
        if (index >= 0) {
            ResourceLocation item = shown.get(index);
            if (items.contains(item)) {
                items.remove(item);
                command("class guardspawner " + posArgs() + " item remove " + item);
            } else {
                items.add(item);
                command("class guardspawner " + posArgs() + " item add " + item);
            }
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
        if (keyCode == 258 && entityTypeBox.isFocused() && !entityCandidates.isEmpty()) {
            String cur = entityTypeBox.getValue().trim().toLowerCase();
            if (!cur.isEmpty() && entityCandidates.get(0).startsWith(cur)) {
                pickEntity(entityCandidates.get(0));
                return true;
            }
        }
        if (!search.isFocused() && !entityTypeBox.isFocused() && !delayBox.isFocused()
                && HotbarBar.keyPressed(minecraft, keyCode, scanCode)) {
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

        graphics.enableScissor(gridLeft, gridTop, gridLeft + COLS * CELL, gridTop + gridHeight);
        ItemStack hoveredStack = null;
        int hoveredX = 0;
        int hoveredY = 0;
        boolean hoveredIn = false;
        for (int index = 0; index < shown.size(); index++) {
            int col = index % COLS;
            int row = index / COLS;
            int x = gridLeft + col * CELL;
            int y = gridTop + row * CELL - scrollOffset;
            if (y + CELL <= gridTop || y >= gridTop + gridHeight) {
                continue;
            }
            ResourceLocation loc = shown.get(index);
            boolean inList = items.contains(loc);
            boolean hovered = mouseX >= x && mouseX < x + CELL && mouseY >= y && mouseY < y + CELL
                    && mouseY >= gridTop && mouseY < gridTop + gridHeight;
            if (inList) {
                graphics.fill(x, y, x + CELL, y + CELL, 0x4055AAFF);
                graphics.renderOutline(x, y, CELL, CELL, 0xFF55AAFF);
            }
            if (hovered) {
                graphics.fill(x, y, x + CELL, y + CELL, COLOR_HOVER);
            }
            ItemStack resolved = LoadoutClientData.displayStack(loc);
            ItemStack stack = resolved != null ? resolved : new ItemStack(Items.BARRIER);
            graphics.renderItem(stack, x + (CELL - ICON) / 2, y + (CELL - ICON) / 2);
            if (hovered) {
                hoveredStack = stack;
                hoveredX = mouseX;
                hoveredY = mouseY;
                hoveredIn = inList;
            }
        }
        graphics.disableScissor();

        ItemZoomerCompat.hover(this, hoveredStack, panelLeft, panelTop, panelWidth, panelHeight);
        if (hoveredStack != null) {
            Component name = hoveredStack.getHoverName().copy().append(hoveredIn
                    ? Component.translatable("classloadout.gui.guardspawner_item_on")
                    : Component.translatable("classloadout.gui.guardspawner_item_off"));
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

        if (dropdownVisible()) {
            int dx = entityTypeBox.getX();
            int dy = entityTypeBox.getY() + entityTypeBox.getHeight() + 1;
            int dw = entityTypeBox.getWidth();
            int hover = entityRowAt(mouseX, mouseY);
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 400);
            graphics.fill(dx - 1, dy - 1, dx + dw + 1, dy + entityCandidates.size() * ROW_H + 1, COLOR_OUTLINE);
            graphics.fill(dx, dy, dx + dw, dy + entityCandidates.size() * ROW_H, 0xF0202020);
            for (int i = 0; i < entityCandidates.size(); i++) {
                int ry = dy + i * ROW_H;
                if (i == hover) {
                    graphics.fill(dx, ry, dx + dw, ry + ROW_H, 0x20FFFFFF);
                }
                graphics.drawString(this.font, this.font.plainSubstrByWidth(entityCandidates.get(i), dw - 4), dx + 2, ry + 1,
                        i == hover ? 0xFFFFFFFF : 0xFFAAAAAA);
            }
            graphics.pose().popPose();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
