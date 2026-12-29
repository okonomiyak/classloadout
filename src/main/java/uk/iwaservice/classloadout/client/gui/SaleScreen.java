package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import uk.iwaservice.classloadout.client.GuiBlurFix;
import uk.iwaservice.classloadout.client.LoadoutClientData;

/** OP-only popup from the price editor: the daily shop sale ({@code /class sale}). */
public class SaleScreen extends Screen {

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

    private final Screen parent;
    private String count;
    private String percent;

    private int panelLeft;
    private int panelTop;

    SaleScreen(Screen parent) {
        super(Component.translatable("classloadout.gui.sale_title"));
        this.parent = parent;
        this.count = Integer.toString(LoadoutClientData.getSaleCount());
        this.percent = Integer.toString(Math.max(1, LoadoutClientData.getSalePercent()));
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    protected void init() {
        if (savedBlur < 0) savedBlur = GuiBlurFix.suppress();
        int w = 200;
        panelLeft = (this.width - w) / 2;
        panelTop = (this.height - 140) / 2;
        number(panelTop + HEADER_H + 16, "classloadout.gui.sale_count", count, 4, s -> count = s);
        number(panelTop + HEADER_H + 50, "classloadout.gui.sale_percent", percent, 2, s -> percent = s);
        int bw = (w - 2 * PAD - 8) / 3;
        int y = panelTop + 110;
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.save"), b -> save(), panelLeft + PAD, y, bw, 20));
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.sale_off"), b -> send("class sale off"),
                panelLeft + PAD + bw + 4, y, bw, 20));
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.cancel"), b -> onClose(),
                panelLeft + PAD + 2 * (bw + 4), y, bw, 20));
    }

    private void number(int y, String key, String value, int digits, java.util.function.Consumer<String> set) {
        EditBox box = new EditBox(this.font, panelLeft + PAD, y, 180, 18, Component.translatable(key));
        box.setMaxLength(digits);
        box.setFilter(s -> s.chars().allMatch(Character::isDigit));
        box.setValue(value);
        box.setResponder(set);
        addRenderableWidget(box);
    }

    private void save() {
        if (count.isEmpty() || percent.isEmpty() || Integer.parseInt(percent) < 1) {
            return;
        }
        send("class sale " + Integer.parseInt(count) + " " + Integer.parseInt(percent));
    }

    private void send(String cmd) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand(cmd);
        }
        onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(graphics);
        graphics.fill(panelLeft, panelTop, panelLeft + 200, panelTop + 140, 0xF0101418);
        FlatButton.drawBrackets(graphics, panelLeft, panelTop, 200, 140);
        graphics.fill(panelLeft, panelTop + HEADER_H, panelLeft + 200, panelTop + HEADER_H + 1, FlatButton.COLOR_CARD_LINE);
        graphics.drawString(this.font, this.title, panelLeft + PAD, panelTop + 8, FlatButton.COLOR_TEXT_DIM);
        graphics.drawString(this.font, Component.translatable("classloadout.gui.sale_count"),
                panelLeft + PAD, panelTop + HEADER_H + 5, FlatButton.COLOR_TEXT_DIM);
        graphics.drawString(this.font, Component.translatable("classloadout.gui.sale_percent"),
                panelLeft + PAD, panelTop + HEADER_H + 39, FlatButton.COLOR_TEXT_DIM);
        super.render(graphics, mouseX, mouseY, partialTick);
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
