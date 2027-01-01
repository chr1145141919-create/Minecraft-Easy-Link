package com.mcel.common;

import com.mcel.common.BundledEasytier;
import java.io.File;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

public class EasyTierLocator {
    private static String cachedCore;
    private static String cachedCli;

    public static synchronized String locate(String string) {
        if (string != null && !string.isBlank() && Files.isExecutable(Paths.get(string, new String[0]))) {
            return string;
        }
        if (cachedCore != null && Files.isExecutable(Paths.get(cachedCore, new String[0]))) {
            return cachedCore;
        }
        String string2 = EasyTierLocator.discover("easytier-core");
        if (string2 != null) {
            cachedCore = string2;
        }
        return string2;
    }

    public static boolean exists(String string) {
        return EasyTierLocator.locate(string) != null;
    }

    public static synchronized String locateCli(String hint) {
        String core = EasyTierLocator.locate(hint);
        if (core != null) {
            File cli = new File(new File(core).getParentFile(), "easytier-cli");
            if (cli.canExecute()) {
                return cli.getAbsolutePath();
            }
        }
        if (cachedCli != null && Files.isExecutable(Paths.get(cachedCli))) {
            return cachedCli;
        }
        String found = EasyTierLocator.discover("easytier-cli");
        if (found != null) {
            cachedCli = found;
        }
        return found;
    }

    private static String discover(String string) {
        String[] stringArray;
        String string2;
        String string3 = string2 = "easytier-cli".equals(string) ? BundledEasytier.ensureCli() : BundledEasytier.ensureCore();
        if (string2 != null) {
            return string2;
        }
        String string4 = System.getenv("PATH");
        if (string4 != null) {
            for (String dir : string4.split(File.pathSeparator)) {
                if (dir == null || dir.isBlank()) continue;
                File f = new File(dir, string);
                if (f.canExecute()) return f.getAbsolutePath();
            }
        }
        String string6 = System.getProperty("user.home", "");
        String string7 = System.getProperty("user.dir", "");
        ArrayList<Path> arrayList = new ArrayList<Path>();
        EasyTierLocator.addIfDir(arrayList, string7);
        EasyTierLocator.addIfDir(arrayList, string7 + "/easytier");
        EasyTierLocator.addIfDir(arrayList, string6 + "/Documents/fabricserver");
        EasyTierLocator.addIfDir(arrayList, string6 + "/Documents/\u6587\u7a3f\u6253\u5305/fabricserver");
        EasyTierLocator.addIfDir(arrayList, string6 + "/easytier");
        EasyTierLocator.addIfDir(arrayList, "/usr/local/bin");
        EasyTierLocator.addIfDir(arrayList, "/opt/homebrew/bin");
        ArrayList<Path> arrayList2 = new ArrayList<Path>();
        EasyTierLocator.addIfDir(arrayList2, string6 + "/Documents");
        EasyTierLocator.addIfDir(arrayList2, string6 + "/terracotta");
        stringArray = new String[]{string6 + "/easytier/" + string, "/usr/local/bin/" + string, "/opt/homebrew/bin/" + string, "/usr/bin/" + string};
        for (String string8 : stringArray) {
            if (!Files.isExecutable(Paths.get(string8, new String[0]))) continue;
            return string8;
        }
        for (Path path : arrayList) {
            String string9 = EasyTierLocator.walkFind(path, string, 4);
            if (string9 == null) continue;
            return string9;
        }
        for (Path path : arrayList2) {
            String string10 = EasyTierLocator.walkFind(path, string, 7);
            if (string10 == null) continue;
            return string10;
        }
        return null;
    }

    private static void addIfDir(List<Path> list, String string) {
        if (string == null || string.isBlank()) {
            return;
        }
        Path path = Paths.get(string, new String[0]);
        if (Files.isDirectory(path, new LinkOption[0])) {
            list.add(path);
        }
    }

    /*
     * Enabled aggressive block sorting
     * Enabled unnecessary exception pruning
     * Enabled aggressive exception aggregation
     */
    private static String walkFind(Path path2, String string, int n) {
        try (Stream<Path> stream = Files.walk(path2, n, new FileVisitOption[0]);){
            List list = stream.filter(path -> Files.isRegularFile(path, new LinkOption[0])).filter(path -> path.getFileName().toString().equals(string)).filter(Files::isExecutable).limit(1L).toList();
            if (list.isEmpty()) return null;
            String string2 = ((Path)list.get(0)).toAbsolutePath().toString();
            return string2;
        }
        catch (Exception exception) {
        }
        return null;
    }
}

