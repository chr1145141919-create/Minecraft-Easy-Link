package com.mcel.mixin;

import com.mcel.client.McelFlow;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 把 MCEL 集成进原版「加入」：所有从多人游戏列表 / 直接连接进入的连接都会走 JoinMultiplayerScreen.join(ServerData)。
 * 如果地址是 <alias>.<mode>.mcel，就拦下来走 MCEL 连接流程（隧道 + 密码 + 转发）。
 */
@Mixin(value = {JoinMultiplayerScreen.class})
public abstract class JoinMultiplayerScreenMixin extends Screen {
    protected JoinMultiplayerScreenMixin(Component component) {
        super(component);
    }

    @Inject(method = {"join"}, at = {@At(value = "HEAD")}, cancellable = true)
    private void mcel$joinVirtualAddress(ServerData data, CallbackInfo callbackInfo) {
        try {
            if (data != null && data.ip != null && McelFlow.parse(data.ip) != null) {
                callbackInfo.cancel();
                McelFlow.connectFromServerList((Screen) (Object) this, data);
            }
        } catch (Throwable t) {
            System.err.println("[MCEL] 拦截 .mcel 地址失败: " + t.getMessage());
        }
    }
}