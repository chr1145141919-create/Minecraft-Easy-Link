package com.mcel.server;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;

public class NodeSelector {
    public static final List<String> CANDIDATES = List.of("tcp://sh.vomiku.com:7910", "tcp://us01.225284.xyz:11010");
    public static final String FALLBACK = CANDIDATES.get(0);

    public static String selectBest() {
        String string = FALLBACK;
        long l = Long.MAX_VALUE;
        for (String string2 : CANDIDATES) {
            long l2 = NodeSelector.ping(string2);
            if (l2 < 0L || l2 >= l) continue;
            l = l2;
            string = string2;
        }
        return string;
    }

    public static String[] selectBestWithLatency() {
        String string = FALLBACK;
        long l = Long.MAX_VALUE;
        for (String string2 : CANDIDATES) {
            long l2 = NodeSelector.ping(string2);
            if (l2 < 0L || l2 >= l) continue;
            l = l2;
            string = string2;
        }
        return new String[]{string, l == Long.MAX_VALUE ? "-1" : String.valueOf(l)};
    }

    private static long ping(String string) {
        long l;
        int n;
        String string2 = string.replaceFirst("^[a-z]+://", "");
        int n2 = string2.lastIndexOf(58);
        if (n2 < 0) {
            return -1L;
        }
        String string3 = string2.substring(0, n2);
        try {
            n = Integer.parseInt(string2.substring(n2 + 1));
        }
        catch (NumberFormatException numberFormatException) {
            return -1L;
        }
        long start = System.currentTimeMillis();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(string3, n), 3000);
            return System.currentTimeMillis() - start;
        } catch (IOException e) {
            return -1L;
        }
    }
}

