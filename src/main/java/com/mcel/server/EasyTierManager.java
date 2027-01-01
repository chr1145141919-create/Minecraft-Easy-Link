package com.mcel.server;

import com.mcel.MCEL;
import com.mcel.common.PublicNodes;
import com.mcel.engine.EtTunnel;
import com.mcel.server.MCELConfig;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 服务端隧道：纯 JVM EasyTier 引擎（EtTunnel / EtEngine），不再拉起外部 easytier-core 进程。
 */
public class EasyTierManager {
    private static final AtomicReference<EtTunnel> TUNNEL = new AtomicReference<>();
    // fallback 节点，第二个官方域名经常解析不出来，留着但别太指望
    private static final String[] PUBLIC_PEERS = new String[]{"tcp://et1.fuis.top:11010", "tcp://183.230.36.171:11010", "tcp://easytier.weiai.org.cn:11010", "tcp://us01.225284.xyz:11010"};

    public static synchronized String start(MCELConfig.Network network, String ipv4, String hostname) throws Exception {
        if (EasyTierManager.isRunning()) {
            EasyTierManager.stop();
        }
        String peer = (network.peer != null && !network.peer.isBlank()) ? network.peer.trim() : EasyTierManager.findBestPeer();
        boolean isPublic = PublicNodes.PUBLIC_NETWORK_NAME.equals(network.name);
        String effectiveIpv4 = ipv4;
        if (isPublic && hostname != null && !hostname.isBlank()) {
            String name = hostname.trim();
            if (EasyTierManager.publicAliasExists(peer, name)) {
                throw new Exception("已经存在这个公共服务器了，请换个域名再试");
            }
            effectiveIpv4 = PublicNodes.publicServerIp(name);
        }
        int localPort = new ServerModeDetector().detectPort();
        // 服务端虚拟端口固定 25565（好友地址不需要写端口，不管本机 MC 端口是不是 25565）
        int virtualPort = 25565;
        MCEL.LOGGER.info("[MCEL] 启动 EasyTier(JVM): network={} peer={} ipv4={} hostname={} 虚拟端口={} -> 本机端口={}", network.name, peer, effectiveIpv4, hostname, virtualPort, localPort);
        EtTunnel tunnel = EtTunnel.start(network.name, network.secret, peer, effectiveIpv4, hostname, virtualPort, localPort, (level, msg) -> {
            if ("ERROR".equals(level) || "WARN".equals(level)) {
                MCEL.LOGGER.warn("[EasyTier/{}] {}", level, msg);
            }
        });
        TUNNEL.set(tunnel);
        MCEL.LOGGER.info("[MCEL] EasyTier(JVM) 已启动，虚拟端口 {} 已桥接到本机 127.0.0.1:{}", virtualPort, localPort);
        return effectiveIpv4;
    }

    /** 用临时客户端身份进公共网络查一下有没有同名 hostname 的服务器在跑 */
    private static boolean publicAliasExists(String peerUri, String alias) {
        EtTunnel probe = null;
        try {
            String probeIp = "10.144.144." + (150 + new java.util.Random().nextInt(50));
            probe = EtTunnel.start(PublicNodes.PUBLIC_NETWORK_NAME, PublicNodes.PUBLIC_NETWORK_SECRET, peerUri, probeIp, null, 0, null);
            for (int i = 0; i < 6; i++) {
                Thread.sleep(700L);
                if (probe.lookupPeer(alias) != null) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            MCEL.LOGGER.warn("[MCEL] 公共服务器名检测失败，放行: {}", t.getMessage());
            return false;
        } finally {
            if (probe != null) {
                try {
                    probe.stop();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static synchronized void stop() {
        EtTunnel tunnel = TUNNEL.getAndSet(null);
        if (tunnel != null) {
            tunnel.stop();
        }
    }

    public static boolean isRunning() {
        EtTunnel tunnel = TUNNEL.get();
        return tunnel != null && tunnel.isRunning();
    }

    public static String listPeers() throws Exception {
        EtTunnel tunnel = TUNNEL.get();
        if (tunnel == null || !tunnel.isRunning()) {
            return "隧道未运行";
        }
        return tunnel.listPeersText();
    }

    public static String findBestPeer() {
        String best = PUBLIC_PEERS[0];
        long bestLatency = Long.MAX_VALUE;
        for (String peer : PUBLIC_PEERS) {
            try {
                String stripped = peer.replaceFirst("^[a-z]+://", "");
                int slash = stripped.indexOf('/');
                if (slash > 0) stripped = stripped.substring(0, slash);
                String host = stripped.substring(0, stripped.lastIndexOf(':'));
                int port = Integer.parseInt(stripped.substring(stripped.lastIndexOf(':') + 1));
                long start = System.currentTimeMillis();
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(host, port), 3000);
                }
                long latency = System.currentTimeMillis() - start;
                MCEL.LOGGER.info("[MCEL] 节点 {} 延迟: {}ms", peer, latency);
                if (latency >= bestLatency) continue;
                bestLatency = latency;
                best = peer;
            }
            catch (Exception exception) {
                MCEL.LOGGER.warn("[MCEL] 节点 {} 不可达: {}", peer, exception.getMessage());
            }
        }
        return best;
    }
}