package com.mcel.client;

import com.mcel.MCEL;
import com.mcel.common.PublicNodes;
import com.mcel.engine.EtTunnel;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;

/**
 * 单人游戏「对局域网开放」时，自动把本机局域网端口通过 EasyTier 公共网络穿透出去，
 * 好友在多人游戏里填 <名字>.<端口>.mcel（如 alice.54321.mcel）即可加入（无需密码）。
 * 纯 JVM 引擎：虚拟端口直接桥接到本机局域网端口。
 */
public class LanShareManager {
    private static final Random RANDOM = new Random();
    private static EtTunnel tunnel;
    private static String currentAddress;
    private static volatile boolean stopped = true;

    public static synchronized void onLanPublished(IntegratedServer server, int port) {
        Thread thread = new Thread(() -> start(server, port), "mcel-lan-share");
        thread.setDaemon(true);
        thread.start();
    }

    private static void start(IntegratedServer server, int port) {
        stopInternal(true);
        try {
            Minecraft mc = Minecraft.getInstance();
            String playerName = null;
            try {
                playerName = mc.getUser().getName();
            } catch (Throwable ignored) {
            }
            String alias = sanitizeAlias(playerName);
            String peer = PublicNodes.findFastest().uri;
            int ipLast = 200 + RANDOM.nextInt(50);
            String ipv4 = "10.144.144." + ipLast;
            EtTunnel started = EtTunnel.start(
                PublicNodes.PUBLIC_NETWORK_NAME,
                PublicNodes.PUBLIC_NETWORK_SECRET,
                peer,
                ipv4,
                alias,
                port,
                (level, msg) -> MCEL.LOGGER.debug("[EasyTier-LAN/{}] {}", level, msg)
            );
            synchronized (LanShareManager.class) {
                if (stopped) {
                    started.stop();
                    return;
                }
                tunnel = started;
                stopped = false;
                currentAddress = alias + "." + port + ".mcel";
            }
            chat("[MCEL] 局域网已通过 EasyTier 穿透分享！");
            chat("[MCEL] 好友在「多人游戏 → 添加服务器」填地址: " + currentAddress + "（无需密码）");
            chat("[MCEL] 本机局域网端口: " + port + " | 节点: " + peer);
        } catch (Throwable t) {
            MCEL.LOGGER.warn("[MCEL] 局域网穿透启动异常", t);
            chat("[MCEL] 局域网穿透启动失败: " + t.getMessage());
        }
    }

    public static synchronized void stop() {
        stopInternal(false);
    }

    private static void stopInternal(boolean silent) {
        stopped = true;
        EtTunnel t = tunnel;
        tunnel = null;
        if (t != null) {
            try {
                t.stop();
            } catch (Throwable ignored) {
            }
        }
        String addr = currentAddress;
        currentAddress = null;
        if (!silent && t != null) {
            chat("[MCEL] 局域网穿透已关闭" + (addr != null ? " (" + addr + ")" : ""));
        }
    }

    public static String getAddress() {
        return currentAddress;
    }

    private static String sanitizeAlias(String name) {
        String s = name == null ? "" : name.toLowerCase().replaceAll("[^a-z0-9_]", "");
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        if (s.length() < 2) {
            s = "lan" + (10 + RANDOM.nextInt(90));
        }
        return s;
    }

    private static void chat(String message) {
        try {
            Minecraft.getInstance().execute(() -> {
                try {
                    Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(Component.literal(message));
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }
}