package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import uk.iwaservice.classloadout.client.LoadoutClientData;
import uk.iwaservice.classloadout.compat.TaczCompat;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** OP-only toggle grid of which TACZ attachments players may use, like {@link ProtectedItemsEditorScreen}. */
public class AttachmentsEditorScreen extends Screen {

    private static final int PAD = 10;
    private static final int HEADER_H = 24;
    private static final int CELL = 20;
    private static final int COLS = 12;

    @Nullable
    private final Screen parent;
    private final Map<ResourceLocation, ItemStack> all = new LinkedHashMap<>();
    private List<ResourceLocation> shown = List.of();
    private EditBox search;
    private boolean addedOnly;
    /** Type filter, one of {@link TaczCompat#ATTACHMENT_TYPES}; null = all. */
    @Nullable
    private String type;
    private final Map<ResourceLocation, String> types = new HashMap<>();
    private int dataRevision = -1;
    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int gridLeft;
    private int gridTop;
    private int gridHeight;
    private int scroll;
    private int maxScroll;

    public AttachmentsEditorScreen(@Nullable Screen parent) {
        super(Component.translatable("classloadout.gui.attachments_editor_title"));
        this.parent = parent;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    protected void init() {
        panelWidth = PAD * 2 + COLS * CELL + 6;
        panelHeight = Math.min(280, this.height - 16);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;

        if (all.isEmpty()) {
            for (ResourceLocation id : TaczCompat.allAttachmentIds()) {
                ItemStack stack = TaczCompat.buildAttachmentStack(id);
                if (stack != null) {
                    all.put(id, stack);
                    types.put(id, String.valueOf(TaczCompat.attachmentType(id)));
                }
            }
        }
        int searchY = panelTop + HEADER_H + 6;
        String typed = search != null ? search.getValue() : "";
        search = new EditBox(this.font, panelLeft + PAD, searchY, panelWidth - 2 * PAD - 88, 20,
                Component.translatable("classloadout.gui.item_search"));
        search.setHint(Component.translatable("classloadout.gui.item_search"));
        search.setValue(typed);
        search.setResponder(s -> updateShown());
        addRenderableWidget(search);
        int tabX = panelLeft + panelWidth - PAD - 84;
        addRenderableWidget(FlatButton.tab(Component.translatable("classloadout.gui.category_all"), b -> showAdded(false), tabX, searchY, 40, 20, () -> !addedOnly));
        addRenderableWidget(FlatButton.tab(Component.translatable("classloadout.gui.category_added"), b -> showAdded(true), tabX + 44, searchY, 40, 20, () -> addedOnly));

        // Type chips, wrapped to the panel.
        int cx = panelLeft + PAD;
        int cy = searchY + 24;
        List<String> chips = new ArrayList<>();
        chips.add(null);
        chips.addAll(TaczCompat.ATTACHMENT_TYPES);
        for (String t : chips) {
            Component label = typeName(t);
            int w = this.font.width(label) + 8;
            if (cx + w > panelLeft + panelWidth - PAD) {
                cx = panelLeft + PAD;
                cy += 14;
            }
            addRenderableWidget(FlatButton.tab(label, b -> {
                type = t;
                scroll = 0;
                init(minecraft, width, height);
            }, cx, cy, w, 14, () -> Objects.equals(type, t)));
            cx += w + 3;
        }

        // Prices the whole type, whatever the search shows - the label says so.
        Component priceLabel = type == null ? Component.translatable("classloadout.gui.attachments_price_all")
                : Component.translatable("classloadout.gui.attachments_price_type", typeName(type));
        int priceW = this.font.width(priceLabel) + 12;
        addRenderableWidget(new FlatButton(priceLabel, b -> minecraft.setScreen(new PriceCountScreen(this, priceLabel, 0,
                "class attachments price type " + (type == null ? "all" : type) + " ").confirmFirst()),
                panelLeft + panelWidth - PAD - priceW, panelTop + 4, priceW, 16));

        gridLeft = panelLeft + PAD;
        gridTop = cy + 18;
        int btnY = panelTop + panelHeight - PAD - 20;
        gridHeight = btnY - 4 - gridTop;

        int btnW = (panelWidth - 2 * PAD - 8) / 3;
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.attachments_all"),
                b -> command("class attachments all"), panelLeft + PAD, btnY, btnW, 20));
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.attachments_none"),
                b -> command("class attachments none"), panelLeft + PAD + btnW + 4, btnY, btnW, 20));
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.close"),
                b -> onClose(), panelLeft + PAD + 2 * (btnW + 4), btnY, btnW, 20));
        updateShown();
    }

    @Override
    public void tick() {
        if (dataRevision != LoadoutClientData.getRevision()) {
            updateShown();
        }
    }

    private static Component typeName(@Nullable String type) {
        return Component.translatable(type == null ? "classloadout.gui.category_all" : "classloadout.gui.attachment_type." + type);
    }

    private void showAdded(boolean added) {
        addedOnly = added;
        scroll = 0;
        updateShown();
    }

    private void updateShown() {
        dataRevision = LoadoutClientData.getRevision();
        List<ResourceLocation> allowed = LoadoutClientData.getAllowedAttachments();
        String q = search.getValue().trim().toLowerCase(Locale.ROOT);
        shown = all.keySet().stream()
                .filter(id -> !addedOnly || allowed.contains(id))
                .filter(id -> type == null || type.equals(types.get(id)))
                .filter(id -> id.toString().contains(q)
                        || all.get(id).getHoverName().getString().toLowerCase(Locale.ROOT).contains(q))
                .toList();
        maxScroll = Math.max(0, (shown.size() + COLS - 1) / COLS * CELL - gridHeight);
        scroll = Math.min(scroll, maxScroll);
    }

    private int cellIndexAt(double mouseX, double mouseY) {
        if (mouseX < gridLeft || mouseX >= gridLeft + COLS * CELL || mouseY < gridTop || mouseY >= gridTop + gridHeight) {
            return -1;
        }
        int index = (int) ((mouseY - gridTop + scroll) / CELL) * COLS + (int) ((mouseX - gridLeft) / CELL);
        return index < shown.size() ? index : -1;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int index = cellIndexAt(mouseX, mouseY);
        if (index >= 0) {
            ResourceLocation id = shown.get(index);
            if (button == 1) {
                minecraft.setScreen(new PriceCountScreen(this, id, all.get(id), LoadoutClientData.getAttachmentPrice(id),
                        "class attachments price " + id + " "));
                return true;
            }
            boolean on = LoadoutClientData.getAllowedAttachments().contains(id);
            command("class attachments " + (on ? "remove " : "add ") + id);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) (delta * CELL)));
        return true;
    }

    private void command(String cmd) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand(cmd);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(graphics);
        graphics.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + panelHeight, 0xF0101418);
        FlatButton.drawBrackets(graphics, panelLeft, panelTop, panelWidth, panelHeight);
        graphics.fill(panelLeft, panelTop + HEADER_H, panelLeft + panelWidth, panelTop + HEADER_H + 1, FlatButton.COLOR_CARD_LINE);
        graphics.drawString(this.font, this.title, panelLeft + PAD, panelTop + 8, FlatButton.COLOR_TEXT_DIM);
        super.render(graphics, mouseX, mouseY, partialTick);

        List<ResourceLocation> allowed = LoadoutClientData.getAllowedAttachments();
        int hovered = cellIndexAt(mouseX, mouseY);
        graphics.enableScissor(gridLeft, gridTop, gridLeft + COLS * CELL, gridTop + gridHeight);
        for (int i = 0; i < shown.size(); i++) {
            int x = gridLeft + i % COLS * CELL;
            int y = gridTop + i / COLS * CELL - scroll;
            if (y + CELL <= gridTop || y >= gridTop + gridHeight) {
                continue;
            }
            if (allowed.contains(shown.get(i))) {
                graphics.fill(x, y, x + CELL, y + CELL, 0x4055FF55);
                graphics.renderOutline(x, y, CELL, CELL, 0xFF55FF55);
            }
            if (i == hovered) {
                graphics.fill(x, y, x + CELL, y + CELL, 0x20FFFFFF);
            }
            graphics.renderItem(all.get(shown.get(i)), x + 2, y + 2);
        }
        graphics.disableScissor();
        if (hovered >= 0) {
            ResourceLocation id = shown.get(hovered);
            List<Component> lines = new ArrayList<>();
            lines.add(all.get(id).getHoverName().copy().append(Component.translatable(
                    allowed.contains(id) ? "classloadout.gui.attachments_on" : "classloadout.gui.attachments_off")));
            int price = LoadoutClientData.getAttachmentPrice(id);
            if (price > 0) {
                lines.add(Component.translatable("classloadout.gui.attach_price", price));
            }
            lines.add(Component.translatable("classloadout.gui.attachments_price_hint"));
            graphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
        }
        if (maxScroll > 0) {
            int trackX = gridLeft + COLS * CELL + 3;
            int thumb = Math.max(10, gridHeight * gridHeight / (gridHeight + maxScroll));
            int thumbY = gridTop + (gridHeight - thumb) * scroll / maxScroll;
            graphics.fill(trackX, thumbY, trackX + 2, thumbY + thumb, 0xB0FFFFFF);
        }
    }

    /** Drawn by render() instead, so the default blur never covers the panel. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
