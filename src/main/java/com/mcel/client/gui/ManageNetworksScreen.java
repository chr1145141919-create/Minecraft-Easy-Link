package com.mcel.client.gui;

import com.mcel.client.MCELClient;
import com.mcel.client.MCELClientConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class ManageNetworksScreen
extends Screen {
    private final Screen parent;
    private Component status = Component.empty();

    public ManageNetworksScreen(Screen screen) {
        super((Component)Component.literal("\u7ba1\u7406\u7f51\u7edc"));
        this.parent = screen;
    }

    protected void init() {
        int n = this.width / 2;
        int n2 = this.height / 2 - 60;
        int n3 = 0;
        for (MCELClientConfig.Network network : MCELClient.CONFIG.networks) {
            int n4 = n2 + n3 * 24;
            int n5 = n3++;
            this.addRenderableWidget(Button.builder((Component)Component.literal("\u5220\u9664"), button -> this.deleteNetwork(n5)).bounds(n + 60, n4, 50, 20).build());
        }
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u8fd4\u56de"), button -> this.minecraft.setScreenAndShow(this.parent)).bounds(n - 100, this.height / 2 + 80, 200, 20).build());
    }

    private void deleteNetwork(int n) {
        if (n < 0 || n >= MCELClient.CONFIG.networks.size()) {
            return;
        }
        MCELClientConfig.Network network = MCELClient.CONFIG.networks.remove(n);
        MCELClient.CONFIG.save();
        this.status = Component.literal((String)("\u5df2\u5220\u9664: " + network.name));
        this.rebuildWidgets();
    }

    public void extractRenderState(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, float f) {
        super.extractRenderState(guiGraphicsExtractor, n, n2, f);
        int n3 = this.width / 2;
        int n4 = this.height / 2 - 60;
        guiGraphicsExtractor.textRenderer().accept(n3 - 30, 20, (Component)Component.literal("\u7ba1\u7406\u7f51\u7edc"));
        if (MCELClient.CONFIG.networks.isEmpty()) {
            guiGraphicsExtractor.textRenderer().accept(n3 - 50, n4 + 4, (Component)Component.literal("\uff08\u6682\u65e0\u5df2\u4fdd\u5b58\u7684\u7f51\u7edc\uff09"));
        } else {
            int n5 = 0;
            for (MCELClientConfig.Network network : MCELClient.CONFIG.networks) {
                int n6 = n4 + n5 * 24;
                guiGraphicsExtractor.textRenderer().accept(n3 - 140, n6 + 4, (Component)Component.literal((String)(network.name + "  (\u5bc6\u94a5: " + network.secret + ")")));
                ++n5;
            }
        }
        if (!this.status.getString().isEmpty()) {
            guiGraphicsExtractor.textRenderer().accept(n3 - 60, this.height / 2 + 60, this.status);
        }
    }

    public void onClose() {
        this.minecraft.setScreenAndShow(this.parent);
    }
}

