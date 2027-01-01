package com.mcel.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;

public class MCELConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final File FILE = new File("config/mcel.json");
    public List<Network> networks = new ArrayList<Network>();
    public String alias = "";
    public String gameMode = "survival";
    public boolean autoStart = false;
    public boolean publicMode = false;
    public String ipv4 = "10.144.144.1";

    public String getTunnelHostname() {
        if (this.alias == null || this.alias.isBlank()) {
            return null;
        }
        return this.alias;
    }

    /** 服务端地址：<名字>.mcel，不管本机端口是不是 25565，都不带端口（虚拟端口固定 25565） */
    public String fullAddress() {
        if (this.alias == null || this.alias.isBlank()) {
            return "";
        }
        return this.alias + ".mcel";
    }

    public static MCELConfig load() {
        if (FILE.exists()) {
            // 读到坏配置就当没有，别把整个服务器启动搞挂
            try (FileReader reader = new FileReader(FILE)) {
                MCELConfig cfg = GSON.fromJson(reader, MCELConfig.class);
                if (cfg != null) return cfg;
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        MCELConfig cfg = new MCELConfig();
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

    public Component toComponent() {
        StringBuilder stringBuilder = new StringBuilder("=== MCEL \u914d\u7f6e ===\n");
        stringBuilder.append("\u865a\u62df\u5730\u5740: ").append(this.alias.isEmpty() ? "(\u672a\u8bbe\u7f6e)" : this.fullAddress()).append("\n");
        stringBuilder.append("\u865a\u62dfIP: ").append(this.ipv4).append("\n");
        stringBuilder.append("\u81ea\u52a8\u542f\u52a8: ").append(this.autoStart ? "\u5f00" : "\u5173").append("\n");
        stringBuilder.append("\u516c\u5171\u6a21\u5f0f: ").append(this.publicMode ? "\u5f00 (\u4efb\u4f55\u4eba\u53ef\u901a\u8fc7\u865a\u62df\u5730\u5740\u52a0\u5165)" : "\u5173").append("\n");
        stringBuilder.append("\u7f51\u7edc: ").append(this.networks.size()).append(" \u4e2a");
        for (Network network : this.networks) {
            stringBuilder.append("\n  - ").append(network.name).append(" (peer: ").append(network.peer).append(")");
        }
        return Component.literal((String)stringBuilder.toString());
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
}

