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

import javax.annotation.Nullable;

/**
 * OP-only popup, opened by right-clicking a cell in {@link PriceEditorScreen},
 * that sets the exact point cost for that item. Mutates through the same
 * {@code /class price} command surface as everything else - no C2S
 * packets. Mirrors {@link SpawnKitCountScreen}.
 */
public class PriceCountScreen extends Screen {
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

    private static final int COLOR_PANEL_BG = 0xF4222222;
    private static final int COLOR_HEADER_BG = 0xFF1F2333;
    private static final int COLOR_OUTLINE = 0xFF454A66;
    private static final int COLOR_TEXT_DIM = 0xA0A8C0;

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
        if (savedBlur < 0) savedBlur = GuiBlurFix.suppress();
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
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.save"), b -> save())
                .bounds(bx, y, bw, 20).build());
        bx += bw + 4;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.clear"), b -> clear())
                .bounds(bx, y, bw, 20).build());
        bx += bw + 4;
        addRenderableWidget(Button.builder(Component.translatable("classloadout.gui.cancel"),
                        b -> minecraft.setScreen(parent))
                .bounds(bx, y, bw, 20).build());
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

        graphics.drawString(this.font, pressed == null ? name : Component.translatable("classloadout.gui.price_confirm").withStyle(net.minecraft.ChatFormatting.RED),
                l + PAD, t + HEADER_H + 2, COLOR_TEXT_DIM);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
