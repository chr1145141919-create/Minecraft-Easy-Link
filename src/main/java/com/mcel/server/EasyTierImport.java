package com.mcel.server;

import com.mcel.common.EasyTierLocator;
import com.mcel.server.MCELConfig;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class EasyTierImport {
    public static List<MCELConfig.Network> importExisting() {
        MCELConfig.Network network;
        ArrayList<MCELConfig.Network> arrayList = new ArrayList<MCELConfig.Network>();
        String string = EasyTierLocator.locate(null);
        if (string == null) {
            return arrayList;
        }
        String[] stringArray = new String[]{System.getProperty("user.home") + "/.config/easytier/config.toml", System.getProperty("user.home") + "/easytier/config.toml", "/etc/easytier/config.toml"};
        for (String string2 : stringArray) {
            MCELConfig.Network network2;
            File file = new File(string2);
            if (!file.exists() || (network2 = EasyTierImport.parseConfig(file)) == null) continue;
            arrayList.add(network2);
        }
        File file = new File("easytier.toml");
        if (file.exists() && (network = EasyTierImport.parseConfig(file)) != null) {
            arrayList.add(network);
        }
        return arrayList;
    }

    private static MCELConfig.Network parseConfig(File file) {
        try {
            String string = new String(Files.readAllBytes(file.toPath()));
            String string2 = EasyTierImport.extract(string, "network_name");
            String string3 = EasyTierImport.extract(string, "network_secret");
            String string4 = EasyTierImport.extract(string, "peer");
            if (string2 != null) {
                return new MCELConfig.Network(string2, string3 != null ? string3 : "", string4);
            }
        }
        catch (Exception exception) {
        }
        return null;
    }

    private static String extract(String string, String string2) {
        String[] stringArray;
        for (String string3 : stringArray = string.split("\n")) {
            int n;
            if (!(string3 = string3.trim()).startsWith(string2) || (n = string3.indexOf(61)) <= 0) continue;
            String string4 = string3.substring(n + 1).trim().replace('\"', ' ').replace("'", " ").trim();
            return string4;
        }
        return null;
    }
}

