package com.mcel.client.gui;

import com.mcel.client.MCELClient;
import com.mcel.client.MCELClientConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class AddNetworkScreen
extends Screen {
    private final Screen parent;
    private EditBox nameField;
    private EditBox secretField;
    private EditBox peerField;
    private Component status = Component.empty();

    public AddNetworkScreen(Screen screen) {
        super((Component)Component.literal("\u6dfb\u52a0\u7f51\u7edc"));
        this.parent = screen;
    }

    protected void init() {
        int n = 200;
        int n2 = this.width / 2 - n / 2;
        int n3 = this.height / 2 - 60;
        this.nameField = new EditBox(this.font, n2, n3, n, 20, (Component)Component.literal("\u7f51\u7edc\u540d"));
        this.nameField.setHint((Component)Component.literal("\u7f51\u7edc\u540d\u79f0"));
        this.nameField.setMaxLength(32);
        this.addRenderableWidget(this.nameField);
        this.secretField = new EditBox(this.font, n2, n3 + 28, n, 20, (Component)Component.literal("\u5bc6\u94a5"));
        this.secretField.setHint((Component)Component.literal("\u7f51\u7edc\u5bc6\u94a5"));
        this.secretField.setMaxLength(64);
        this.addRenderableWidget(this.secretField);
        this.peerField = new EditBox(this.font, n2, n3 + 56, n, 20, (Component)Component.literal("\u8282\u70b9"));
        this.peerField.setHint((Component)Component.literal("\u8282\u70b9\uff08\u53ef\u9009\uff0c\u7559\u7a7a\u7528\u9ed8\u8ba4\uff09"));
        this.peerField.setMaxLength(128);
        this.addRenderableWidget(this.peerField);
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u4fdd\u5b58"), button -> this.save()).bounds(n2, n3 + 90, n / 2 - 5, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u8fd4\u56de"), button -> this.minecraft.setScreenAndShow(this.parent)).bounds(n2 + n / 2 + 5, n3 + 90, n / 2 - 5, 20).build());
        this.nameField.setFocused(true);
    }

    private void save() {
        String string = this.nameField.getValue().trim();
        String string2 = this.secretField.getValue().trim();
        String string3 = this.peerField.getValue().trim();
        if (string.isEmpty() || string2.isEmpty()) {
            this.status = Component.literal("\u7f51\u7edc\u540d\u548c\u5bc6\u94a5\u4e0d\u80fd\u4e3a\u7a7a");
            return;
        }
        if (MCELClient.CONFIG.findNetwork(string) != null) {
            this.status = Component.literal("\u8be5\u7f51\u7edc\u540d\u5df2\u5b58\u5728");
            return;
        }
        MCELClient.CONFIG.networks.add(new MCELClientConfig.Network(string, string2, string3.isEmpty() ? null : string3));
        MCELClient.CONFIG.save();
        this.status = Component.literal((String)("\u7f51\u7edc\u5df2\u4fdd\u5b58: " + string));
    }

    public void extractRenderState(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, float f) {
        super.extractRenderState(guiGraphicsExtractor, n, n2, f);
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 30, 20, (Component)Component.literal("\u6dfb\u52a0\u7f51\u7edc"));
        if (!this.status.getString().isEmpty()) {
            guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 60, this.height / 2 + 65, this.status);
        }
    }

    public void onClose() {
        this.minecraft.setScreenAndShow(this.parent);
    }
}

