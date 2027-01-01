package com.mcel.common;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

public class PublicNodes {
    public static final String PUBLIC_NETWORK_NAME = "mcel-public";
    public static final String PUBLIC_NETWORK_SECRET = "mcel-public";
    public static final List<Node> NODES = new ArrayList<Node>();

    public static List<Node> byRegion(String string) {
        ArrayList<Node> arrayList = new ArrayList<Node>();
        for (Node node : NODES) {
            if (!node.region.contains(string)) continue;
            arrayList.add(node);
        }
        return arrayList;
    }

    public static List<Node> relayNodes() {
        ArrayList<Node> arrayList = new ArrayList<Node>();
        for (Node node : NODES) {
            if (!node.relay) continue;
            arrayList.add(node);
        }
        return arrayList;
    }

    /** peer 为空/空白时回退到当前最快的公共节点 */
    public static String resolvePeer(String uri) {
        if (uri != null && !uri.isBlank()) {
            return uri.trim();
        }
        return PublicNodes.findFastest().uri;
    }

    /** 公共网络里服务端的虚拟 IP：按服务器名稳定映射到 10.144.144.2~99，避免多个公共服都用默认 .1 冲突 */
    public static String publicServerIp(String alias) {
        int h = 0;
        if (alias != null) {
            for (int i = 0; i < alias.length(); i++) {
                h = h * 31 + alias.charAt(i);
            }
        }
        return "10.144.144." + (2 + Math.floorMod(h, 98));
    }

    public static Node findFastest() {
        Node node = null;
        long l = Long.MAX_VALUE;
        for (Node node2 : NODES) {
            long l2 = PublicNodes.ping(node2);
            if (l2 <= 0L) {
                continue;
            }
            // wss 走的是 CDN，TCP 握手到边缘节点很快，但实际中转要绕远，加一笔固定预算免得它抢第一
            if (node2.uri.startsWith("wss")) {
                l2 += 120L;
            }
            if (l2 >= l) {
                continue;
            }
            l = l2;
            node = node2;
        }
        if (node != null) {
            return node;
        }
        // 全部 ping 不通时兜底第一个；原来写 get(1)，节点被删到只剩一个就越界了
        if (NODES.isEmpty()) {
            throw new IllegalStateException("PublicNodes.NODES is empty");
        }
        return NODES.get(0);
    }

    public static long ping(Node node) {
        try {
            // 去掉 tcp:// 前缀再拆 host:port，直接 split(":") 会拿到空串
            String stripped = node.uri.replaceFirst("^[a-z]+://", "");
            int slash = stripped.indexOf('/');
            if (slash > 0) {
                stripped = stripped.substring(0, slash);
            }
            int idx = stripped.lastIndexOf(':');
            String host;
            int port;
            if (idx < 0) {
                // wss:// 这类不写端口的，按 443 试；写死 tcp 默认端口会直接探错服务
                host = stripped;
                port = node.uri.startsWith("wss") || node.uri.startsWith("https") ? 443 : 11010;
            } else {
                host = stripped.substring(0, idx);
                port = Integer.parseInt(stripped.substring(idx + 1));
            }
            long start = System.currentTimeMillis();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), 1500);
                return System.currentTimeMillis() - start;
            }
        }
        catch (Exception exception) {
            return -1L;
        }
    }

    static {
        NODES.add(new Node("\u91cd\u5e86\u79fb\u52a8", "\u897f\u5357-\u91cd\u5e86", "tcp://183.230.36.171:11010", true));
        NODES.add(new Node("\u6b66\u6c49\u706b\u5c71\u4e91", "\u534e\u4e2d-\u6b66\u6c49", "tcp://et1.fuis.top:11010", true));
        NODES.add(new Node("\u7f8e\u56fd\u9ad8\u9632", "\u7f8e\u6d32-\u7f8e\u56fd", "tcp://us01.225284.xyz:11010", true));
        NODES.add(new Node("\u53a6\u95e8\u7535\u4fe1", "\u534e\u4e1c-\u53a6\u95e8", "tcp://easytier.weiai.org.cn:11010", true));
    }

    public static class Node {
        public final String name;
        public final String region;
        public final String uri;
        public final boolean relay;

        public Node(String string, String string2, String string3, boolean bl) {
            this.name = string;
            this.region = string2;
            this.uri = string3;
            this.relay = bl;
        }

        public String toString() {
            return String.format("%s [%s] %s%s", this.name, this.region, this.uri, this.relay ? " (\u53ef\u4e2d\u8f6c)" : "");
        }
    }
}

