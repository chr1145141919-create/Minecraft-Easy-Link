package com.mcel.client;

import com.mcel.MCEL;
import net.fabricmc.api.ClientModInitializer;

/**
 * 客户端入口：只加载配置。纯 JVM 引擎（Chicory + wasm）已内置在模组里，
 * 不再需要检测/下载外部 easytier-core 二进制。
 */
public class MCELClient implements ClientModInitializer {
    public static MCELClientConfig CONFIG;

    @Override
    public void onInitializeClient() {
        try {
            CONFIG = MCELClientConfig.load();
        } catch (Exception exception) {
            MCEL.LOGGER.error("[MCEL] 客户端配置加载失败，使用默认配置", exception);
            CONFIG = new MCELClientConfig();
        }
        MCEL.LOGGER.info("[MCEL] 客户端初始化完成 (纯 JVM EasyTier 引擎)");
    }
}