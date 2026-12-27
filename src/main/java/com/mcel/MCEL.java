package com.mcel;

import com.mcel.common.PublicNodes;
import com.mcel.server.EasyTierManager;
import com.mcel.server.MCELCommands;
import com.mcel.server.MCELConfig;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MCEL implements ModInitializer {
    public static final String MOD_ID = "mcel";
    public static final Logger LOGGER = LoggerFactory.getLogger("MCEL");
    public static MCELConfig CONFIG;

    @Override
    public void onInitialize() {
        CONFIG = MCELConfig.load();
        CommandRegistrationCallback.EVENT.register(MCELCommands::register);

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            // 要么开了公共模式，要么至少有一个网络，否则没东西可连
            if (!CONFIG.autoStart || (!CONFIG.publicMode && CONFIG.networks.isEmpty())) return;

            new Thread(() -> {
                // give the server a moment to finish booting, otherwise world data is half-ready
                try {
                    Thread.sleep(2000L);

                    MCELConfig.Network network;
                    if (CONFIG.publicMode) {
                        String peer = CONFIG.networks.isEmpty()
                                ? PublicNodes.findFastest().uri
                                : CONFIG.networks.get(0).peer;
                        network = new MCELConfig.Network("mcel-public", "mcel-public", peer);
                        LOGGER.info("[MCEL] 自动启动(公共模式): {}", "mcel-public");
                    } else {
                        network = CONFIG.networks.get(0);
                    }

                    // 注意这里要带完整 hostname（alias.mode），只传 alias 会让 magic DNS 名字少一截
                    EasyTierManager.start(network, CONFIG.ipv4, CONFIG.getTunnelHostname());
                    LOGGER.info("[MCEL] 自动启动隧道成功: {} (虚拟地址: {})", CONFIG.ipv4, CONFIG.fullAddress());
                } catch (Exception e) {
                    LOGGER.warn("[MCEL] 自动启动隧道失败: {}", e.getMessage());
                }
            }, "mcel-autostart").start();
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            try {
                EasyTierManager.stop();
            } catch (Exception ignored) {
            }
        });

        LOGGER.info("[MCEL] Minecraft Easy Link 已初始化 (26.2)");
    }
}
