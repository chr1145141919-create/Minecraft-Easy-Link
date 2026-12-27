package com.mcel.client;

import com.mcel.MCEL;
import com.mcel.client.MCELClientConfig;
import com.mcel.common.EasyTierInstaller;
import com.mcel.common.EasyTierLocator;
import net.fabricmc.api.ClientModInitializer;

public class MCELClient
implements ClientModInitializer {
    public static MCELClientConfig CONFIG;

    public void onInitializeClient() {
        try {
            CONFIG = MCELClientConfig.load();
        }
        catch (Exception exception) {
            MCEL.LOGGER.error("[MCEL] \u5ba2\u6237\u7aef\u914d\u7f6e\u52a0\u8f7d\u5931\u8d25\uff0c\u4f7f\u7528\u9ed8\u8ba4\u914d\u7f6e", (Throwable)exception);
            CONFIG = new MCELClientConfig();
        }
        new Thread(() -> {
            try {
                String string = EasyTierLocator.locate(null);
                if (string == null) {
                    MCEL.LOGGER.info("[MCEL] \u5ba2\u6237\u7aef\u672a\u68c0\u6d4b\u5230 EasyTier\uff0c\u6b63\u5728\u81ea\u52a8\u5b89\u88c5...");
                    EasyTierInstaller.InstallResult installResult = EasyTierInstaller.install();
                    if (installResult.success) {
                        MCEL.LOGGER.info("[MCEL] EasyTier \u5b89\u88c5\u6210\u529f: {}", installResult.easytierCorePath);
                    } else {
                        MCEL.LOGGER.error("[MCEL] EasyTier \u81ea\u52a8\u5b89\u88c5\u5931\u8d25: {}", installResult.message);
                    }
                } else {
                    MCEL.LOGGER.info("[MCEL] \u5ba2\u6237\u7aef\u5df2\u68c0\u6d4b\u5230 EasyTier: {}", string);
                }
            }
            catch (Exception exception) {
                MCEL.LOGGER.error("[MCEL] \u5ba2\u6237\u7aef\u81ea\u52a8\u521d\u59cb\u5316\u5931\u8d25", (Throwable)exception);
            }
        }, "mcel-client-autosetup").start();
        MCEL.LOGGER.info("[MCEL] \u5ba2\u6237\u7aef\u521d\u59cb\u5316\u5b8c\u6210 (26.2)");
    }
}

