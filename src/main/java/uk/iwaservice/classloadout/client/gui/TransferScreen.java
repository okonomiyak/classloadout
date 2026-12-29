package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import javax.annotation.Nullable;
import java.util.List;

/** OP-only front end for {@code /class export|import}: a name box, and the files with a two-click Import. */
public class TransferScreen extends Screen {

    private static final int PAD = 10;
    private static final int HEADER_H = 24;
    private static final int ROW_H = 22;
    private static final int BTN_W = 70;

    @Nullable
    private final Screen parent;
    private List<String> files;
    /** File whose Import button was clicked once. */
    @Nullable
    private String armed;
    private EditBox name;
    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int listTop;
    private int visibleRows;
    private int scroll;

    public TransferScreen(List<String> files, @Nullable Screen parent) {
        super(Component.translatable("classloadout.gui.transfer_title"));
        this.files = files;
        this.parent = parent;
    }

    public void setFiles(List<String> files) {
        this.files = files;
        rebuildWidgets();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    protected void init() {
        panelWidth = Math.min(300, this.width - 16);
        panelHeight = Math.min(260, this.height - 16);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;
        int inner = panelWidth - 2 * PAD;

        String typed = name != null ? name.getValue() : "";
        name = new EditBox(this.font, panelLeft + PAD, panelTop + HEADER_H + 6, inner - BTN_W - 4, 20,
                Component.translatable("classloadout.gui.transfer_name"));
        name.setHint(Component.translatable("classloadout.gui.transfer_name"));
        name.setMaxLength(64);
        name.setFilter(s -> s.matches("[A-Za-z0-9_-]*"));
        name.setValue(typed);
        addRenderableWidget(name);
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.transfer_export"), b -> export(),
                panelLeft + PAD + inner - BTN_W, panelTop + HEADER_H + 6, BTN_W, 20));

        listTop = panelTop + HEADER_H + 32;
        visibleRows = Math.max(1, (panelTop + panelHeight - PAD - 24 - listTop) / ROW_H);
        scroll = Math.max(0, Math.min(scroll, files.size() - visibleRows));
        for (int i = 0; i < visibleRows && scroll + i < files.size(); i++) {
            String file = files.get(scroll + i);
            boolean confirm = file.equals(armed);
            addRenderableWidget(new FlatButton(Component.translatable(
                    confirm ? "classloadout.gui.transfer_confirm" : "classloadout.gui.transfer_import"),
                    b -> importClicked(file), panelLeft + PAD + inner - BTN_W, listTop + i * ROW_H, BTN_W, 20));
        }
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.close"), b -> onClose(),
                panelLeft + PAD, panelTop + panelHeight - PAD - 20, inner, 20));
    }

    private void export() {
        if (!name.getValue().isEmpty()) {
            armed = null;
            command("class export " + name.getValue());
        }
    }

    private void importClicked(String file) {
        if (file.equals(armed)) {
            armed = null;
            command("class import " + file);
        } else {
            armed = file;
        }
        rebuildWidgets();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        int next = Math.max(0, Math.min(scroll - (int) Math.signum(delta), files.size() - visibleRows));
        if (next != scroll) {
            scroll = next;
            armed = null;
            rebuildWidgets();
        }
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
        if (files.isEmpty()) {
            graphics.drawString(this.font, Component.translatable("classloadout.gui.transfer_empty"),
                    panelLeft + PAD, listTop + 6, FlatButton.COLOR_TEXT_DIM);
        }
        for (int i = 0; i < visibleRows && scroll + i < files.size(); i++) {
            graphics.drawString(this.font, this.font.plainSubstrByWidth(files.get(scroll + i), panelWidth - 2 * PAD - BTN_W - 6),
                    panelLeft + PAD, listTop + i * ROW_H + 6, FlatButton.COLOR_TEXT);
        }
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
