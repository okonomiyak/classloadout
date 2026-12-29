package uk.iwaservice.classloadout.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import uk.iwaservice.classloadout.client.LoadoutClientData;

import javax.annotation.Nullable;

/**
 * OP-only popup, opened by right-clicking a cell in {@link PriceEditorScreen},
 * that sets the exact point cost for that item. Mutates through the same
 * {@code /class price} command surface as everything else - no C2S
 * packets. Mirrors {@link SpawnKitCountScreen}.
 */
public class PriceCountScreen extends Screen {

    private static final int PAD = 10;
    private static final int HEADER_H = 24;


    private final Screen parent;
    /** What is being priced. */
    private final Component name;
    /** The command up to, not including, the cost. */
    private final String command;

    private String costValue;
    private EditBox costBox;
    /** Bulk pricing: the same button has to be pressed twice. */
    private boolean confirm;
    @Nullable
    private String pressed;

    private int panelWidth;
    private int panelLeft;
    private int panelTop;
    private int panelHeight;

    public PriceCountScreen(Screen parent, ResourceLocation item) {
        this(parent, item, LoadoutClientData.displayStack(item), LoadoutClientData.getPrices().getOrDefault(item, 0),
                "class price " + item + " ");
    }

    PriceCountScreen(Screen parent, ResourceLocation item, @Nullable ItemStack icon, int current, String command) {
        this(parent, icon != null ? icon.getHoverName() : Component.literal(item.toString()), current, command);
    }

    PriceCountScreen(Screen parent, Component name, int current, String command) {
        super(Component.translatable("classloadout.gui.price_title"));
        this.parent = parent;
        this.name = name;
        this.command = command;
        this.costValue = current > 0 ? Integer.toString(current) : "1";
    }

    PriceCountScreen confirmFirst() {
        this.confirm = true;
        return this;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(200, this.width - 16);
        panelHeight = Math.min(120, this.height - 32);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;

        int y = panelTop + HEADER_H + PAD + 12;
        costBox = new EditBox(this.font, panelLeft + PAD, y, panelWidth - 2 * PAD, 18,
                Component.translatable("classloadout.gui.price_count"));
        costBox.setMaxLength(6);
        costBox.setValue(costValue);
        costBox.setFilter(s -> s.isEmpty() || s.chars().allMatch(Character::isDigit));
        costBox.setResponder(s -> costValue = s);
        addRenderableWidget(costBox);
        y += 18 + 8;

        int bw = (panelWidth - 2 * PAD - 8) / 3;
        int bx = panelLeft + PAD;
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.save"), b -> save(), bx, y, bw, 20));
        bx += bw + 4;
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.clear"), b -> clear(), bx, y, bw, 20));
        bx += bw + 4;
        addRenderableWidget(new FlatButton(Component.translatable("classloadout.gui.cancel"), b -> minecraft.setScreen(parent), bx, y, bw, 20));
    }

    private void save() {
        int cost = costValue.isBlank() ? 1 : Integer.parseInt(costValue);
        if (cost <= 0) {
            return;
        }
        send(command + cost);
    }

    private void clear() {
        send(command + 0);
    }

    private void send(String cmd) {
        if (confirm && !cmd.equals(pressed)) {
            pressed = cmd;
            return;
        }
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand(cmd);
        }
        minecraft.setScreen(parent);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int l = panelLeft;
        int t = panelTop;
        int r = l + panelWidth;
        int b = t + panelHeight;
        FlatButton.drawPanel(graphics, l, t, panelWidth, panelHeight);
        graphics.fill(l, t + HEADER_H, r, t + HEADER_H + 1, FlatButton.COLOR_CARD_LINE);
        graphics.drawString(this.font, this.title, l + PAD, t + 8, FlatButton.COLOR_TEXT_DIM);

        graphics.drawString(this.font, pressed == null ? name : Component.translatable("classloadout.gui.price_confirm").withStyle(net.minecraft.ChatFormatting.RED),
                l + PAD, t + HEADER_H + 2, FlatButton.COLOR_TEXT_DIM);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
