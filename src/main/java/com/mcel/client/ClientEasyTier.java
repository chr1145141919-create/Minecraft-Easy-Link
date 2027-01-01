package com.mcel.client;

import com.mcel.MCEL;
import com.mcel.client.MCELClient;
import com.mcel.client.MCELClientConfig;
import com.mcel.common.PublicNodes;
import com.mcel.engine.EtTunnel;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 客户端隧道：纯 JVM EasyTier 引擎（EtTunnel / EtEngine）。
 * 不再依赖 SOCKS5 代理与 easytier-cli；本地转发直接把 127.0.0.1:端口 桥接到虚拟 IP:端口。
 */
public class ClientEasyTier {
    private static final AtomicReference<EtTunnel> TUNNEL = new AtomicReference<>();
    private static int tempForwardPort = 0;

    public static int getRpcPort() {
        // 纯 JVM 引擎内嵌 management-rpc，不再监听本地 rpc-portal
        return 0;
    }

    public static synchronized void join(MCELClientConfig.Network network) throws Exception {
        if (ClientEasyTier.isRunning()) {
            ClientEasyTier.leave();
        }
        String peer = (network.peer != null && !network.peer.isBlank()) ? network.peer.trim() : PublicNodes.findFastest().uri;
        String ipv4 = "10.144.144." + (100 + (int)(Math.random() * 50.0));
        MCEL.LOGGER.info("[MCEL] 客户端加入 EasyTier(JVM) 网络: {} (节点: {})", network.name, peer);
        EtTunnel tunnel = EtTunnel.start(network.name, network.secret, peer, ipv4, null, 0, (level, msg) -> {
            MCEL.LOGGER.debug("[EasyTier/{}] {}", level, msg);
        });
        TUNNEL.set(tunnel);
        tempForwardPort = 0;
        MCEL.LOGGER.info("[MCEL] EasyTier(JVM) 已启动，虚拟地址: {}", ipv4);
        ClientEasyTier.restorePersistentForwarders();
    }

    private static void restorePersistentForwarders() {
        EtTunnel tunnel = TUNNEL.get();
        if (tunnel == null) return;
        for (MCELClientConfig.ForwarderEntry forwarderEntry : MCELClient.CONFIG.forwarders) {
            try {
                tunnel.startForwarder(forwarderEntry.targetHost, forwarderEntry.targetPort, forwarderEntry.localPort);
                MCEL.LOGGER.info("[MCEL] 恢复持久转发: localhost:{} -> {}:{}", forwarderEntry.localPort, forwarderEntry.targetHost, forwarderEntry.targetPort);
            } catch (Exception exception) {
                MCEL.LOGGER.warn("[MCEL] 恢复持久转发失败 localhost:{}: {}", forwarderEntry.localPort, exception.getMessage());
            }
        }
    }

    public static synchronized void leave() {
        if (tempForwardPort != 0) {
            tempForwardPort = 0;
        }
        EtTunnel tunnel = TUNNEL.getAndSet(null);
        if (tunnel != null) {
            tunnel.stop();
        }
    }

    public static boolean isRunning() {
        EtTunnel tunnel = TUNNEL.get();
        return tunnel != null && tunnel.isRunning();
    }

    public static int getSocksPort() {
        // 兼容旧接口：不再有 SOCKS5
        return 0;
    }

    public static synchronized int startForwarder(String host, int port) throws Exception {
        EtTunnel tunnel = TUNNEL.get();
        if (tunnel == null || !tunnel.isRunning()) {
            throw new IllegalStateException("隧道未运行");
        }
        if (tempForwardPort != 0) {
            tunnel.stopForwarder(tempForwardPort);
            tempForwardPort = 0;
        }
        int local = tunnel.startForwarder(host, port, 0);
        tempForwardPort = local;
        MCEL.LOGGER.info("[MCEL] 临时转发已启动: localhost:{} -> {}:{}", local, host, port);
        return local;
    }

    public static synchronized int startPersistentForwarder(String serverName, String host, int port, int localPort) throws Exception {
        EtTunnel tunnel = TUNNEL.get();
        if (tunnel == null || !tunnel.isRunning()) {
            throw new IllegalStateException("隧道未运行");
        }
        MCELClient.CONFIG.forwarders.removeIf(forwarderEntry -> forwarderEntry.serverName.equals(serverName));
        // 同端口如果已有旧转发先停掉，否则新转发会被挤到下一个端口
        tunnel.stopForwarder(localPort);
        int local = tunnel.startForwarder(host, port, localPort);
        MCELClient.CONFIG.forwarders.add(new MCELClientConfig.ForwarderEntry(serverName, host, port, local));
        MCELClient.CONFIG.save();
        MCEL.LOGGER.info("[MCEL] 持久转发已启动: localhost:{} -> {}:{} ({})", local, host, port, serverName);
        return local;
    }

    public static int findForwarderPort() {
        for (int port = 25570; port < 25670; port++) {
            try (ServerSocket serverSocket = new ServerSocket()) {
                serverSocket.bind(new InetSocketAddress("127.0.0.1", port));
                return port;
            } catch (IOException exception) {
            }
        }
        return 25570;
    }

    /** 查询路由表中 hostname 对应的虚拟 IPv4（替代原来解析 easytier-cli peer 表） */
    public static String lookupPeer(String hostname) {
        EtTunnel tunnel = TUNNEL.get();
        if (tunnel == null || !tunnel.isRunning()) return null;
        return tunnel.lookupPeer(hostname);
    }
}