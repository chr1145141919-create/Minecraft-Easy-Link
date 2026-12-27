package com.mcel.server;

import com.mcel.MCEL;
import com.mcel.common.EasyTierLocator;
import com.mcel.server.MCELConfig;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

public class EasyTierManager {
    private static Process process;
    // fallback 节点，第二个官方域名经常解析不出来，留着但别太指望
    private static final String[] PUBLIC_PEERS;

    public static synchronized void start(MCELConfig.Network network, String string, String string2) throws Exception {
        String string3;
        if (EasyTierManager.isRunning()) {
            EasyTierManager.stop();
        }
        if ((string3 = EasyTierLocator.locate(null)) == null) {
            throw new RuntimeException("\u672a\u627e\u5230 easytier-core\uff0c\u8bf7\u5148\u5b89\u88c5 EasyTier");
        }
        ArrayList<String> arrayList = new ArrayList<String>();
        arrayList.add(string3);
        arrayList.add("--ipv4");
        arrayList.add(string);
        arrayList.add("--network-name");
        arrayList.add(network.name);
        arrayList.add("--network-secret");
        arrayList.add(network.secret);
        if (network.peer != null && !network.peer.isBlank()) {
            arrayList.add("--peers");
            arrayList.add(network.peer);
        } else {
            arrayList.add("--peers");
            arrayList.add(PUBLIC_PEERS[0]);
        }
        if (string2 != null && !string2.isBlank()) {
            arrayList.add("--hostname");
            arrayList.add(string2);
        }
        if (string2 != null && !string2.isBlank()) {
            arrayList.add("--tld-dns-zone");
            arrayList.add("mcel.");
        }
        arrayList.add("--no-tun");
        MCEL.LOGGER.info("[MCEL] \u542f\u52a8 EasyTier: {}", String.join(" ", arrayList));
        ProcessBuilder processBuilder = new ProcessBuilder(arrayList);
        processBuilder.redirectErrorStream(true);
        process = processBuilder.start();
        Thread thread = new Thread(() -> {
            try (BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(process.getInputStream()));){
                String line;
                while ((line = bufferedReader.readLine()) != null) {
                    if (!line.contains("ERROR") && !line.contains("error")) continue;
                    MCEL.LOGGER.warn("[EasyTier] {}", line);
                }
            }
            catch (Exception exception) {
            }
        }, "mcel-easytier-reader");
        thread.setDaemon(true);
        thread.start();
        Thread.sleep(1500L);
        if (!process.isAlive()) {
            throw new RuntimeException("EasyTier \u542f\u52a8\u5931\u8d25\uff0c\u8fdb\u7a0b\u5df2\u9000\u51fa");
        }
    }

    public static synchronized void stop() {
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

    public static String listPeers() throws Exception {
        String string = EasyTierLocator.locateCli(null);
        if (string == null) {
            return "\u672a\u627e\u5230 easytier-cli";
        }
        Process process = new ProcessBuilder(string, "peer").redirectErrorStream(true).start();
        byte[] byArray = process.getInputStream().readAllBytes();
        process.waitFor(5L, TimeUnit.SECONDS);
        return new String(byArray, StandardCharsets.UTF_8);
    }

    public static String findBestPeer() {
        String best = PUBLIC_PEERS[0];
        long bestLatency = Long.MAX_VALUE;
        for (String peer : PUBLIC_PEERS) {
            try {
                String stripped = peer.replaceFirst("^[a-z]+://", "");
                String host = stripped.substring(0, stripped.lastIndexOf(':'));
                int port = Integer.parseInt(stripped.substring(stripped.lastIndexOf(':') + 1));
                long start = System.currentTimeMillis();
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(host, port), 3000);
                }
                long latency = System.currentTimeMillis() - start;
                MCEL.LOGGER.info("[MCEL] \u8282\u70b9 {} \u5ef6\u8fdf: {}ms", peer, latency);
                if (latency >= bestLatency) continue;
                bestLatency = latency;
                best = peer;
            }
            catch (Exception exception) {
                MCEL.LOGGER.warn("[MCEL] \u8282\u70b9 {} \u4e0d\u53ef\u8fbe: {}", peer, exception.getMessage());
            }
        }
        return best;
    }

    static {
        PUBLIC_PEERS = new String[]{"tcp://et1.fuis.top:11010", "tcp://183.230.36.171:11010", "tcp://easytier.weiai.org.cn:11010", "tcp://us01.225284.xyz:11010", "wss://et.chinokou.cn"};
    }
}

