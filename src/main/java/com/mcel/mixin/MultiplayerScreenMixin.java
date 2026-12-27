package com.mcel.mixin;

import com.mcel.client.gui.MCELScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value={JoinMultiplayerScreen.class})
public abstract class MultiplayerScreenMixin
extends Screen {
    protected MultiplayerScreenMixin(Component component) {
        super(component);
    }

    @Inject(method={"init"}, at={@At(value="TAIL")})
    private void mcel$addEasyTierButton(CallbackInfo callbackInfo) {
        try {
            // 运行时 this 就是 JoinMultiplayerScreen，父屏幕传 this 即可
            this.addRenderableWidget(Button.builder(Component.literal("MCEL联机"), button -> this.minecraft.setScreenAndShow(new MCELScreen(this))).bounds(this.width - 80, 8, 72, 16).build());
        }
        catch (Exception exception) {
            System.err.println("[MCEL] 多人游戏界面按钮注入失败: " + exception.getMessage());
        }
    }
}

