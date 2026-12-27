package com.mcel.common;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.Comparator;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class EasyTierInstaller {
    private static final String GITHUB_API = "https://api.github.com/repos/EasyTier/EasyTier/releases/latest";
    private static final Duration TIMEOUT = Duration.ofSeconds(30L);

    public static InstallResult install() {
        InstallResult result = new InstallResult();
        Path temp = null;
        try {
            String platform = EasyTierInstaller.detectPlatform();
            if (platform == null) {
                result.success = false;
                result.message = "不支持的操作系统/架构: " + System.getProperty("os.name") + " / " + System.getProperty("os.arch");
                return result;
            }
            String[] asset = EasyTierInstaller.findAsset(platform);
            if (asset == null) {
                result.success = false;
                result.message = "未找到适合 " + platform + " 的 EasyTier 发行包";
                return result;
            }
            String url = asset[0];
            String assetName = asset[1];

            temp = Files.createTempDirectory("mcel-easytier-install");
            Path archive = temp.resolve(assetName);
            EasyTierInstaller.download(url, archive);
            Path extracted = temp.resolve("extracted");
            Files.createDirectories(extracted);
            EasyTierInstaller.extract(archive, extracted);

            Path core = EasyTierInstaller.findBinary(extracted, "easytier-core");
            if (core == null) {
                result.success = false;
                result.message = "解压后未找到 easytier-core";
                return result;
            }
            Path cli = EasyTierInstaller.findBinary(extracted, "easytier-cli");

            Path installDir = EasyTierInstaller.getInstallDir();
            Files.createDirectories(installDir);
            Path coreTarget = installDir.resolve("easytier-core");
            Files.copy(core, coreTarget, StandardCopyOption.REPLACE_EXISTING);
            EasyTierInstaller.makeExecutable(coreTarget);
            if (cli != null) {
                Path cliTarget = installDir.resolve("easytier-cli");
                Files.copy(cli, cliTarget, StandardCopyOption.REPLACE_EXISTING);
                EasyTierInstaller.makeExecutable(cliTarget);
            }
            EasyTierInstaller.removeQuarantine(installDir);

            result.success = true;
            result.easytierCorePath = coreTarget.toAbsolutePath().toString();
            result.message = "EasyTier 已安装到: " + installDir;
            return result;
        } catch (Exception e) {
            result.success = false;
            result.message = "安装失败: " + e.getMessage();
            return result;
        } finally {
            // 不管成功失败都把临时目录清掉
            if (temp != null) {
                try {
                    EasyTierInstaller.deleteRecursively(temp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static String detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "").toLowerCase();
        boolean arm = arch.contains("aarch64") || arch.contains("arm");
        if (os.contains("mac") || os.contains("darwin")) {
            return arm ? "easytier-macos-aarch64" : "easytier-macos-x64";
        }
        if (os.contains("linux")) {
            return arm ? "easytier-linux-aarch64" : "easytier-linux-x64";
        }
        if (os.contains("win")) {
            return arm ? "easytier-windows-aarch64" : "easytier-windows-x64";
        }
        return null;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private static String[] findAsset(String platform) {
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NORMAL).build();
            HttpRequest req = HttpRequest.newBuilder().uri(URI.create(GITHUB_API)).build();
            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200) {
                JsonObject body = JsonParser.parseString(resp.body()).getAsJsonObject();
                JsonArray assets = body.getAsJsonArray("assets");
                for (JsonElement el : assets) {
                    JsonObject asset = el.getAsJsonObject();
                    String name = asset.get("name").getAsString();
                    if (!name.contains(platform)) continue;
                    if (!name.endsWith(".tar.gz") && !name.endsWith(".zip")) continue;
                    return new String[]{asset.get("browser_download_url").getAsString(), name};
                }
            }
        } catch (Exception ignored) {
        }
        // GitHub API 没拿到就直接拼 latest 下载地址
        String ext = isWindows() ? ".zip" : ".tar.gz";
        String url = "https://github.com/EasyTier/EasyTier/releases/latest/download/" + platform + ext;
        return new String[]{url, platform + ext};
    }

    private static void download(String url, Path target) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpRequest req = HttpRequest.newBuilder().uri(URI.create(url)).build();
        HttpResponse<Path> resp = client.send(req, HttpResponse.BodyHandlers.ofFile(target));
        if (resp.statusCode() != 200) {
            throw new IOException("下载失败 HTTP " + resp.statusCode() + ": " + url);
        }
    }

    private static void extract(Path archive, Path dest) throws Exception {
        String name = archive.getFileName().toString().toLowerCase();
        if (name.endsWith(".tar.gz") || name.endsWith(".tgz")) {
            ProcessBuilder pb = new ProcessBuilder("tar", "-xzf", archive.toString(), "-C", dest.toString());
            pb.redirectErrorStream(true);
            pb.start().waitFor();
        } else if (name.endsWith(".zip")) {
            try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(archive))) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    Path out = dest.resolve(entry.getName());
                    if (entry.isDirectory()) {
                        Files.createDirectories(out);
                    } else {
                        Files.createDirectories(out.getParent());
                        Files.copy(zis, out, StandardCopyOption.REPLACE_EXISTING);
                    }
                    zis.closeEntry();
                }
            }
        }
    }

    private static Path findBinary(Path dir, String binary) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            return walk.filter(Files::isRegularFile).filter(p -> {
                String n = p.getFileName().toString();
                return n.equals(binary) || n.equals(binary + ".exe");
            }).findFirst().orElse(null);
        }
    }

    private static void makeExecutable(Path p) throws IOException {
        if (isWindows()) return;
        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(p);
            perms.add(PosixFilePermission.OWNER_EXECUTE);
            perms.add(PosixFilePermission.GROUP_EXECUTE);
            perms.add(PosixFilePermission.OTHERS_EXECUTE);
            Files.setPosixFilePermissions(p, perms);
        } catch (UnsupportedOperationException e) {
            p.toFile().setExecutable(true, false);
        }
    }

    private static void removeQuarantine(Path dir) {
        if (!System.getProperty("os.name", "").toLowerCase().contains("mac")) return;
        try {
            ProcessBuilder pb = new ProcessBuilder("xattr", "-dr", "com.apple.quarantine", dir.toString());
            pb.redirectErrorStream(true);
            pb.start().waitFor(5L, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    private static Path getInstallDir() {
        return Path.of(System.getProperty("user.home"), "easytier");
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    public static class InstallResult {
        public boolean success;
        public String easytierCorePath;
        public String message;
    }
}
