package com.mcel.mixin;

import com.mcel.client.LanShareManager;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 单人游戏「对局域网开放」成功后自动启动 EasyTier 穿透分享；关闭时停止。
 */
@Mixin(value = {IntegratedServer.class})
public abstract class IntegratedServerMixin {
    @Inject(method = {"publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z"}, at = {@At(value = "RETURN")})
    private void mcel$afterPublishLan(MinecraftServer.MultiplayerScope scope, int port, CallbackInfoReturnable<Boolean> cir) {
        try {
            if (cir.getReturnValue() && scope == MinecraftServer.MultiplayerScope.LAN) {
                IntegratedServer self = (IntegratedServer) (Object) this;
                LanShareManager.onLanPublished(self, self.getPort());
            }
        } catch (Throwable t) {
            System.err.println("[MCEL] 局域网穿透启动失败: " + t.getMessage());
        }
    }

    @Inject(method = {"unpublishServer"}, at = {@At(value = "RETURN")})
    private void mcel$afterUnpublish(CallbackInfoReturnable<Boolean> cir) {
        try {
            LanShareManager.stop();
        } catch (Throwable t) {
        }
    }

    @Inject(method = {"stopServer"}, at = {@At(value = "HEAD")})
    private void mcel$beforeStopServer(CallbackInfo ci) {
        try {
            LanShareManager.stop();
        } catch (Throwable t) {
        }
    }
}