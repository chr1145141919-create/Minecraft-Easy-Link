package com.mcel.server;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.function.Consumer;

public class ConsolePrompt {
    private static final BufferedReader READER = new BufferedReader(new InputStreamReader(System.in));
    private static Consumer<String> pending;
    private static Thread readerThread;

    public static synchronized void readLine(Consumer<String> consumer) {
        pending = consumer;
        if (readerThread == null || !readerThread.isAlive()) {
            readerThread = new Thread(() -> {
                try {
                    String line = READER.readLine();
                    Consumer<String> cb = pending;
                    pending = null;
                    if (cb != null) {
                        cb.accept(line);
                    }
                } catch (Exception e) {
                    Consumer<String> cb = pending;
                    pending = null;
                    if (cb != null) cb.accept(null);
                }
            }, "mcel-console-prompt");
            readerThread.setDaemon(true);
            readerThread.start();
        }
    }
}

