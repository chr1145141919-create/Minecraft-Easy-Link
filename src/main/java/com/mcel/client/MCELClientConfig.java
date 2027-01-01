package com.mcel.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

public class MCELClientConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final File FILE = new File("config/mcel-client.json");
    public List<Network> networks = new ArrayList<Network>();
    public List<ServerEntry> servers = new ArrayList<ServerEntry>();
    public List<ForwarderEntry> forwarders = new ArrayList<ForwarderEntry>();
    /** 已保存的服务器密码：key = 虚拟地址的 alias（= 服务端网络名） */
    public java.util.Map<String, String> secrets = new java.util.HashMap<String, String>();

    public static MCELClientConfig load() {
        if (FILE.exists()) {
            try (FileReader reader = new FileReader(FILE)) {
                MCELClientConfig cfg = GSON.fromJson(reader, MCELClientConfig.class);
                if (cfg != null) {
                    if (cfg.secrets == null) cfg.secrets = new java.util.HashMap<String, String>();
                    return cfg;
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        MCELClientConfig cfg = new MCELClientConfig();
        cfg.save();
        return cfg;
    }

    public void save() {
        try {
            FILE.getParentFile().mkdirs();
            try (FileWriter fileWriter = new FileWriter(FILE);){
                GSON.toJson(this, (Appendable)fileWriter);
            }
        }
        catch (Exception exception) {
            exception.printStackTrace();
        }
    }

    public ServerEntry findServer(String string) {
        for (ServerEntry serverEntry : this.servers) {
            if (!serverEntry.name.equalsIgnoreCase(string)) continue;
            return serverEntry;
        }
        return null;
    }

    public Network findNetwork(String string) {
        for (Network network : this.networks) {
            if (!network.name.equalsIgnoreCase(string)) continue;
            return network;
        }
        return null;
    }

    public static class ServerEntry {
        public String name;
        public String address;

        public ServerEntry() {
        }

        public ServerEntry(String string, String string2) {
            this.name = string;
            this.address = string2;
        }
    }

    public static class Network {
        public String name;
        public String secret;
        public String peer;

        public Network() {
        }

        public Network(String string, String string2, String string3) {
            this.name = string;
            this.secret = string2;
            this.peer = string3;
        }
    }

    public static class ForwarderEntry {
        public String serverName;
        public String targetHost;
        public int targetPort;
        public int localPort;

        public ForwarderEntry() {
        }

        public ForwarderEntry(String string, String string2, int n, int n2) {
            this.serverName = string;
            this.targetHost = string2;
            this.targetPort = n;
            this.localPort = n2;
        }
    }
}

