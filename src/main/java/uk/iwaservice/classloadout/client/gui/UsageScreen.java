package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import uk.iwaservice.classloadout.client.GuiBlurFix;
import uk.iwaservice.classloadout.client.LoadoutClientData;
import uk.iwaservice.classloadout.compat.TaczCompat;
import uk.iwaservice.classloadout.loadout.LoadoutSlot;
import uk.iwaservice.classloadout.network.OpenUsagePacket;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;

/** OP-only: how many lives each item was brought into ({@code /class usage}); clicking a row prices it. */
public class UsageScreen extends Screen {

    private int savedBlur = -1;

    @Override
    public void removed() {
        if (savedBlur >= 0) {
            GuiBlurFix.restore(savedBlur);
            savedBlur = -1;
        }
        super.removed();
    }

    private static final int PAD = 8;
    private static final int TAB_H = 14;
    private static final int ROW_H = 20;

    @Nullable
    private final Screen parent;
    private List<OpenUsagePacket.Row> rows;
    private List<OpenUsagePacket.Row> shown = List.of();
    private long total;
    private int tab;
    private boolean confirmReset;

    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int listTop;
    private int listHeight;
    private int scroll;
    private int maxScroll;

    public UsageScreen(List<OpenUsagePacket.Row> rows, @Nullable Screen parent) {
        super(Component.translatable("classloadout.gui.usage_title"));
        this.rows = rows;
        this.parent = parent;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    protected void init() {
        if (savedBlur < 0) savedBlur = GuiBlurFix.suppress();
        panelWidth = Math.min(320, this.width - 8);
        panelHeight = Math.min(300, this.height - 16);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;

        Component reset = Component.translatable(confirmReset ? "classloadout.gui.usage_reset_confirm" : "classloadout.gui.usage_reset");
        int resetW = this.font.width(reset) + 12;
        addRenderableWidget(new FlatButton(reset, b -> reset(), panelLeft + panelWidth - PAD - resetW, panelTop + 4, resetW, 16));

        int x = panelLeft + PAD;
        int y = panelTop + 24;
        for (int i = 0; i <= OpenUsagePacket.ATTACHMENTS; i++) {
            int index = i;
            Component label = Component.translatable(i == OpenUsagePacket.ATTACHMENTS ? "classloadout.gui.attachments_button"
                    : "classloadout.gui.slot_" + LoadoutSlot.values()[i].key());
            int w = this.font.width(label);
            if (x > panelLeft + PAD && x + w > panelLeft + panelWidth - PAD) {
                x = panelLeft + PAD;
                y += TAB_H;
            }
            addRenderableWidget(FlatButton.tab(label, b -> select(index), x, y, w, TAB_H, () -> tab == index));
            x += w + 6;
        }
        listTop = y + TAB_H + 4;
        int btnY = panelTop + panelHeight - PAD - 20;
        listHeight = btnY - 4 - listTop;
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.close"), b -> onClose(),
                panelLeft + PAD, btnY, panelWidth - 2 * PAD, 20));
        updateShown();
    }

    private void select(int index) {
        tab = index;
        scroll = 0;
        updateShown();
    }

    private void updateShown() {
        shown = rows.stream().filter(r -> r.tab() == tab)
                .sorted(Comparator.comparingInt(OpenUsagePacket.Row::count).reversed().thenComparing(OpenUsagePacket.Row::id))
                .toList();
        total = shown.stream().mapToLong(OpenUsagePacket.Row::count).sum();
        maxScroll = Math.max(0, shown.size() * ROW_H - listHeight);
        scroll = Math.min(scroll, maxScroll);
    }

    private void reset() {
        if (confirmReset) {
            if (minecraft.player != null) {
                minecraft.player.connection.sendCommand("class usage reset");
            }
            rows = List.of();
        }
        confirmReset = !confirmReset;
        rebuildWidgets();
    }

    private int rowAt(double mouseX, double mouseY) {
        if (mouseX < panelLeft + PAD || mouseX >= panelLeft + panelWidth - PAD || mouseY < listTop || mouseY >= listTop + listHeight) {
            return -1;
        }
        int index = (int) ((mouseY - listTop + scroll) / ROW_H);
        return index < shown.size() ? index : -1;
    }

    /** Null if the item or attachment no longer exists. */
    @Nullable
    private ItemStack icon(ResourceLocation id) {
        return tab == OpenUsagePacket.ATTACHMENTS ? TaczCompat.buildAttachmentStack(id) : LoadoutClientData.displayStack(id);
    }

    private int price(ResourceLocation id) {
        return tab == OpenUsagePacket.ATTACHMENTS ? LoadoutClientData.getAttachmentPrice(id)
                : LoadoutClientData.getPrices().getOrDefault(id, 0);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int index = rowAt(mouseX, mouseY);
        if (index >= 0) {
            ResourceLocation id = shown.get(index).id();
            ItemStack stack = icon(id);
            String command = (tab == OpenUsagePacket.ATTACHMENTS ? "class attachments price " : "class price ") + id + " ";
            minecraft.setScreen(new PriceCountScreen(this, id, stack, price(id), command));
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        scroll = Math.max(0, Math.min(maxScroll, scroll - (int) (delta * ROW_H)));
        return true;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(graphics);
        graphics.fill(panelLeft, panelTop, panelLeft + panelWidth, panelTop + panelHeight, 0xF0101418);
        FlatButton.drawBrackets(graphics, panelLeft, panelTop, panelWidth, panelHeight);
        graphics.drawString(this.font, this.title, panelLeft + PAD, panelTop + 8, FlatButton.COLOR_TEXT_DIM);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (shown.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("classloadout.gui.usage_empty"),
                    panelLeft + PAD, listTop + 4, FlatButton.COLOR_TEXT_DIM);
        }

        int right = panelLeft + panelWidth - PAD;
        int nameX = panelLeft + PAD + 20;
        int barX = nameX + (panelWidth - 2 * PAD) * 2 / 5;
        int barW = Math.max(10, right - 100 - barX);
        int hovered = rowAt(mouseX, mouseY);
        graphics.enableScissor(panelLeft + PAD, listTop, right, listTop + listHeight);
        for (int i = 0; i < shown.size(); i++) {
            int y = listTop + i * ROW_H - scroll;
            if (y + ROW_H <= listTop || y >= listTop + listHeight) {
                continue;
            }
            OpenUsagePacket.Row row = shown.get(i);
            ItemStack stack = icon(row.id());
            if (i == hovered) {
                graphics.fill(panelLeft + PAD, y, right, y + ROW_H, 0x20FFFFFF);
            }
            graphics.renderItem(stack != null ? stack : new ItemStack(Items.BARRIER), panelLeft + PAD + 1, y + 2);
            String name = stack != null ? stack.getHoverName().getString() : row.id().toString();
            graphics.drawString(this.font, this.font.plainSubstrByWidth(name, barX - nameX - 4), nameX, y + 6, FlatButton.COLOR_TEXT);
            graphics.fill(barX, y + 7, barX + barW, y + 13, FlatButton.COLOR_CARD_LINE);
            graphics.fill(barX, y + 7, barX + (int) (barW * row.count() / total), y + 13, 0xFF55FF55);
            graphics.drawString(this.font, row.count() + " (" + Math.round(100.0 * row.count() / total) + "%)",
                    barX + barW + 4, y + 6, FlatButton.COLOR_TEXT);
            int price = price(row.id());
            String priceText = price > 0 ? price + "pt" : "-";
            graphics.drawString(this.font, priceText, right - this.font.width(priceText) - 2, y + 6, 0xFFFFD700);
        }
        graphics.disableScissor();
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
