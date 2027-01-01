package com.mcel.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

public class ServerModeDetector {
    public static final String SUFFIX = "mcel";

    public String detectMode() {
        String string = System.getProperty("user.dir", ".");
        Path path = Path.of(string, "server.properties");
        try {
            if (Files.exists(path, new LinkOption[0])) {
                for (String string2 : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    if (!string2.startsWith("gamemode=")) continue;
                    String string3 = string2.substring("gamemode=".length()).trim().toLowerCase();
                    if (string3.startsWith("creative")) {
                        return "creative";
                    }
                    if (string3.startsWith("adventure")) {
                        return "adventure";
                    }
                    if (string3.startsWith("spectator")) {
                        return "spectator";
                    }
                    return "survival";
                }
            }
        }
        catch (IOException iOException) {
        }
        return "survival";
    }

    public String buildAlias(String string) {
        return string + "." + this.detectMode() + ".mcel";
    }

    public boolean isValidAliasPart(String string) {
        return string != null && string.matches("[a-zA-Z0-9_]{2,10}");
    }

    public int detectPort() {
        Path path = Path.of(System.getProperty("user.dir", "."), "server.properties");
        try {
            if (Files.exists(path, new LinkOption[0])) {
                for (String string : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    if (!string.startsWith("server-port=")) continue;
                    try {
                        return Integer.parseInt(string.substring("server-port=".length()).trim());
                    }
                    catch (NumberFormatException numberFormatException) {
                    }
                }
            }
        }
        catch (IOException iOException) {
        }
        return 25565;
    }
}

