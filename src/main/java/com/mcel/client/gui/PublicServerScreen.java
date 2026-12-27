package com.mcel.client.gui;

import com.mcel.client.ClientEasyTier;
import com.mcel.client.MCELClient;
import com.mcel.client.MCELClientConfig;
import com.mcel.common.EasyTierLocator;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

public class PublicServerScreen
extends Screen {
    private final Screen parent;
    private EditBox nameField;
    private EditBox inputField;
    private Component status = Component.empty();

    public PublicServerScreen(Screen screen) {
        super((Component)Component.literal("\u516c\u5171\u670d\u52a1\u5668"));
        this.parent = screen;
    }

    protected void init() {
        int n = 240;
        int n2 = this.width / 2 - n / 2;
        int n3 = this.height / 2 - 60;
        this.nameField = new EditBox(this.font, n2, n3, n, 20, (Component)Component.literal("\u670d\u52a1\u5668\u540d\u79f0"));
        this.nameField.setHint((Component)Component.literal("\u670d\u52a1\u5668\u540d\u79f0\uff08\u4fdd\u5b58\u5230\u5217\u8868\u65f6\u9700\u8981\uff09"));
        this.nameField.setMaxLength(32);
        this.addRenderableWidget(this.nameField);
        this.inputField = new EditBox(this.font, n2, n3 + 28, n, 20, (Component)Component.literal("\u5730\u5740"));
        this.inputField.setHint((Component)Component.literal("\u865a\u62df\u5730\u5740 / \u865a\u62df\u5730\u5740"));
        this.inputField.setMaxLength(128);
        this.addRenderableWidget(this.inputField);
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u52a0\u5165"), button -> this.join()).bounds(n2, n3 + 63, n / 3 - 4, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u4fdd\u5b58\u5230\u5217\u8868"), button -> this.saveToList()).bounds(n2 + n / 3 + 2, n3 + 63, n / 3 - 4, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u8fd4\u56de"), button -> this.minecraft.setScreenAndShow(this.parent)).bounds(n2 + n * 2 / 3 + 4, n3 + 63, n / 3 - 4, 20).build());
        this.nameField.setFocused(true);
    }

    private String[] resolvePublic(String string) throws Exception {
        String string2;
        MCELClientConfig.Network network = new MCELClientConfig.Network("mcel-public", "mcel-public", null);
        if (ClientEasyTier.isRunning()) {
            ClientEasyTier.leave();
            Thread.sleep(500L);
        }
        ClientEasyTier.join(network);
        Thread.sleep(3500L);
        int n = 25565;
        if (string.contains(":")) {
            int n2 = string.lastIndexOf(58);
            string2 = string.substring(0, n2);
            try {
                n = Integer.parseInt(string.substring(n2 + 1));
            }
            catch (NumberFormatException numberFormatException) {}
        } else {
            String string3 = this.tryResolveAlias(string);
            if (string3 == null) {
                string3 = this.tryResolve(string);
            }
            if (string3 != null) {
                string2 = string3;
            } else {
                return null;
            }
        }
        return new String[]{string2, String.valueOf(n)};
    }

    private void join() {
        String string = this.inputField.getValue().trim();
        if (string.isEmpty()) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u865a\u62df\u5730\u5740\u6216\u865a\u62df\u5730\u5740");
            return;
        }
        try {
            this.status = Component.literal("\u6b63\u5728\u52a0\u5165\u516c\u5171\u7f51\u7edc...");
            String[] stringArray = this.resolvePublic(string);
            if (stringArray == null) {
                this.status = string.endsWith(".mcel") ? Component.literal("\u865a\u62df\u5730\u5740\u672a\u627e\u5230\u8282\u70b9\uff0c\u8bf7\u786e\u8ba4\u670d\u52a1\u7aef\u5df2\u5f00\u542f\u516c\u5171\u6a21\u5f0f(mcel npublic + tstart)") : Component.literal((String)("\u65e0\u6cd5\u89e3\u6790\u5730\u5740: " + string));
                return;
            }
            String string2 = stringArray[0];
            int n = Integer.parseInt(stringArray[1]);
            this.status = Component.literal((String)("\u6b63\u5728\u5efa\u7acb\u8fde\u63a5: " + string2 + ":" + n));
            int n2 = ClientEasyTier.startForwarder(string2, n);
            Thread.sleep(500L);
            String string3 = "127.0.0.1:" + n2;
            ServerAddress serverAddress = ServerAddress.parseString((String)string3);
            ServerData serverData = new ServerData("MCEL\u516c\u5171", string3, ServerData.Type.OTHER);
            ConnectScreen.startConnecting((Screen)this.parent, (Minecraft)this.minecraft, (ServerAddress)serverAddress, (ServerData)serverData, (boolean)false, null);
        }
        catch (Exception exception) {
            this.status = Component.literal((String)("\u52a0\u5165\u5931\u8d25: " + exception.getMessage()));
        }
    }

    private void saveToList() {
        String string = this.nameField.getValue().trim();
        String string2 = this.inputField.getValue().trim();
        if (string.isEmpty()) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u670d\u52a1\u5668\u540d\u79f0");
            return;
        }
        if (string2.isEmpty()) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u865a\u62df\u5730\u5740\u6216\u865a\u62df\u5730\u5740");
            return;
        }
        try {
            this.status = Component.literal("\u6b63\u5728\u52a0\u5165\u516c\u5171\u7f51\u7edc\u5e76\u89e3\u6790...");
            String[] stringArray = this.resolvePublic(string2);
            if (stringArray == null) {
                this.status = string2.endsWith(".mcel") ? Component.literal("\u865a\u62df\u5730\u5740\u672a\u627e\u5230\u8282\u70b9\uff0c\u8bf7\u786e\u8ba4\u670d\u52a1\u7aef\u5df2\u5f00\u542f\u516c\u5171\u6a21\u5f0f") : Component.literal((String)("\u65e0\u6cd5\u89e3\u6790\u5730\u5740: " + string2));
                return;
            }
            String string3 = stringArray[0];
            int n = Integer.parseInt(stringArray[1]);
            int n2 = ClientEasyTier.findForwarderPort();
            ClientEasyTier.startPersistentForwarder(string, string3, n, n2);
            String string4 = "127.0.0.1:" + n2;
            ServerList serverList = new ServerList(this.minecraft);
            serverList.load();
            ServerData serverData = new ServerData(string, string4, ServerData.Type.OTHER);
            serverList.add(serverData, false);
            serverList.save();
            MCELClient.CONFIG.servers.add(new MCELClientConfig.ServerEntry(string, string4));
            MCELClient.CONFIG.save();
            this.status = Component.literal((String)("\u5df2\u4fdd\u5b58: " + string + " (" + string4 + " \u2192 " + string3 + ":" + n + ")"));
        }
        catch (Exception exception) {
            this.status = Component.literal((String)("\u4fdd\u5b58\u5931\u8d25: " + exception.getMessage()));
        }
    }

    private String tryResolveAlias(String string) {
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

    private String tryResolve(String string) {
        try {
            InetAddress[] inetAddressArray = InetAddress.getAllByName(string);
            if (inetAddressArray.length > 0) {
                return inetAddressArray[0].getHostAddress();
            }
        }
        catch (Exception exception) {
        }
        return null;
    }

    public void extractRenderState(GuiGraphicsExtractor guiGraphicsExtractor, int n, int n2, float f) {
        super.extractRenderState(guiGraphicsExtractor, n, n2, f);
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 30, 20, (Component)Component.literal("\u516c\u5171\u670d\u52a1\u5668"));
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 130, this.height / 2 - 75, (Component)Component.literal("\u65e0\u9700\u6dfb\u52a0\u7f51\u7edc\uff0c\u76f4\u63a5\u8f93\u5165\u865a\u62df\u5730\u5740\u52a0\u5165\u6216\u4fdd\u5b58"));
        if (!this.status.getString().isEmpty()) {
            guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 80, this.height / 2 + 50, this.status);
        }
    }

    public void onClose() {
        this.minecraft.setScreenAndShow(this.parent);
    }
}

