package com.mcel.common;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.util.stream.Stream;

public class BundledEasytier {
    private static final Path BASE = Paths.get(System.getProperty("user.home", "."), ".mcel", "easytier");

    public static String ensureCore() {
        return BundledEasytier.ensure("easytier-core");
    }

    public static String ensureCli() {
        return BundledEasytier.ensure("easytier-cli");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private static String platformDir() {
        boolean bl;
        String string = System.getProperty("os.name", "").toLowerCase();
        String string2 = System.getProperty("os.arch", "").toLowerCase();
        boolean bl2 = bl = string2.contains("aarch64") || string2.contains("arm64");
        if (string.contains("win")) {
            return bl ? "windows-arm64" : "windows-x86_64";
        }
        if (string.contains("mac")) {
            return bl ? "macos-aarch64" : "macos-x86_64";
        }
        if (string.contains("linux")) {
            return bl ? "linux-aarch64" : "linux-x86_64";
        }
        return null;
    }

    /*
     * Enabled aggressive block sorting
     * Enabled unnecessary exception pruning
     * Enabled aggressive exception aggregation
     */
    private static synchronized String ensure(String string) {
        String string3 = BundledEasytier.platformDir();
        if (string3 == null) {
            return null;
        }
        String string4 = string + (BundledEasytier.isWindows() ? ".exe" : "");
        try {
            Path path2 = BASE.resolve(string3);
            Files.createDirectories(path2, new FileAttribute[0]);
            BundledEasytier.cleanupOtherPlatforms(string3);
            Path path = path2.resolve(string4);
            if (Files.isExecutable(path)) {
                return path.toAbsolutePath().toString();
            }
            String string5 = "/bin/" + string3 + "/" + string4;
            try (InputStream inputStream = BundledEasytier.class.getResourceAsStream(string5);){
                if (inputStream == null) {
                    String string2 = null;
                    return string2;
                }
                Files.copy(inputStream, path, StandardCopyOption.REPLACE_EXISTING);
            }
            path.toFile().setExecutable(true, false);
            if (!Files.isExecutable(path)) return null;
            String string2 = path.toAbsolutePath().toString();
            return string2;
        }
        catch (Exception exception) {
            return null;
        }
    }

    private static void cleanupOtherPlatforms(String string) {
        try {
            if (!Files.isDirectory(BASE, new LinkOption[0])) {
                return;
            }
            try (Stream<Path> stream = Files.list(BASE)) {
                for (Path path : (Iterable<Path>) stream::iterator) {
                    String string2 = path.getFileName().toString();
                    if (!Files.isDirectory(path, new LinkOption[0]) || string2.equals(string) || !string2.startsWith("macos-") && !string2.startsWith("windows-") && !string2.startsWith("linux-")) continue;
                    BundledEasytier.deleteRecursively(path);
                }
            }
        }
        catch (Exception exception) {
        }
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (Files.isDirectory(path, new LinkOption[0])) {
            try (Stream<Path> stream = Files.list(path);){
                for (Path path2 : (Iterable<Path>) stream::iterator) {
                    BundledEasytier.deleteRecursively(path2);
                }
            }
        }
        Files.deleteIfExists(path);
    }
}

