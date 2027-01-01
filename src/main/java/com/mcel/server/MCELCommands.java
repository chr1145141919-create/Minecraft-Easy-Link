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
                .then(Commands.literal("net").executes(MCELCommands::netHelp)
                    .then(Commands.literal("create")
                        .then(Commands.argument("key", (ArgumentType)StringArgumentType.word())
                            .executes(commandContext -> MCELCommands.createNet((CommandContext<CommandSourceStack>)commandContext, StringArgumentType.getString((CommandContext)commandContext, "key"), null))
                            .then(Commands.argument("name", (ArgumentType)StringArgumentType.word())
                                .executes(commandContext -> MCELCommands.createNet((CommandContext<CommandSourceStack>)commandContext, StringArgumentType.getString((CommandContext)commandContext, "key"), StringArgumentType.getString((CommandContext)commandContext, "name"))))))
                    .then(Commands.literal("rename")
                        .then(Commands.argument("name", (ArgumentType)StringArgumentType.word())
                            .executes(commandContext -> MCELCommands.renameAlias((CommandContext<CommandSourceStack>)commandContext, StringArgumentType.getString((CommandContext)commandContext, "name"))))))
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
                .then(Commands.literal("server").executes(MCELCommands::serverHelp)
                    .then(Commands.literal("public").executes(MCELCommands::serverPublic)))
                .then(Commands.literal("status").executes(MCELCommands::status))
                .then(Commands.literal("peers").executes(MCELCommands::peers))
                .then(Commands.literal("trestart").executes(MCELCommands::trestart))
                .then(Commands.literal("version").executes(MCELCommands::version))
                .then(Commands.literal("help").executes(MCELCommands::help))
                .executes(MCELCommands::compactHelp));
    }

    private static int createNet(CommandContext<CommandSourceStack> commandContext, String key, String name) {
        CommandSourceStack source = commandContext.getSource();
        try {
            if (name == null || name.isBlank()) {
                name = MCEL.CONFIG.alias == null ? "" : MCEL.CONFIG.alias.trim();
                if (name.isEmpty()) {
                    source.sendFailure(Component.literal("[MCEL] 还没有服务器名，请先 mcel rename <服务器名>，或 mcel net create <密码> <服务器名>"));
                    return 0;
                }
            }
            name = name.trim();
            if (!isValidAlias(name)) {
                source.sendFailure(Component.literal("[MCEL] 服务器名需 2-10 字符，仅限字母数字下划线: " + name));
                return 0;
            }
            final String netName = name;
            if (MCEL.CONFIG.networks.stream().anyMatch(network -> network.name.equals(netName))) {
                source.sendFailure(Component.literal("[MCEL] 网络名已存在: " + name));
                return 0;
            }
            String peer = PublicNodes.findFastest().uri;
            // 0.3 起网络名=服务器名，保证客户端凭地址就能推出网络名
            MCEL.CONFIG.networks.clear();
            MCEL.CONFIG.networks.add(new MCELConfig.Network(name, key, peer));
            if (!name.equals(MCEL.CONFIG.alias)) {
                MCEL.CONFIG.alias = name;
                MCEL.CONFIG.gameMode = detectGameMode(source.getServer());
            }
            MCEL.CONFIG.save();
            source.sendSystemMessage(Component.literal("[MCEL] 网络已创建: " + name + " (节点: " + peer + ")"));
            source.sendSystemMessage(Component.literal("[MCEL] 服务器名/虚拟地址: " + MCEL.CONFIG.fullAddress() + "（客户端输密码即可加入）"));
        }
        catch (Exception exception) {
            source.sendFailure(Component.literal("[MCEL] 创建失败: " + exception.getMessage()));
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
            String uri = string == null ? "" : string.trim();
            String host = null;
            int port = -1;
            try {
                java.net.URI u = java.net.URI.create(uri);
                host = u.getHost();
                port = u.getPort();
            } catch (Exception ignored) {
            }
            if (host == null || host.isBlank() || port <= 0) {
                String stripped = uri.replaceFirst("^[a-z]+://", "");
                int slash = stripped.indexOf('/');
                if (slash > 0) stripped = stripped.substring(0, slash);
                int idx = stripped.lastIndexOf(':');
                if (idx > 0) {
                    host = stripped.substring(0, idx);
                    try {
                        port = Integer.parseInt(stripped.substring(idx + 1));
                    } catch (NumberFormatException e) {
                        port = -1;
                    }
                } else {
                    host = stripped;
                    port = uri.startsWith("wss") || uri.startsWith("https") ? 443 : 11010;
                }
            }
            if (host == null || host.isBlank() || port <= 0) {
                return new NodeProbe("-", "0", false);
            }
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
            commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u8fd8\u6ca1\u6709\u7f51\u7edc\uff0c\u8bf7\u5148 mcel net create <密码>"));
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
                commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u8fd8\u6ca1\u6709\u7f51\u7edc\uff0c\u8bf7\u5148 mcel net create <密码>\uff08\u6216\u5f00\u542f mcel server public \u516c\u5171\u6a21\u5f0f\uff09"));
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
                if (!MCEL.CONFIG.networks.isEmpty()) {
                    MCEL.CONFIG.networks.get(0).name = trimmed;
                }
                MCEL.CONFIG.save();
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u865a\u62df\u5730\u5740\u5df2\u8bbe\u7f6e: " + trimmed + ".mcel")));
            }
            if (MCEL.CONFIG.publicMode) {
                string2 = PublicNodes.resolvePeer(MCEL.CONFIG.networks.isEmpty() ? null : MCEL.CONFIG.networks.get(0).peer);
                network = new MCELConfig.Network("mcel-public", "mcel-public", string2);
                commandSourceStack.sendSystemMessage((Component)Component.literal("[MCEL] \u516c\u5171\u6a21\u5f0f: \u4f7f\u7528\u516c\u5f00\u7f51\u7edc mcel-public"));
            } else {
                if (MCEL.CONFIG.networks.isEmpty()) {
                    commandSourceStack.sendFailure((Component)Component.literal("[MCEL] \u8fd8\u6ca1\u6709\u7f51\u7edc\uff0c\u8bf7\u5148 mcel net create <密码>"));
                    return 0;
                }
                network = MCEL.CONFIG.networks.get(0);
            }
            int port = new com.mcel.server.ServerModeDetector().detectPort();
            MCEL.CONFIG.ipv4 = EasyTierManager.start(network, MCEL.CONFIG.ipv4, MCEL.CONFIG.getTunnelHostname());
            MCEL.CONFIG.save();
            commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u96a7\u9053\u5df2\u5f00\u542f! \u865a\u62dfIP: " + MCEL.CONFIG.ipv4)));
            if (!MCEL.CONFIG.alias.isEmpty()) {
                string2 = MCEL.CONFIG.fullAddress();
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u865a\u62df\u5730\u5740: " + string2)));
                commandSourceStack.sendSystemMessage((Component)Component.literal((String)("[MCEL] \u73a9\u5bb6\u8fde\u63a5\u5730\u5740: " + MCEL.CONFIG.ipv4 + ":" + port)));
                String secret = MCEL.CONFIG.publicMode ? null : MCEL.CONFIG.networks.get(0).secret;
                commandSourceStack.sendSystemMessage(Component.literal("── 好友加入方式（需安装 MCEL 模组）──"));
                commandSourceStack.sendSystemMessage(Component.literal("1. 好友打开 多人游戏 → 添加服务器"));
                commandSourceStack.sendSystemMessage(Component.literal("2. 服务器地址填: " + string2));
                if (secret != null) {
                    commandSourceStack.sendSystemMessage(Component.literal("3. 弹出密码框时输入服务器密码: " + secret));
                } else {
                    commandSourceStack.sendSystemMessage(Component.literal("3. 公共网络无需密码，直接加入"));
                }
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
        return renameAlias(commandContext, StringArgumentType.getString(commandContext, "alias"));
    }

    private static int renameAlias(CommandContext<CommandSourceStack> commandContext, String alias) {
        CommandSourceStack source = commandContext.getSource();
        String name = alias == null ? "" : alias.trim();
        if (!isValidAlias(name)) {
            source.sendFailure(Component.literal("[MCEL] 服务器名需 2-10 字符，仅限字母数字下划线"));
            return 0;
        }
        String mode = detectGameMode(source.getServer());
        MCEL.CONFIG.alias = name;
        MCEL.CONFIG.gameMode = mode;
        if (!MCEL.CONFIG.networks.isEmpty()) {
            MCEL.CONFIG.networks.get(0).name = name;
        }
        MCEL.CONFIG.save();
        source.sendSystemMessage(Component.literal("[MCEL] 服务器名已更新: " + MCEL.CONFIG.fullAddress()));
        if (!MCEL.CONFIG.networks.isEmpty()) {
            source.sendSystemMessage(Component.literal("[MCEL] 网络名已同步为: " + name));
        }
        if (EasyTierManager.isRunning()) {
            restartTunnel(source);
        } else {
            source.sendSystemMessage(Component.literal("[MCEL] 隧道未运行，下次 tstart 生效"));
        }
        return 1;
    }

    private static int autoStart(CommandContext<CommandSourceStack> commandContext, boolean bl) {
        MCEL.CONFIG.autoStart = bl;
        MCEL.CONFIG.save();
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal((String)("[MCEL] \u81ea\u52a8\u542f\u52a8\u5df2" + (bl ? "\u5f00\u542f" : "\u5173\u95ed"))));
        return 1;
    }

    private static int serverPublic(CommandContext<CommandSourceStack> commandContext) {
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
            selectedUri = PublicNodes.resolvePeer(MCEL.CONFIG.networks.isEmpty() ? null : MCEL.CONFIG.networks.get(0).peer);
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
                source.sendFailure(Component.literal("[MCEL] 还没有网络，请先 mcel net create <密码>（或开启 mcel server public 公共模式）"));
                return;
            }
            EasyTierManager.stop();
            Thread.sleep(1000L);
            MCELConfig.Network network;
            if (MCEL.CONFIG.publicMode) {
                String peer = PublicNodes.resolvePeer(MCEL.CONFIG.networks.isEmpty() ? null : MCEL.CONFIG.networks.get(0).peer);
                network = new MCELConfig.Network("mcel-public", "mcel-public", peer);
            } else {
                network = MCEL.CONFIG.networks.get(0);
            }
            MCEL.CONFIG.ipv4 = EasyTierManager.start(network, MCEL.CONFIG.ipv4, MCEL.CONFIG.getTunnelHostname());
            MCEL.CONFIG.save();
            source.sendSystemMessage(Component.literal("[MCEL] 隧道已重启"));
        }
        catch (Exception exception) {
            source.sendFailure(Component.literal("[MCEL] 重启失败: " + exception.getMessage()));
        }
    }

    private static int version(CommandContext<CommandSourceStack> commandContext) {
        ((CommandSourceStack)commandContext.getSource()).sendSystemMessage((Component)Component.literal("Minecraft Easy Link (MCEL) v0.3.0 \u2014 EasyTier \u5185\u7f51\u7a7f\u900f\u8054\u673a\u6a21\u7ec4 (26.2)"));
        return 1;
    }

    private static int help(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== MCEL 命令帮助 ===\n"
            + "mcel net create <密码> [服务器名]     创建网络（网络名默认=服务器名，自动选最低延迟节点）\n"
            + "mcel net rename <服务器名>           修改网络名（同时改虚拟地址，运行中自动重启）\n"
            + "mcel node list                       列出所有公共节点\n"
            + "mcel node set <uri>                  修改节点（运行中自动重启隧道）\n"
            + "mcel tstart [alias]                  开启隧道（虚拟地址名可选，2-10字符）\n"
            + "mcel tstop                           关闭隧道\n"
            + "mcel trestart                        重启隧道\n"
            + "mcel rename <alias>                  修改服务器名/虚拟地址名（网络名同步、自动重启）\n"
            + "mcel auto start on|off               自动开/关\n"
            + "mcel server public                         切换公共网络模式（无需密码即可加入）\n"
            + "mcel status                          查看状态及节点检查（DNS、延迟、可达性）\n"
            + "mcel peers                           查看对等节点\n"
            + "mcel version                         版本信息\n"
            + "mcel help                            完整帮助\n"
            + "mcel                                 简洁帮助\n"
            + "── 客户端玩法 ──\n"
            + "多人游戏 → 添加服务器，地址填 <名字>.<端口>.mcel（如 alice.25565.mcel，简写 alice.mcel），私有网络输密码即可";
        commandContext.getSource().sendSystemMessage(Component.literal(string));
        return 1;
    }

    private static int compactHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== MCEL 命令分支 ===\n"
            + "mcel net           网络（create / rename）\n"
            + "mcel node          公共节点（list / set）\n"
            + "mcel tstart [alias] 开启隧道（虚拟地址名可选）\n"
            + "mcel tstop         关闭隧道\n"
            + "mcel trestart      重启隧道\n"
            + "mcel rename <alias> 修改服务器名/虚拟地址名\n"
            + "mcel auto          自动开关（start on/off）\n"
            + "mcel server        服务端模式（public：公共网络）\n"
            + "mcel status        状态及节点检查\n"
            + "mcel peers         对等节点\n"
            + "mcel version       版本信息\n"
            + "mcel help          完整帮助\n"
            + "→ 单输 mcel <分支> 可看该分支详情，如 mcel node";
        commandContext.getSource().sendSystemMessage(Component.literal(string));
        return 1;
    }

    private static int serverHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== mcel server 分支 ===\n"
            + "mcel server public   切换公共网络模式（无需密码，任何人可加入；同名公共服会被拒绝）";
        commandContext.getSource().sendSystemMessage(Component.literal(string));
        return 1;
    }

    private static int netHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== mcel net 分支 ===\n"
            + "mcel net create <密码> [服务器名]   创建网络（网络名默认=服务器名）\n"
            + "mcel net rename <服务器名>         修改网络名（同步改虚拟地址，运行中自动重启）";
        commandContext.getSource().sendSystemMessage(Component.literal(string));
        return 1;
    }

    private static int nodeHelp(CommandContext<CommandSourceStack> commandContext) {
        String string = "=== mcel node 分支 ===\n"
            + "mcel node list       列出所有公共节点\n"
            + "mcel node set <uri>  修改节点（运行中自动重启隧道）";
        commandContext.getSource().sendSystemMessage(Component.literal(string));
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

