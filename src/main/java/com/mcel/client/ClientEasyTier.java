package com.mcel.client;

import com.mcel.MCEL;
import com.mcel.client.MCELClient;
import com.mcel.client.MCELClientConfig;
import com.mcel.client.Socks5Forwarder;
import com.mcel.common.EasyTierLocator;
import com.mcel.common.PublicNodes;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class ClientEasyTier {
    private static Process process;
    private static int socksPort;
    private static int rpcPort;
    private static Socks5Forwarder tempForwarder;
    private static final List<Socks5Forwarder> persistentForwarders;

    public static int getRpcPort() {
        return rpcPort;
    }

    public static synchronized void join(MCELClientConfig.Network network) throws Exception {
        String string;
        if (ClientEasyTier.isRunning()) {
            ClientEasyTier.leave();
        }
        if ((string = EasyTierLocator.locate(null)) == null) {
            throw new RuntimeException("\u672a\u627e\u5230 easytier-core");
        }
        socksPort = ClientEasyTier.findAvailablePort(11080);
        rpcPort = ClientEasyTier.findAvailablePort(15890);
        ArrayList<String> arrayList = new ArrayList<String>();
        arrayList.add(string);
        arrayList.add("--ipv4");
        arrayList.add("10.144.144." + (100 + (int)(Math.random() * 50.0)));
        arrayList.add("--network-name");
        arrayList.add(network.name);
        arrayList.add("--network-secret");
        arrayList.add(network.secret);
        if (network.peer != null && !network.peer.isBlank()) {
            arrayList.add("--peers");
            arrayList.add(network.peer);
        } else {
            arrayList.add("--peers");
            arrayList.add(PublicNodes.findFastest().uri);
        }
        arrayList.add("--rpc-portal");
        arrayList.add("127.0.0.1:" + rpcPort);
        arrayList.add("--no-tun");
        arrayList.add("--no-listener");
        // 客户端要走 SOCKS5 接虚拟地址 alias.mode.mcel，必须开 magic DNS 解析
        arrayList.add("--accept-dns");
        arrayList.add("--tld-dns-zone");
        arrayList.add("mcel.");
        arrayList.add("--socks5");
        arrayList.add(String.valueOf(socksPort));
        MCEL.LOGGER.info("[MCEL] \u5ba2\u6237\u7aef\u52a0\u5165 EasyTier \u7f51\u7edc: {} (SOCKS5\u7aef\u53e3: {})", network.name, socksPort);
        ProcessBuilder processBuilder = new ProcessBuilder(arrayList);
        processBuilder.redirectErrorStream(true);
        process = processBuilder.start();
        StringBuilder stringBuilder = new StringBuilder();
        Thread thread = new Thread(() -> {
            try (BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(process.getInputStream()));){
                String line;
                while ((line = bufferedReader.readLine()) != null) {
                    MCEL.LOGGER.debug("[EasyTier] {}", line);
                    if (stringBuilder.length() >= 2000) continue;
                    stringBuilder.append(line).append("\n");
                }
            }
            catch (Exception exception) {
            }
        }, "mcel-client-et-reader");
        thread.setDaemon(true);
        thread.start();
        Thread.sleep(2500L);
        if (!process.isAlive()) {
            String string2 = stringBuilder.toString();
            String[] stringArray = string2.trim().split("\n");
            StringBuilder stringBuilder2 = new StringBuilder();
            int n = 0;
            for (int i = stringArray.length - 1; i >= 0 && n < 3; --i) {
                if (stringArray[i].isBlank()) continue;
                stringBuilder2.insert(0, stringArray[i].trim() + " | ");
                ++n;
            }
            throw new RuntimeException("EasyTier \u542f\u52a8\u5931\u8d25: " + (stringBuilder2.length() > 0 ? stringBuilder2.substring(0, stringBuilder2.length() - 3) : "\u8fdb\u7a0b\u7acb\u5373\u9000\u51fa"));
        }
        MCEL.LOGGER.info("[MCEL] EasyTier \u5df2\u542f\u52a8\uff0cSOCKS5\u4ee3\u7406: 127.0.0.1:{}", socksPort);
        ClientEasyTier.restorePersistentForwarders();
    }

    private static void restorePersistentForwarders() {
        ClientEasyTier.stopPersistentForwarders();
        for (MCELClientConfig.ForwarderEntry forwarderEntry : MCELClient.CONFIG.forwarders) {
            try {
                Socks5Forwarder socks5Forwarder = new Socks5Forwarder("127.0.0.1", socksPort, forwarderEntry.targetHost, forwarderEntry.targetPort);
                socks5Forwarder.startOnPort(forwarderEntry.localPort);
                persistentForwarders.add(socks5Forwarder);
                MCEL.LOGGER.info("[MCEL] \u6062\u590d\u6301\u4e45\u8f6c\u53d1: localhost:{} -> {}:{}", new Object[]{forwarderEntry.localPort, forwarderEntry.targetHost, forwarderEntry.targetPort});
            }
            catch (Exception exception) {
                MCEL.LOGGER.warn("[MCEL] \u6062\u590d\u6301\u4e45\u8f6c\u53d1\u5931\u8d25 localhost:{}: {}", forwarderEntry.localPort, exception.getMessage());
            }
        }
    }

    private static void stopPersistentForwarders() {
        for (Socks5Forwarder socks5Forwarder : persistentForwarders) {
            socks5Forwarder.stop();
        }
        persistentForwarders.clear();
    }

    public static synchronized void leave() {
        if (tempForwarder != null) {
            tempForwarder.stop();
            tempForwarder = null;
        }
        ClientEasyTier.stopPersistentForwarders();
        if (process != null && process.isAlive()) {
            process.destroy();
            try {
                process.waitFor(3L, TimeUnit.SECONDS);
            }
            catch (InterruptedException interruptedException) {
            }
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        process = null;
    }

    public static boolean isRunning() {
        return process != null && process.isAlive();
    }

    public static int getSocksPort() {
        return socksPort;
    }

    public static synchronized int startForwarder(String string, int n) throws Exception {
        if (tempForwarder != null) {
            tempForwarder.stop();
            tempForwarder = null;
        }
        tempForwarder = new Socks5Forwarder("127.0.0.1", socksPort, string, n);
        int n2 = tempForwarder.start();
        MCEL.LOGGER.info("[MCEL] \u4e34\u65f6\u8f6c\u53d1\u5df2\u542f\u52a8: localhost:{} -> {}:{}", new Object[]{n2, string, n});
        return n2;
    }

    public static synchronized int startPersistentForwarder(String string, String string2, int n, int n2) throws Exception {
        MCELClient.CONFIG.forwarders.removeIf(forwarderEntry -> forwarderEntry.serverName.equals(string));
        Socks5Forwarder socks5Forwarder = new Socks5Forwarder("127.0.0.1", socksPort, string2, n);
        socks5Forwarder.startOnPort(n2);
        persistentForwarders.add(socks5Forwarder);
        MCELClient.CONFIG.forwarders.add(new MCELClientConfig.ForwarderEntry(string, string2, n, n2));
        MCELClient.CONFIG.save();
        MCEL.LOGGER.info("[MCEL] \u6301\u4e45\u8f6c\u53d1\u5df2\u542f\u52a8: localhost:{} -> {}:{} ({})", new Object[]{n2, string2, n, string});
        return n2;
    }

    public static int findForwarderPort() {
        return ClientEasyTier.findAvailablePort(25570);
    }

    private static int findAvailablePort(int start) {
        int port = start;
        while (port < start + 100) {
            try (ServerSocket ss = new ServerSocket(port)) {
                return port;
            } catch (IOException e) {
                ++port;
            }
        }
        return start;
    }

    static {
        socksPort = 11080;
        rpcPort = 15890;
        persistentForwarders = new ArrayList<Socks5Forwarder>();
    }
}

