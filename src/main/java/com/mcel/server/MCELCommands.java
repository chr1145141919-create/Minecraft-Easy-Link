package com.mcel.server;

import com.mcel.MCEL;
import com.mcel.common.PublicNodes;
import com.mcel.server.EasyTierManager;
import com.mcel.server.MCELConfig;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

public class MCELCommands {
    public static void register(CommandDispatcher<CommandSourceStack> commandDispatcher, CommandBuildContext commandBuildContext, Commands.CommandSelection commandSelection) {
        commandDispatcher.register(
            (LiteralArgumentBuilder)Commands.literal("mcel")
                .then(Commands.literal("net").executes(MCELCommands::netHelp).then(Commands.literal("create")
                    .then(Commands.argument("name", (ArgumentType)StringArgumentType.word())
                        .then(Commands.argument("key", (ArgumentType)StringArgumentType.word()).executes(MCELCommands::createNetAndKey)))))
                .then(Commands.literal("node").executes(MCELCommands::nodeHelp)
                    .then(Commands.literal("list").executes(MCELCommands::nodeList))
                    .then(Commands.literal("set").then(Commands.argument("uri", (ArgumentType)StringArgumentType.greedyString()).executes(MCELCommands::nodeSet))))
                .then(Commands.literal("tstart")
                    .executes(commandContext -> MCELCommands.tstart((CommandContext<CommandSourceStack>)commandContext, null))
                    .then(Commands.argument("alias", (ArgumentType)StringArgumentType.word())
                        .executes(commandContext -> MCELCommands.tstart((CommandContext<CommandSourceStack>)commandContext, StringArgumentType.getString((CommandContext)commandContext, "alias")))))
                .then(Commands.literal("tstop").executes(MCELCommands::tstop))
                .then(Commands.literal("rename").then(Commands.argument("alias", (ArgumentType)StringArgumentType.word()).executes(MCELCommands::rename)))
                .then(Commands.literal("auto").executes(MCELCommands::autoHelp).then(Commands.literal("start")
                    .then(Commands.literal("on").executes(commandContext -> MCELCommands.autoStart((CommandContext<CommandSourceStack>)commandContext, true)))
                    .then(Commands.literal("off").executes(commandContext -> MCELCommands.autoStart((CommandContext<CommandSourceStack>)commandContext, false)))))
                .then(Commands.literal("npublic").executes(MCELCommands::npublic))
                .then(Commands.literal("status").executes(MCELCommands::status))
                .then(Commands.literal("peers").executes(MCELCommands::peers))
                .then(Commands.literal("trestart").executes(MCELCommands::trestart))
                .then(Commands.literal("version").executes(MCELCommands::version))
                .then(Commands.literal("help").executes(MCELCommands::help))
                .executes(MCELCommands::compactHelp));
    }

    private static int createNetAndKey(CommandContext<CommandSourceStack> commandContext) {
        CommandSourceStack commandSourceStack = (CommandSourceStack)commandContext.getSource();
        String string = StringArgumentType.getString(commandContext, "name");
        String string2 = StringArgumentType.getString(commandContext, "key");
        try {
            if (MCEL.CONFIG.networks.stream().anyMatch(network -> network.name.equals(string))) {
                commandSourceStack.sendFailure((Component)Component.literal((String)("[MCEL] \u7f51\u7edc\u540d\u5df2\u5b58\u5728: " + string)));
                return 0;
            }
            String string3 = PublicNodes.findFastest().uri;
            MCEL.CONFIG.networks.add(new MCELConfig.Network(string, string2, string3));
            MCEL.CONFIG.save();
            commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u7f51\u7edc\u5df2\u521b\u5efa: " + string + " (\u8282\u70b9: " + string3 + ")")));
        }
        catch (Exception exception) {
            commandSourceStack.sendFailure((Component)Component.literal((String)("[MCEL] \u521b\u5efa\u5931\u8d25: " + exception.getMessage())));
        }
        return 1;
    }

    private static int nodeList(CommandContext<CommandSourceStack> commandContext) {
        CommandSourceStack commandSourceStack = (CommandSourceStack)commandContext.getSource();
        StringBuilder stringBuilder = new StringBuilder("=== \u53ef\u7528\u516c\u5171\u8282\u70b9 ===\n");
        for (PublicNodes.Node node : PublicNodes.NODES) {
            stringBuilder.append(String.format("  %-12s %-10s %s%s\n", node.name, node.region, node.uri, node.relay ? " [\u53ef\u4e2d\u8f6c]" : ""));
        }
        if (!MCEL.CONFIG.networks.isEmpty()) {
            stringBuilder.append("\n\u5f53\u524d\u4f7f\u7528: ").append(MCEL.CONFIG.networks.get((int)0).peer);
        }
        commandSourceStack.sendSystemMessage((Component)Component.literal((String)stringBuilder.toString()));
        return 1;
    }

    private static PublicNodes.Node findNodeByUri(String string) {
        for (PublicNodes.Node node : PublicNodes.NODES) {
            if (node.uri.equals(string)) return node;
        }
        return null;
    }

    private static NodeProbe probe(String string) {
        try {
            String stripped = string.replaceFirst("^[a-z]+://", "");
            String host = stripped.substring(0, stripped.lastIndexOf(':'));
            int port = Integer.parseInt(stripped.substring(stripped.lastIndexOf(':') + 1));
            String ip;
            try {
                ip = InetAddress.getByName(host).getHostAddress();
            }
            catch (Exception e) {
                ip = "(\u89e3\u6790\u5931\u8d25)";
            }
            long start = System.currentTimeMillis();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), 1500);
                return new NodeProbe(ip, (System.currentTimeMillis() - start) + "ms", true);
            }
        }
        catch (Exception exception) {
            return new NodeProbe("-", "0", false);
        }
    }

    private static class NodeProbe {
        final String ip;
        final String latencyMs;
        final boolean reachable;
        NodeProbe(String string, String string2, boolean bl) {
            this.ip = string;
            this.latencyMs = string2;
            this.reachable = bl;
        }
    }

    private static int nodeSet(CommandContext<CommandSourceStack> commandContext) {
        CommandSourceStack commandSourceStack = (CommandSourceStack)commandContext.getSource();
        String string = StringArgumentType.getString(commandContext, "uri").trim();
        if (MCEL.CONFIG.networks.isEmpty()) {
            commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u8fd8\u6ca1\u6709\u7f51\u7edc\uff0c\u8bf7\u5148 mcel net create <name> <key>"));
            return 0;
        }
        MCEL.CONFIG.networks.get((int)0).peer = string;
        MCEL.CONFIG.save();
        commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u8282\u70b9\u5df2\u66f4\u65b0\u4e3a: " + string)));
        if (EasyTierManager.isRunning()) {
            MCELCommands.restartTunnel(commandSourceStack);
        } else {
            commandSourceStack.sendSystemMessage((Component)Component.literal("[MCEL] \u96a7\u9053\u672a\u8fd0\u884c\uff0c\u65b0\u8282\u70b9\u5c06\u5728\u4e0b\u6b21 tstart \u65f6\u751f\u6548"));
        }
        return 1;
    }

    private static int tstart(CommandContext<CommandSourceStack> commandContext, String string) {
        CommandSourceStack commandSourceStack = (CommandSourceStack)commandContext.getSource();
        try {
            String string2;
            MCELConfig.Network network;
            if (!MCEL.CONFIG.publicMode && MCEL.CONFIG.networks.isEmpty()) {
                commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u8fd8\u6ca1\u6709\u7f51\u7edc\uff0c\u8bf7\u5148 mcel net create <name> <key>\uff08\u6216\u5f00\u542f mcel npublic \u516c\u5171\u6a21\u5f0f\uff09"));
                return 0;
            }
            if (string != null && !string.isBlank()) {
                String trimmed = string.trim();
                if (!MCELCommands.isValidAlias(trimmed)) {
                    commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u865a\u62df\u5730\u5740\u9700 2-10 \u5b57\u7b26\uff0c\u4ec5\u9650\u5b57\u6bcd\u6570\u5b57\u4e0b\u5212\u7ebf: " + string));
                    return 0;
                }
                String mode = MCELCommands.detectGameMode(commandSourceStack.getServer());
                MCEL.CONFIG.alias = trimmed;
                MCEL.CONFIG.gameMode = mode;
                MCEL.CONFIG.save();
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u865a\u62df\u5730\u5740\u5df2\u8bbe\u7f6e: " + trimmed + "." + mode + ".mcel")));
            }
            if (MCEL.CONFIG.publicMode) {
                string2 = MCEL.CONFIG.networks.isEmpty() ? PublicNodes.findFastest().uri : MCEL.CONFIG.networks.get((int)0).peer;
                network = new MCELConfig.Network("mcel-public", "mcel-public", string2);
                commandSourceStack.sendSystemMessage((Component)Component.literal("[MCEL] \u516c\u5171\u6a21\u5f0f: \u4f7f\u7528\u516c\u5f00\u7f51\u7edc mcel-public"));
            } else {
                if (MCEL.CONFIG.networks.isEmpty()) {
                    commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u8fd8\u6ca1\u6709\u7f51\u7edc\uff0c\u8bf7\u5148 mcel net create <name> <key>"));
                    return 0;
                }
                network = MCEL.CONFIG.networks.get(0);
            }
            EasyTierManager.start(network, MCEL.CONFIG.ipv4, MCEL.CONFIG.getTunnelHostname());
            int port = new com.mcel.server.ServerModeDetector().detectPort();
            commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u96a7\u9053\u5df2\u5f00\u542f! \u865a\u62dfIP: " + MCEL.CONFIG.ipv4)));
            if (!MCEL.CONFIG.alias.isEmpty()) {
                string2 = MCEL.CONFIG.fullAddress();
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u865a\u62df\u5730\u5740: " + string2)));
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u73a9\u5bb6\u8fde\u63a5\u5730\u5740: " + MCEL.CONFIG.ipv4 + ":" + port)));
                commandSourceStack.sendSystemMessage((Component)Component.literal("\u2500\u2500 \u7ed9\u597d\u53cb\uff08\u53ef\u53ea\u88c5 EasyTier\u3001\u4e0d\u88c5\u672c\u6a21\u7ec4\uff09\u7684\u52a0\u5165\u65b9\u5f0f \u2500\u2500"));
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("1. \u597d\u53cb\u4e0b\u8f7d EasyTier \u5e76\u52a0\u5165\u672c\u7f51\u7edc" + (String)(MCEL.CONFIG.publicMode ? "\uff08\u516c\u5171\u7f51\u7edc mcel-public / \u5bc6\u94a5 mcel-public\uff09" : "\uff08\u7f51\u7edc\u540d " + MCEL.CONFIG.networks.get((int)0).name + " / \u5bc6\u94a5 " + MCEL.CONFIG.networks.get((int)0).secret + "\uff09"))));
                commandSourceStack.sendSystemMessage((Component)Component.literal("2. \u597d\u53cb\u542f\u52a8 easytier-core \u65f6\u52a0\u53c2\u6570 --accept-dns --tld-dns-zone mcel.\uff08\u9700 TUN/\u7ba1\u7406\u5458\u6743\u9650\uff09"));
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("3. \u597d\u53cb\u5728 MC \u591a\u4eba\u6e38\u620f\u76f4\u63a5\u6dfb\u52a0\u670d\u52a1\u5668\u5730\u5740: " + string2)));
            } else {
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u73a9\u5bb6\u8fde\u63a5\u5730\u5740: " + MCEL.CONFIG.ipv4 + ":" + port)));
            }
        }
        catch (Exception exception) {
            commandSourceStack.sendFailure((Component)Component.literal((String)("[MCEL] \u542f\u52a8\u5931\u8d25: " + exception.getMessage())));
        }
        return 1;
    }

    private static int tstop(CommandContext<CommandSourceStack> commandContext) {
        try {
            EasyTierManager.stop();
            ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal("[MCEL] \u96a7\u9053\u5df2\u5173\u95ed"));
        }
        catch (Exception exception) {
            ((CommandSourceStack)commandContext.getSource()).sendFailure((Component)Component.literal((String)("[MCEL] \u5173\u95ed\u5931\u8d25: " + exception.getMessage())));
        }
        return 1;
    }

    private static int rename(CommandContext<CommandSourceStack> commandContext) {
        CommandSourceStack commandSourceStack = (CommandSourceStack)commandContext.getSource();
        String string = StringArgumentType.getString(commandContext, "alias").trim();
        if (!MCELCommands.isValidAlias(string)) {
            commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u865a\u62df\u5730\u5740\u9700 2-10 \u5b57\u7b26\uff0c\u4ec5\u9650\u5b57\u6bcd\u6570\u5b57\u4e0b\u5212\u7ebf"));
            return 0;
        }
        String string2 = MCELCommands.detectGameMode(commandSourceStack.getServer());
        MCEL.CONFIG.alias = string;
        MCEL.CONFIG.gameMode = string2;
        MCEL.CONFIG.save();
        commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u865a\u62df\u5730\u5740\u5df2\u66f4\u65b0: " + string + "." + string2 + ".mcel\uff08\u6267\u884c mcel trestart \u540e\u751f\u6548\uff09")));
        return 1;
    }

    private static int autoStart(CommandContext<CommandSourceStack> commandContext, boolean bl) {
        MCEL.CONFIG.autoStart = bl;
        MCEL.CONFIG.save();
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)("[MCEL] \u81ea\u52a8\u542f\u52a8\u5df2" + (bl ? "\u5f00\u542f" : "\u5173\u95ed"))));
        return 1;
    }

    private static int npublic(CommandContext<CommandSourceStack> commandContext) {
        CommandSourceStack commandSourceStack = (CommandSourceStack)commandContext.getSource();
        MCEL.CONFIG.publicMode = !MCEL.CONFIG.publicMode;
        MCEL.CONFIG.save();
        if (MCEL.CONFIG.publicMode) {
            commandSourceStack.sendSystemMessage((Component)Component.literal("[MCEL] \u516c\u5171\u6a21\u5f0f\u5df2\u5f00\u542f: \u4efb\u4f55\u4eba\u53ef\u901a\u8fc7\u865a\u62df\u5730\u5740\u52a0\u5165\uff0c\u65e0\u9700\u7f51\u7edc\u5bc6\u7801"));
            commandSourceStack.sendSystemMessage((Component)Component.literal("[MCEL] \u516c\u5171\u7f51\u7edc: mcel-public (tstart \u65f6\u81ea\u52a8\u4f7f\u7528)"));
        } else {
            commandSourceStack.sendSystemMessage((Component)Component.literal("[MCEL] \u516c\u5171\u6a21\u5f0f\u5df2\u5173\u95ed: \u4ec5\u77e5\u9053\u7f51\u7edc\u540d\u548c\u5bc6\u94a5\u7684\u4eba\u53ef\u52a0\u5165"));
        }
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> commandContext) {
        CommandSourceStack commandSourceStack = (CommandSourceStack)commandContext.getSource();
        commandSourceStack.sendSystemMessage(MCEL.CONFIG.toComponent());
        if (!MCEL.CONFIG.networks.isEmpty()) {
            MCELConfig.Network network = MCEL.CONFIG.networks.get(0);
            commandSourceStack.sendSystemMessage((Component)Component.literal((String)("\u5f53\u524d\u7f51\u7edc: " + network.name + "  \u5bc6\u94a5: " + network.secret + "  \u8282\u70b9: " + network.peer)));
        } else {
            commandSourceStack.sendSystemMessage((Component)Component.literal("\u5f53\u524d\u7f51\u7edc: (\u672a\u521b\u5efa)"));
        }
        commandSourceStack.sendSystemMessage((Component)Component.literal((String)("\u96a7\u9053\u72b6\u6001: " + (EasyTierManager.isRunning() ? "\u8fd0\u884c\u4e2d" : "\u672a\u8fd0\u884c"))));
        // 节点检查（原 node check 融合进 status）
        String selectedUri = null;
        String selectedLabel = null;
        if (MCEL.CONFIG.publicMode) {
            selectedUri = MCEL.CONFIG.networks.isEmpty() ? PublicNodes.findFastest().uri : MCEL.CONFIG.networks.get(0).peer;
            selectedLabel = "mcel-public (\u516c\u5171\u6a21\u5f0f)";
        } else if (!MCEL.CONFIG.networks.isEmpty()) {
            selectedUri = MCEL.CONFIG.networks.get(0).peer;
            selectedLabel = MCEL.CONFIG.networks.get(0).name;
        }
        if (selectedUri != null) {
            StringBuilder sb = new StringBuilder("--- \u8282\u70b9\u68c0\u67e5 ---\n");
            PublicNodes.Node matched = MCELCommands.findNodeByUri(selectedUri);
            if (matched != null) {
                sb.append("\u5f53\u524d\u8282\u70b9: ").append(matched.toString()).append("\n");
            } else {
                sb.append("\u5f53\u524d\u8282\u70b9(\u81ea\u5b9a\u4e49): ").append(selectedUri).append("\n");
            }
            sb.append("\u6240\u5c5e\u7f51\u7edc: ").append(selectedLabel).append("\n");
            NodeProbe probe = MCELCommands.probe(selectedUri);
            sb.append("  DNS \u89e3\u6790: ").append(probe.ip).append("\n");
            sb.append("  TCP \u5ef6\u8fdf: ").append(probe.reachable ? probe.latencyMs : "\u4e0d\u53ef\u8fbe").append("\n");
            sb.append("  \u53ef\u8fbe: ").append(probe.reachable ? "\u662f" : "\u5426").append("\n");
            if (matched != null) {
                sb.append("  \u53ef\u4e2d\u8f6c: ").append(matched.relay ? "\u662f" : "\u5426").append("\n");
            }
            sb.append("\n\u6240\u6709\u516c\u5171\u8282\u70b9:\n");
            for (PublicNodes.Node n : PublicNodes.NODES) {
                boolean current = n.uri.equals(selectedUri);
                NodeProbe p = MCELCommands.probe(n.uri);
                sb.append(String.format("  %s %-12s %-10s %s%n",
                    current ? ">" : " ",
                    n.name,
                    n.region,
                    p.reachable ? p.latencyMs : "\u4e0d\u53ef\u8fbe"));
            }
            commandSourceStack.sendSystemMessage((Component)Component.literal(sb.toString()));
        }
        return 1;
    }

    private static int peers(CommandContext<CommandSourceStack> commandContext) {
        try {
            String string = EasyTierManager.listPeers();
            ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)(string.isEmpty() ? "\u6682\u65e0\u5bf9\u7b49\u8282\u70b9" : string)));
        }
        catch (Exception exception) {
            ((CommandSourceStack)commandContext.getSource()).sendFailure((Component)Component.literal((String)("\u67e5\u8be2\u5931\u8d25: " + exception.getMessage())));
        }
        return 1;
    }

    private static int trestart(CommandContext<CommandSourceStack> commandContext) {
        MCELCommands.restartTunnel(commandContext.getSource());
        return 1;
    }

    private static void restartTunnel(CommandSourceStack source) {
        try {
            if (!MCEL.CONFIG.publicMode && MCEL.CONFIG.networks.isEmpty()) {
                source.sendFailure(Component.literal("[MCEL] 还没有网络，请先 mcel net create <name> <key>（或开启 mcel npublic 公共模式）"));
                return;
            }
            EasyTierManager.stop();
            Thread.sleep(1000L);
            MCELConfig.Network network;
            if (MCEL.CONFIG.publicMode) {
                String peer = MCEL.CONFIG.networks.isEmpty() ? PublicNodes.findFastest().uri : MCEL.CONFIG.networks.get(0).peer;
                network = new MCELConfig.Network("mcel-public", "mcel-public", peer);
            } else {
                network = MCEL.CONFIG.networks.get(0);
            }
            EasyTierManager.start(network, MCEL.CONFIG.ipv4, MCEL.CONFIG.getTunnelHostname());
            source.sendSystemMessage(Component.literal("[MCEL] 隧道已重启"));
        }
        catch (Exception exception) {
            source.sendFailure(Component.literal("[MCEL] 重启失败: " + exception.getMessage()));
        }
    }

    private static int version(CommandContext<CommandSourceStack> commandContext) {
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal("Minecraft Easy Link (MCEL) v0.2.5 \u2014 EasyTier \u5185\u7f51\u7a7f\u900f\u8054\u673a\u6a21\u7ec4 (26.2)"));
        return 1;
    }

    private static int help(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== MCEL \u547d\u4ee4\u5e2e\u52a9 ===\nmcel net create <name> <key>             \u521b\u5efa\u7f51\u7edc\uff08\u81ea\u52a8\u9009\u6700\u4f4e\u5ef6\u8fdf\u8282\u70b9\uff09\nmcel node list                           \u5217\u51fa\u6240\u6709\u516c\u5171\u8282\u70b9\nmcel node set <uri>                      \u4fee\u6539\u8282\u70b9\uff08\u8fd0\u884c\u4e2d\u81ea\u52a8\u91cd\u542f\u96a7\u9053\uff09\nmcel tstart [alias]                      \u5f00\u542f\u96a7\u9053\uff08\u865a\u62df\u5730\u5740\u540d\u53ef\u9009\uff0c2-10\u5b57\u7b26\uff09\nmcel tstop                               \u5173\u95ed\u96a7\u9053\nmcel trestart                            \u91cd\u542f\u96a7\u9053\nmcel rename <alias>                      \u4fee\u6539\u865a\u62df\u5730\u5740\u540d\nmcel auto start on|off                   \u81ea\u52a8\u5f00/\u5173\nmcel npublic                             \u5207\u6362\u516c\u5171\u7f51\u7edc\u6a21\u5f0f\uff08\u65e0\u9700\u5bc6\u7801\u5373\u53ef\u52a0\u5165\uff09\nmcel status                              \u67e5\u770b\u72b6\u6001\u53ca\u8282\u70b9\u68c0\u67e5\uff08DNS\u3001\u5ef6\u8fdf\u3001\u53ef\u8fbe\u6027\uff09\nmcel peers                               \u67e5\u770b\u5bf9\u7b49\u8282\u70b9\nmcel version                             \u7248\u672c\u4fe1\u606f\nmcel help                                \u5b8c\u6574\u5e2e\u52a9\nmcel                                     \u7b80\u6d01\u5e2e\u52a9";
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)string));
        return 1;
    }

    private static int compactHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== MCEL \u547d\u4ee4\u5206\u652f ===\nmcel net            \u7f51\u7edc\uff08create\uff09\nmcel node           \u516c\u5171\u8282\u70b9\uff08list / set\uff09\nmcel tstart [alias] \u5f00\u542f\u96a7\u9053\uff08\u865a\u62df\u5730\u5740\u540d\u53ef\u9009\uff09\nmcel tstop          \u5173\u95ed\u96a7\u9053\nmcel trestart       \u91cd\u542f\u96a7\u9053\nmcel rename <alias> \u4fee\u6539\u865a\u62df\u5730\u5740\u540d\nmcel auto           \u81ea\u52a8\u5f00\u5173\uff08start on/off\uff09\nmcel npublic        \u516c\u5171\u7f51\u7edc\u6a21\u5f0f\nmcel status         \u72b6\u6001\u53ca\u8282\u70b9\u68c0\u67e5\nmcel peers          \u5bf9\u7b49\u8282\u70b9\nmcel version        \u7248\u672c\u4fe1\u606f\nmcel help           \u5b8c\u6574\u5e2e\u52a9\n\u2192 \u5355\u8f93 mcel <\u5206\u652f> \u53ef\u770b\u8be5\u5206\u652f\u8be6\u60c5\uff0c\u5982 mcel node";
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)string));
        return 1;
    }

    private static int netHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== mcel net \u5206\u652f ===\nmcel net create <name> <key>   \u521b\u5efa\u7f51\u7edc\uff08\u81ea\u52a8\u9009\u6700\u4f4e\u5ef6\u8fdf\u8282\u70b9\uff09";
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)string));
        return 1;
    }

    private static int nodeHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== mcel node \u5206\u652f ===\nmcel node list        \u5217\u51fa\u6240\u6709\u516c\u5171\u8282\u70b9\nmcel node set <uri>   \u4fee\u6539\u8282\u70b9\uff08\u8fd0\u884c\u4e2d\u81ea\u52a8\u91cd\u542f\u96a7\u9053\uff09";
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)string));
        return 1;
    }

    private static int autoHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== mcel auto \u5206\u652f ===\nmcel auto start on   \u5f00\u542f\u81ea\u52a8\u542f\u52a8\nmcel auto start off  \u5173\u95ed\u81ea\u52a8\u542f\u52a8";
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)string));
        return 1;
    }

    private static String detectGameMode(MinecraftServer minecraftServer) {
        try {
            String string = minecraftServer.getWorldData().getGameType().getName();
            return string != null ? string : "survival";
        }
        catch (Exception exception) {
            return "survival";
        }
    }

    private static boolean isValidAlias(String string) {
        return string != null && string.matches("[a-zA-Z0-9_]{2,10}");
    }
}

