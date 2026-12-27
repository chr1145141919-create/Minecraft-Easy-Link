package com.mcel.client.gui;

import com.mcel.MCEL;
import com.mcel.client.ClientEasyTier;
import com.mcel.client.MCELClient;
import com.mcel.client.MCELClientConfig;
import com.mcel.client.gui.DropdownWidget;
import com.mcel.common.EasyTierLocator;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

public class JoinServerScreen
extends Screen {
    private static final String[] GAME_MODES = new String[]{"survival", "creative", "adventure", "spectator"};
    private final Screen parent;
    private boolean usePublic = false;
    private int networkIndex = 0;
    private boolean useAliasInput = true;
    private int aliasModeIndex = 0;
    private EditBox nameField;
    private EditBox addressField;
    private EditBox aliasField;
    private Button modeBtn;
    private Button addrTypeBtn;
    private DropdownWidget networkDropdown;
    private DropdownWidget aliasModeDropdown;
    private Component status = Component.empty();
    private String lastPeerInfo = "";

    public JoinServerScreen(Screen screen) {
        super((Component)Component.literal("\u52a0\u5165\u670d\u52a1\u5668"));
        this.parent = screen;
    }

    protected void init() {
        int n2;
        this.networkDropdown = null;
        this.aliasModeDropdown = null;
        int n3 = 240;
        int n4 = this.width / 2 - n3 / 2;
        int n5 = this.height / 2 - 95;
        int n6 = n3 / 2 - 3;
        this.modeBtn = Button.builder((Component)Component.literal((String)this.modeLabel()), button -> this.toggleMode()).bounds(n4, n5, n6, 20).build();
        this.addRenderableWidget(this.modeBtn);
        ArrayList<String> arrayList = new ArrayList<String>();
        for (MCELClientConfig.Network network : MCELClient.CONFIG.networks) {
            arrayList.add(network.name);
        }
        if (arrayList.isEmpty()) {
            arrayList.add("(\u65e0\u5df2\u4fdd\u5b58\u7f51\u7edc)");
        }
        if (this.networkIndex >= arrayList.size()) {
            this.networkIndex = 0;
        }
        this.networkDropdown = new DropdownWidget(n4 + n6 + 6, n5, n6, 20, arrayList, this.networkIndex, n -> {
            this.networkIndex = n;
        });
        this.nameField = new EditBox(this.font, n4, n5 + 28, n3, 20, (Component)Component.literal("\u540d\u79f0"));
        this.nameField.setHint((Component)Component.literal("\u670d\u52a1\u5668\u540d\u79f0\uff08\u4fdd\u5b58\u5230\u5217\u8868\u65f6\u9700\u8981\uff09"));
        this.nameField.setMaxLength(32);
        this.addRenderableWidget(this.nameField);
        this.addrTypeBtn = Button.builder((Component)Component.literal((String)this.addrTypeLabel()), button -> this.toggleAddrType()).bounds(n4, n5 + 56, n3, 20).build();
        this.addRenderableWidget(this.addrTypeBtn);
        int n7 = n5 + 84;
        if (this.useAliasInput) {
            int n8 = 100;
            n2 = 80;
            this.aliasField = new EditBox(this.font, n4, n7, n8, 20, (Component)Component.literal("\u865a\u62df\u5730\u5740"));
            this.aliasField.setHint((Component)Component.literal("\u540d\u79f0"));
            this.aliasField.setMaxLength(10);
            this.addRenderableWidget(this.aliasField);
            List<String> list = List.of(GAME_MODES);
            this.aliasModeDropdown = new DropdownWidget(n4 + n8 + 6, n7, n2, 20, list, this.aliasModeIndex, n -> {
                this.aliasModeIndex = n;
            });
        } else {
            this.addressField = new EditBox(this.font, n4, n7, n3, 20, (Component)Component.literal("\u5730\u5740"));
            this.addressField.setHint((Component)Component.literal("\u865a\u62dfIP:\u7aef\u53e3\uff0c\u5982 10.144.144.1:25565"));
            this.addressField.setMaxLength(128);
            this.addRenderableWidget(this.addressField);
        }
        int n9 = n3 / 3 - 4;
        n2 = n5 + 118;
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u52a0\u5165"), button -> this.join()).bounds(n4, n2, n9, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u4fdd\u5b58\u5230\u5217\u8868"), button -> this.saveToList()).bounds(n4 + n9 + 6, n2, n9, 20).build());
        this.addRenderableWidget(Button.builder((Component)Component.literal("\u8fd4\u56de"), button -> this.minecraft.setScreenAndShow(this.parent)).bounds(n4 + (n9 + 6) * 2, n2, n9, 20).build());
        this.addRenderableWidget(this.networkDropdown);
        if (this.aliasModeDropdown != null) {
            this.addRenderableWidget(this.aliasModeDropdown);
        }
        this.updateDropdownStates();
        this.nameField.setFocused(true);
    }

    private String modeLabel() {
        return this.usePublic ? "\u6a21\u5f0f: \u516c\u6709" : "\u6a21\u5f0f: \u79c1\u6709";
    }

    private String addrTypeLabel() {
        return this.useAliasInput ? "\u5730\u5740\u7c7b\u578b: \u865a\u62df\u5730\u5740\uff08\u70b9\u51fb\u5207\u6362\u865a\u62dfIP\uff09" : "\u5730\u5740\u7c7b\u578b: \u865a\u62dfIP\uff08\u70b9\u51fb\u5207\u6362\u865a\u62df\u5730\u5740\uff09";
    }

    private void toggleMode() {
        boolean bl = this.usePublic = !this.usePublic;
        if (!this.usePublic && this.networkIndex >= MCELClient.CONFIG.networks.size()) {
            this.networkIndex = 0;
        }
        this.modeBtn.setMessage((Component)Component.literal((String)this.modeLabel()));
        this.updateDropdownStates();
    }

    private void toggleAddrType() {
        this.useAliasInput = !this.useAliasInput;
        this.rebuildWidgets();
    }

    private void updateDropdownStates() {
        if (this.networkDropdown != null) {
            this.networkDropdown.active = !this.usePublic;
        }
    }

    private String getEffectiveAddress() {
        if (this.useAliasInput) {
            String string = this.aliasField != null ? this.aliasField.getValue().trim() : "";
            return string + "." + GAME_MODES[this.aliasModeIndex] + ".mcel";
        }
        return this.addressField != null ? this.addressField.getValue().trim() : "";
    }

    public boolean mouseClicked(MouseButtonEvent mouseButtonEvent, boolean bl) {
        double d = mouseButtonEvent.x();
        double d2 = mouseButtonEvent.y();
        boolean bl2 = false;
        if (this.networkDropdown != null && this.networkDropdown.closeIfOutside(d, d2)) {
            bl2 = true;
        }
        if (this.useAliasInput && this.aliasModeDropdown != null && this.aliasModeDropdown.closeIfOutside(d, d2)) {
            bl2 = true;
        }
        return super.mouseClicked(mouseButtonEvent, bl) || bl2;
    }

    private String[] resolve() throws Exception {
        String string;
        MCELClientConfig.Network network;
        if (this.usePublic) {
            network = new MCELClientConfig.Network("mcel-public", "mcel-public", null);
        } else {
            if (MCELClient.CONFIG.networks.isEmpty()) {
                this.status = Component.literal("\u6ca1\u6709\u5df2\u4fdd\u5b58\u7f51\u7edc\uff0c\u8bf7\u5148\u6dfb\u52a0\u7f51\u7edc\u6216\u5207\u6362\u5230\u516c\u6709\u7f51\u7edc");
                return null;
            }
            network = MCELClient.CONFIG.networks.get(this.networkIndex);
        }
        if (ClientEasyTier.isRunning()) {
            ClientEasyTier.leave();
            Thread.sleep(500L);
        }
        this.status = Component.literal("\u6b63\u5728\u52a0\u5165\u7f51\u7edc...");
        ClientEasyTier.join(network);
        Thread.sleep(3500L);
        String string2 = this.getEffectiveAddress();
        int n = 25565;
        if (string2.contains(":")) {
            int n2 = string2.lastIndexOf(58);
            string = string2.substring(0, n2);
            try {
                n = Integer.parseInt(string2.substring(n2 + 1));
            }
            catch (NumberFormatException numberFormatException) {}
        } else {
            String string3 = this.tryResolveAlias(string2);
            if (string3 == null) {
                string3 = this.tryResolve(string2);
            }
            if (string3 != null) {
                string = string3;
            } else {
                return null;
            }
        }
        return new String[]{string, String.valueOf(n)};
    }

    private void join() {
        String string = this.getEffectiveAddress();
        if (string.isEmpty() || string.equals("..mcel")) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u865a\u62df\u5730\u5740\u540d\u79f0\u6216\u865a\u62df\u5730\u5740");
            return;
        }
        try {
            String[] stringArray = this.resolve();
            if (stringArray == null) {
                if (this.status.getString().isEmpty() || this.status.getString().startsWith("\u6b63\u5728")) {
                    this.status = string.endsWith(".mcel") ? Component.literal((String)("\u865a\u62df\u5730\u5740\u672a\u627e\u5230\u8282\u70b9\u3002\u53ef\u89c1\u8282\u70b9: " + this.lastPeerInfo)) : Component.literal((String)("\u65e0\u6cd5\u89e3\u6790\u5730\u5740: " + string));
                }
                return;
            }
            String string2 = stringArray[0];
            int n = Integer.parseInt(stringArray[1]);
            this.status = Component.literal((String)("\u6b63\u5728\u8fde\u63a5: " + string2 + ":" + n));
            int n2 = ClientEasyTier.startForwarder(string2, n);
            Thread.sleep(500L);
            String string3 = "127.0.0.1:" + n2;
            ServerAddress serverAddress = ServerAddress.parseString((String)string3);
            ServerData serverData = new ServerData("MCEL", string3, ServerData.Type.OTHER);
            ConnectScreen.startConnecting((Screen)this.parent, (Minecraft)this.minecraft, (ServerAddress)serverAddress, (ServerData)serverData, (boolean)false, null);
        }
        catch (Exception exception) {
            this.status = Component.literal((String)("\u52a0\u5165\u5931\u8d25: " + exception.getMessage()));
        }
    }

    private void saveToList() {
        String string = this.nameField.getValue().trim();
        String string2 = this.getEffectiveAddress();
        if (string.isEmpty()) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u670d\u52a1\u5668\u540d\u79f0");
            return;
        }
        if (string2.isEmpty() || string2.equals("..mcel")) {
            this.status = Component.literal("\u8bf7\u8f93\u5165\u865a\u62df\u5730\u5740\u540d\u79f0\u6216\u865a\u62df\u5730\u5740");
            return;
        }
        try {
            String[] stringArray = this.resolve();
            if (stringArray == null) {
                if (this.status.getString().isEmpty() || this.status.getString().startsWith("\u6b63\u5728")) {
                    this.status = string2.endsWith(".mcel") ? Component.literal((String)("\u865a\u62df\u5730\u5740\u672a\u627e\u5230\u8282\u70b9\u3002\u53ef\u89c1\u8282\u70b9: " + this.lastPeerInfo)) : Component.literal((String)("\u65e0\u6cd5\u89e3\u6790\u5730\u5740: " + string2));
                }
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
            this.status = Component.literal((String)("\u5df2\u4fdd\u5b58: " + string + " (" + string4 + " -> " + string3 + ":" + n + ")"));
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
            this.lastPeerInfo = "\u672a\u627e\u5230 easytier-cli";
            return null;
        }
        try {
            Process process = new ProcessBuilder(string3, "-p", "127.0.0.1:" + ClientEasyTier.getRpcPort(), "peer").redirectErrorStream(true).start();
            byte[] byArray = process.getInputStream().readAllBytes();
            process.waitFor(5L, TimeUnit.SECONDS);
            String string4 = new String(byArray, StandardCharsets.UTF_8);
            String string5 = null;
            StringBuilder stringBuilder = new StringBuilder();
            for (String string6 : string4.split("\n")) {
                String[] stringArray;
                if (!string6.startsWith("|") || (stringArray = string6.split("\\|")).length < 4) continue;
                String string7 = stringArray[2].trim();
                String string8 = stringArray[1].trim();
                String string9 = stringArray[3].trim();
                if (string7.isEmpty() || string7.equals("hostname") || string8.isEmpty()) continue;
                int n = string8.indexOf(47);
                String string10 = n > 0 ? string8.substring(0, n) : string8;
                stringBuilder.append(string7).append("(").append(string10).append(") ");
                if (string7.equals(string2) || string7.startsWith(string2 + ".")) {
                    return string10;
                }
                if (string9.equals("Local") || string5 != null) continue;
                string5 = string10;
            }
            String string11 = this.lastPeerInfo = stringBuilder.length() > 0 ? stringBuilder.toString().trim() : "\uff08\u65e0\u53ef\u89c1\u8282\u70b9\uff09";
            if (string5 != null) {
                MCEL.LOGGER.info("[MCEL] \u865a\u62df\u5730\u5740 '{}' \u672a\u7cbe\u786e\u5339\u914d\uff0c\u4f7f\u7528\u515c\u5e95\u8282\u70b9: {}", string2, string5);
                return string5;
            }
        }
        catch (Exception exception) {
            this.lastPeerInfo = "\u67e5\u8be2\u5931\u8d25: " + exception.getMessage();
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
        if (this.networkDropdown != null) {
            this.networkDropdown.renderExpandedList(guiGraphicsExtractor, n, n2);
        }
        if (this.useAliasInput && this.aliasModeDropdown != null) {
            this.aliasModeDropdown.renderExpandedList(guiGraphicsExtractor, n, n2);
        }
        guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 30, 20, (Component)Component.literal("\u52a0\u5165\u670d\u52a1\u5668"));
        if (this.useAliasInput && this.aliasField != null) {
            int n3 = 240;
            int n4 = this.width / 2 - n3 / 2;
            int n5 = this.height / 2 - 95;
            int n6 = n5 + 84;
            int n7 = 100;
            int n8 = 80;
            guiGraphicsExtractor.textRenderer().accept(n4 + n7 + 6 + n8 + 8, n6 + 5, (Component)Component.literal(".mcel"));
        }
        if (!this.status.getString().isEmpty()) {
            guiGraphicsExtractor.textRenderer().accept(this.width / 2 - 80, this.height / 2 + 55, this.status);
        }
    }

    public void onClose() {
        this.minecraft.setScreenAndShow(this.parent);
    }
}

