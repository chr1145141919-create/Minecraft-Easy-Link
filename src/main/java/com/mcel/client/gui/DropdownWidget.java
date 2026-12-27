package com.mcel.client.gui;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public class DropdownWidget
extends AbstractWidget {
    private final List<String> options;
    private int selectedIndex;
    private boolean expanded = false;
    private final Consumer<Integer> onSelect;
    private static final int ROW_HEIGHT = 18;
    private static final int BG = -16777216;
    private static final int BG_HOVER = -14671840;
    private static final int BG_SELECTED = -15716336;
    private static final int BORDER = -5592406;
    private static final int TEXT = -1;
    private static final int TEXT_DISABLED = -8355712;

    public DropdownWidget(int n, int n2, int n3, int n4, List<String> list, int n5, Consumer<Integer> consumer) {
        super(n, n2, n3, n4, (Component)Component.literal((String)(list.isEmpty() ? "" : list.get(n5))));
        this.options = list;
        this.selectedIndex = n5;
        this.onSelect = consumer;
    }

    public int getSelectedIndex() {
        return this.selectedIndex;
    }

    public String getSelected() {
        return this.selectedIndex >= 0 && this.selectedIndex < this.options.size() ? this.options.get(this.selectedIndex) : "";
    }

    public void setSelectedIndex(int n) {
        if (n >= 0 && n < this.options.size()) {
            this.selectedIndex = n;
            this.setMessage((Component)Component.literal((String)this.options.get(n)));
        }
    }

    public boolean isExpanded() {
        return this.expanded;
    }

    public void close() {
        this.expanded = false;
    }

    public void toggle() {
        this.expanded = !this.expanded;
    }

    public int dropdownHeight() {
        return this.options.size() * 18;
    }

    public boolean isInDropdownArea(double d, double d2) {
        if (d >= (double)this.getX() && d <= (double)(this.getX() + this.width) && d2 >= (double)this.getY() && d2 <= (double)(this.getY() + this.height)) {
            return true;
        }
        return this.expanded && d >= (double)this.getX() && d <= (double)(this.getX() + this.width) && d2 >= (double)(this.getY() + this.height) && d2 <= (double)(this.getY() + this.height + this.dropdownHeight());
    }

    public boolean closeIfOutside(double d, double d2) {
        if (this.expanded && !this.isInDropdownArea(d, d2)) {
            this.expanded = false;
            return true;
        }
        return false;
    }

    protected void extractWidgetRenderState(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, float f) {
        int n3 = this.getX();
        int n4 = this.getY();
        boolean bl = n >= n3 && n <= n3 + this.width && n2 >= n4 && n2 <= n4 + this.height;
        guiGraphicsExtractor.fill(n3, n4, n3 + this.width, n4 + this.height, bl ? -14671840 : -16777216);
        guiGraphicsExtractor.fill(n3, n4, n3 + this.width, n4 + 1, -5592406);
        guiGraphicsExtractor.fill(n3, n4 + this.height - 1, n3 + this.width, n4 + this.height, -5592406);
        guiGraphicsExtractor.fill(n3, n4, n3 + 1, n4 + this.height, -5592406);
        guiGraphicsExtractor.fill(n3 + this.width - 1, n4, n3 + this.width, n4 + this.height, -5592406);
        String string = this.getSelected();
        if (string.isEmpty()) {
            string = "(\u65e0)";
        }
        int n5 = this.active ? -1 : -8355712;
        guiGraphicsExtractor.text(Minecraft.getInstance().font, string, n3 + 6, n4 + (this.height - 8) / 2, n5);
        String string2 = this.expanded ? "\u25b2" : "\u25bc";
        guiGraphicsExtractor.text(Minecraft.getInstance().font, string2, n3 + this.width - 16, n4 + (this.height - 8) / 2, n5);
    }

    public void renderExpandedList(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2) {
        if (!this.expanded) {
            return;
        }
        int n3 = this.getX();
        int n4 = this.getY() + this.height;
        int n5 = this.dropdownHeight();
        guiGraphicsExtractor.fill(n3, n4, n3 + this.width, n4 + n5, -16777216);
        guiGraphicsExtractor.fill(n3, n4, n3 + this.width, n4 + 1, -5592406);
        guiGraphicsExtractor.fill(n3, n4 + n5 - 1, n3 + this.width, n4 + n5, -5592406);
        guiGraphicsExtractor.fill(n3, n4, n3 + 1, n4 + n5, -5592406);
        guiGraphicsExtractor.fill(n3 + this.width - 1, n4, n3 + this.width, n4 + n5, -5592406);
        for (int i = 0; i < this.options.size(); ++i) {
            boolean bl;
            int n6 = n4 + i * 18;
            boolean bl2 = n >= n3 && n <= n3 + this.width && n2 >= n6 && n2 <= n6 + 18;
            boolean bl3 = bl = i == this.selectedIndex;
            if (bl2) {
                guiGraphicsExtractor.fill(n3 + 1, n6 + 1, n3 + this.width - 1, n6 + 18 - 1, -14671840);
            } else if (bl) {
                guiGraphicsExtractor.fill(n3 + 1, n6 + 1, n3 + this.width - 1, n6 + 18 - 1, -15716336);
            }
            int n7 = bl ? -8323200 : -1;
            guiGraphicsExtractor.text(Minecraft.getInstance().font, this.options.get(i), n3 + 6, n6 + 5, n7);
        }
    }

    public boolean mouseClicked(MouseButtonEvent mouseButtonEvent, boolean bl) {
        if (!this.active || !this.visible) {
            return false;
        }
        double d = mouseButtonEvent.x();
        double d2 = mouseButtonEvent.y();
        if (d >= (double)this.getX() && d <= (double)(this.getX() + this.width) && d2 >= (double)this.getY() && d2 <= (double)(this.getY() + this.height)) {
            this.playDownSound(Minecraft.getInstance().getSoundManager());
            this.expanded = !this.expanded;
            return true;
        }
        if (this.expanded) {
            int n;
            int n2 = this.getY() + this.height;
            if (d >= (double)this.getX() && d <= (double)(this.getX() + this.width) && d2 >= (double)n2 && d2 <= (double)(n2 + this.dropdownHeight()) && (n = (int)((d2 - (double)n2) / 18.0)) >= 0 && n < this.options.size()) {
                this.setSelectedIndex(n);
                this.expanded = false;
                this.playDownSound(Minecraft.getInstance().getSoundManager());
                if (this.onSelect != null) {
                    this.onSelect.accept(n);
                }
                return true;
            }
        }
        return false;
    }

    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        this.defaultButtonNarrationText(narrationElementOutput);
    }
}

