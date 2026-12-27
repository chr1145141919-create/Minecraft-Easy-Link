package com.mcel.client.gui;

import com.mcel.client.gui.AddMCELServerScreen;
import com.mcel.client.gui.AddNetworkScreen;
import com.mcel.client.gui.JoinServerScreen;
import com.mcel.client.gui.ManageNetworksScreen;
import com.mcel.client.gui.PublicServerScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class MCELScreen
extends Screen {
    private final Screen parent;

    public MCELScreen(Screen screen) {
        super((Component)Component.literal("MCEL \u8054\u673a"));
        this.parent = screen;
    }

    protected void init() {
        int n = this.width / 2;
        int n2 = this.height / 2 - 78;
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u6dfb\u52a0\u7f51\u7edc"), button -> this.minecraft.setScreenAndShow((Screen)new AddNetworkScreen(this))).bounds(n - 100, n2, 200, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u7ba1\u7406\u7f51\u7edc"), button -> this.minecraft.setScreenAndShow((Screen)new ManageNetworksScreen(this))).bounds(n - 100, n2 + 28, 200, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u52a0\u5165\u670d\u52a1\u5668"), button -> this.minecraft.setScreenAndShow((Screen)new JoinServerScreen(this))).bounds(n - 100, n2 + 56, 200, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u516c\u5171\u670d\u52a1\u5668"), button -> this.minecraft.setScreenAndShow((Screen)new PublicServerScreen(this))).bounds(n - 100, n2 + 84, 200, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u6dfb\u52a0MCEL\u670d\u52a1\u5668\u5230\u5217\u8868"), button -> this.minecraft.setScreenAndShow((Screen)new AddMCELServerScreen(this))).bounds(n - 100, n2 + 112, 200, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u8fd4\u56de"), button -> this.minecraft.setScreenAndShow(this.parent)).bounds(n - 100, n2 + 148, 200, 20).build());
    }

    public void extractRenderState(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, float f) {
        super.extractRenderState(guiGraphicsExtractor, n, n2, f);
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 30, 20, (Component)Component.literal("MCEL \u8054\u673a"));
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 80, this.height / 2 - 70, (Component)Component.literal("Minecraft Easy Link \u2014 EasyTier \u5185\u7f51\u7a7f\u900f"));
    }

    public void onClose() {
        this.minecraft.setScreenAndShow(this.parent);
    }
}

