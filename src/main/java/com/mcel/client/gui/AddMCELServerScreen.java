package com.mcel.client.gui;

import com.mcel.client.ClientEasyTier;
import com.mcel.client.MCELClient;
import com.mcel.client.MCELClientConfig;
import com.mcel.common.EasyTierLocator;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;

public class AddMCELServerScreen
extends Screen {
    private final Screen parent;
    private int networkIndex = 0;
    private Button networkButton;
    private EditBox nameField;
    private EditBox addressField;
    private Button addButton;
    private Component status = Component.empty();
    private volatile boolean resolving = false;

    public AddMCELServerScreen(Screen screen) {
        super((Component)Component.literal("\u6dfb\u52a0MCEL\u670d\u52a1\u5668"));
        this.parent = screen;
    }

    protected void init() {
        int n = 220;
        int n2 = this.width / 2 - n / 2;
        int n3 = this.height / 2 - 70;
        String string = this.getNetworkLabel();
        this.networkButton = Button.builder((Component)Component.literal((String)string), button -> this.cycleNetwork()).bounds(n2, n3, n, 20).build();
        this.addRenderableWidget(this.networkButton);
        this.nameField = new EditBox(this.font, n2, n3 + 28, n, 20, (Component)Component.literal("\u670d\u52a1\u5668\u540d\u79f0"));
        this.nameField.setHint((Component)Component.literal("\u670d\u52a1\u5668\u663e\u793a\u540d\u79f0"));
        this.nameField.setMaxLength(32);
        this.addRenderableWidget(this.nameField);
        this.addressField = new EditBox(this.font, n2, n3 + 56, n, 20, (Component)Component.literal("\u865a\u62df\u5730\u5740/\u5730\u5740"));
        this.addressField.setHint((Component)Component.literal("\u865a\u62df\u5730\u5740(\u5982 test.survival.mcel) \u6216 IP:\u7aef\u53e3"));
        this.addressField.setMaxLength(128);
        this.addRenderableWidget(this.addressField);
        this.addButton = Button.builder((Component)Component.literal("\u6dfb\u52a0\u5230\u591a\u4eba\u5217\u8868"), button -> this.saveAsync()).bounds(n2, n3 + 90, n / 2 - 5, 20).build();
        this.addRenderableWidget(this.addButton);
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u8fd4\u56de"), button -> this.minecraft.setScreenAndShow(this.parent)).bounds(n2 + n / 2 + 5, n3 + 90, n / 2 - 5, 20).build());
        this.nameField.setFocused(true);
    }

    private String getNetworkLabel() {
        if (MCELClient.CONFIG.networks.isEmpty()) {
            return "\u7f51\u7edc: (\u65e0\uff0c\u8bf7\u5148\u6dfb\u52a0\u7f51\u7edc)";
        }
        if (this.networkIndex >= MCELClient.CONFIG.networks.size()) {
            this.networkIndex = 0;
        }
        return "\u7f51\u7edc: " + MCELClient.CONFIG.networks.get((int)this.networkIndex).name;
    }

    private void cycleNetwork() {
        if (MCELClient.CONFIG.networks.isEmpty()) {
            return;
        }
        this.networkIndex = (this.networkIndex + 1) % MCELClient.CONFIG.networks.size();
        this.networkButton.setMessage((Component)Component.literal((String)this.getNetworkLabel()));
    }

    private void saveAsync() {
        if (this.resolving) {
            return;
        }
        String string = this.nameField.getValue().trim();
        String string2 = this.addressField.getValue().trim();
        if (MCELClient.CONFIG.networks.isEmpty()) {
            this.status = Component.literal("\u6ca1\u6709\u53ef\u7528\u7f51\u7edc\uff0c\u8bf7\u5148\u300c\u6dfb\u52a0\u7f51\u7edc\u300d");
            return;
        }
        if (string.isEmpty()) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u670d\u52a1\u5668\u540d\u79f0");
            return;
        }
        if (string2.isEmpty()) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u865a\u62df\u5730\u5740\u6216\u5730\u5740");
            return;
        }
        this.resolving = true;
        this.addButton.setMessage((Component)Component.literal("\u89e3\u6790\u4e2d..."));
        this.status = Component.literal("\u6b63\u5728\u52a0\u5165\u7f51\u7edc\u5e76\u89e3\u6790\u865a\u62df\u5730\u5740...");
        MCELClientConfig.Network network = MCELClient.CONFIG.networks.get(this.networkIndex);
        new Thread(() -> {
            try {
                String string3;
                String object = string2;
                if (string2.contains(".mcel")) {
                    String string4;
                    String string5;
                    string3 = string2.contains(":") ? string2.split(":")[0] : string2;
                    String string6 = string5 = string2.contains(":") ? string2.split(":")[1] : "25565";
                    if (!ClientEasyTier.isRunning()) {
                        ClientEasyTier.join(network);
                        Thread.sleep(3000L);
                    }
                    if ((string4 = this.resolveAlias(string3)) != null) {
                        object = string4 + ":" + string5;
                        this.status = Component.literal((String)("\u865a\u62df\u5730\u5740\u5df2\u89e3\u6790: " + string3 + " \u2192 " + (String)object));
                    } else {
                        this.status = Component.literal("\u865a\u62df\u5730\u5740\u672a\u89e3\u6790\u5230\u8282\u70b9\uff0c\u5df2\u7528\u539f\u5730\u5740\u4fdd\u5b58");
                    }
                }
                int n = 25565;
                if (((String)object).contains(":")) {
                    int n2 = ((String)object).lastIndexOf(58);
                    string3 = ((String)object).substring(0, n2);
                    try {
                        n = Integer.parseInt(((String)object).substring(n2 + 1));
                    }
                    catch (NumberFormatException numberFormatException) {}
                } else {
                    string3 = object;
                }
                int n3 = ClientEasyTier.findForwarderPort();
                ClientEasyTier.startPersistentForwarder(string, string3, n, n3);
                String string7 = "127.0.0.1:" + n3;
                ServerList serverList = new ServerList(this.minecraft);
                serverList.load();
                ServerData serverData = new ServerData(string, string7, ServerData.Type.OTHER);
                serverList.add(serverData, false);
                serverList.save();
                MCELClient.CONFIG.servers.add(new MCELClientConfig.ServerEntry(string, string7));
                MCELClient.CONFIG.save();
                this.status = Component.literal((String)("\u5df2\u6dfb\u52a0: " + string + " (" + string7 + " \u2192 " + string3 + ":" + n + ")"));
            }
            catch (Exception exception) {
                this.status = Component.literal((String)("\u6dfb\u52a0\u5931\u8d25: " + exception.getMessage()));
            }
            finally {
                this.resolving = false;
                this.addButton.setMessage((Component)Component.literal("\u6dfb\u52a0\u5230\u591a\u4eba\u5217\u8868"));
            }
        }, "mcel-add-server").start();
    }

    private String resolveAlias(String string) {
        if (!string.endsWith(".mcel")) {
            return null;
        }
        String string2 = string.substring(0, string.indexOf(46));
        String string3 = EasyTierLocator.locateCli(null);
        if (string3 == null) {
            return null;
        }
        try {
            Process process = new ProcessBuilder(string3, "peer").redirectErrorStream(true).start();
            byte[] byArray = process.getInputStream().readAllBytes();
            process.waitFor(5L, TimeUnit.SECONDS);
            String string4 = new String(byArray, StandardCharsets.UTF_8);
            for (String string5 : string4.split("\n")) {
                String[] stringArray;
                if (!string5.startsWith("|") || (stringArray = string5.split("\\|")).length < 3) continue;
                String string6 = stringArray[2].trim();
                String string7 = stringArray[1].trim();
                if (!string6.equals(string2) || string7.isEmpty()) continue;
                int n = string7.indexOf(47);
                return n > 0 ? string7.substring(0, n) : string7;
            }
        }
        catch (Exception exception) {
        }
        return null;
    }

    public void extractRenderState(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, float f) {
        super.extractRenderState(guiGraphicsExtractor, n, n2, f);
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 45, 20, (Component)Component.literal("\u6dfb\u52a0MCEL\u670d\u52a1\u5668"));
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 150, this.height / 2 - 85, (Component)Component.literal("\u9009\u62e9\u7f51\u7edc \u2192 \u8f93\u5165\u540d\u79f0\u548c\u865a\u62df\u5730\u5740 \u2192 \u81ea\u52a8\u89e3\u6790IP \u2192 \u6dfb\u52a0\u5230\u591a\u4eba\u5217\u8868"));
        if (!this.status.getString().isEmpty()) {
            guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 100, this.height / 2 + 65, this.status);
        }
    }

    public void onClose() {
        this.minecraft.setScreenAndShow(this.parent);
    }
}

