package com.mcel.client

import com.mcel.MCEL
import com.mcel.client.gui.McelPasswordScreen
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ConnectScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.multiplayer.ServerData
import net.minecraft.client.multiplayer.resolver.ServerAddress
import java.util.Locale

/**
 * `.mcel` 虚拟地址的连接流程：解析地址 → 猜/验证密码 → 连接隧道 → 查找对端虚拟 IP → 本机转发并加入。
 *
 * 地址格式：`<alias>.<port>.mcel`（服务端简写 `<alias>.mcel`，端口默认 25565）
 *  - alias 即服务端的 EasyTier hostname（网络名默认等于服务器名 alias）
 *  - 公共网络 mcel-public 无需密码；私有网络需要服务端网络密钥（= 客户端要输的「服务器密码」）
 */
object McelFlow {
    private val ALIAS_RE = Regex("[A-Za-z0-9_]{2,10}")
    private const val PUBLIC_NETWORK = "mcel-public"

    /**
     * 客户端地址：<名字>.<端口>.mcel（如 alice.25565.mcel / alice.54321.mcel）；
     * 也接受服务端打印的简写 <名字>.mcel（端口默认 25565）。
     */
    data class Address(val alias: String, val port: Int, val raw: String) {
        val hostname: String get() = alias
        val full: String get() = "$alias.$port.mcel"
    }

    @JvmStatic
    fun parse(ip: String?): Address? {
        if (ip == null) return null
        val s = ip.trim()
        if (!s.lowercase(Locale.ROOT).endsWith(".mcel")) return null
        val body = s.substring(0, s.length - 5)
        val parts = body.split(".")
        val alias: String
        val port: Int
        when (parts.size) {
            1 -> { alias = parts[0]; port = 25565 }
            2 -> {
                alias = parts[0]
                port = parts[1].toIntOrNull() ?: return null
            }
            else -> return null
        }
        if (!ALIAS_RE.matches(alias)) return null
        if (port !in 1..65535) return null
        return Address(alias, port, s)
    }

    /** 原版「加入」列表/直连触发：`.mcel` 地址自动走 MCEL 流程 */
    @JvmStatic
    fun connectFromServerList(screen: Screen, data: ServerData) {
        val addr = parse(data.ip) ?: return
        startThread { runFlow(screen, data, addr, null, null) }
    }

    /** 密码界面提交 */
    @JvmStatic
    fun connectWithPassword(screen: McelPasswordScreen, data: ServerData, password: String) {
        val addr = parse(data.ip) ?: return
        startThread { runFlow(screen.parentScreen, data, addr, password, screen) }
    }

    private fun startThread(block: () -> Unit) {
        Thread(block, "mcel-connect").apply { isDaemon = true }.start()
    }

    private fun runFlow(
        parent: Screen,
        data: ServerData,
        addr: Address,
        password: String?,
        pwScreen: McelPasswordScreen?
    ) {
        try {
            // 1) 用户刚输入的密码
            if (password != null) {
                status(pwScreen, "正在验证密码…")
                val ip = joinAndResolve(addr, addr.alias, password)
                if (ip != null) {
                    MCELClient.CONFIG.secrets[addr.alias] = password
                    MCELClient.CONFIG.save()
                    finish(parent, data, addr, ip)
                } else {
                    status(pwScreen, "密码错误，或服务器未在线")
                    busy(pwScreen, false)
                }
                return
            }
            // 2) 之前保存过的密码
            val saved = MCELClient.CONFIG.secrets[addr.alias]
            if (saved != null) {
                status(pwScreen, "正在连接…")
                val ip = joinAndResolve(addr, addr.alias, saved)
                if (ip != null) {
                    finish(parent, data, addr, ip)
                    return
                }
                MCELClient.CONFIG.secrets.remove(addr.alias)
                MCELClient.CONFIG.save()
            }
            // 3) 公共网络探测（无需密码）
            status(pwScreen, "正在探测公共网络…")
            val publicIp = joinAndResolve(addr, PUBLIC_NETWORK, PUBLIC_NETWORK)
            if (publicIp != null) {
                finish(parent, data, addr, publicIp)
                return
            }
            // 4) 需要服务器密码
            status(pwScreen, "该服务器需要密码")
            if (pwScreen == null) {
                Minecraft.getInstance().execute {
                    Minecraft.getInstance().gui.setScreen(McelPasswordScreen(parent, data, addr))
                }
            } else {
                busy(pwScreen, false)
            }
        } catch (t: Throwable) {
            MCEL.LOGGER.warn("[MCEL] 连接流程失败", t)
            status(pwScreen, "连接失败: " + (t.message ?: t.javaClass.simpleName))
            busy(pwScreen, false)
        }
    }

    private fun joinAndResolve(addr: Address, networkName: String, secret: String): String? {
        // 已经连着同一个网络的话先直接查对端，避免反复重启隧道
        if (ClientEasyTier.isRunning()) {
            lookupPeer(addr)?.let { return it }
        }
        ClientEasyTier.join(MCELClientConfig.Network(networkName, secret, null))
        for (i in 0 until 6) {
            Thread.sleep(800L)
            lookupPeer(addr)?.let { return it }
        }
        return null
    }

    /** 从引擎路由表里按 hostname（alias）找对端虚拟 IPv4 */
    @JvmStatic
    fun lookupPeer(addr: Address): String? {
        return try {
            ClientEasyTier.lookupPeer(addr.hostname)
        } catch (t: Throwable) {
            null
        }
    }

    private fun finish(parent: Screen, data: ServerData, addr: Address, ip: String) {
        try {
            val localPort = ClientEasyTier.startForwarder(ip, addr.port)
            val mc = Minecraft.getInstance()
            mc.execute {
                val serverData = ServerData(data.name ?: addr.alias, "127.0.0.1:$localPort", ServerData.Type.OTHER)
                ConnectScreen.startConnecting(parent, mc, ServerAddress.parseString("127.0.0.1:$localPort"), serverData, false, null)
            }
        } catch (t: Throwable) {
            MCEL.LOGGER.warn("[MCEL] 建立本机转发失败", t)
        }
    }

    private fun status(screen: McelPasswordScreen?, message: String) {
        if (screen == null) return
        Minecraft.getInstance().execute { screen.setStatus(message) }
    }

    private fun busy(screen: McelPasswordScreen?, value: Boolean) {
        if (screen == null) return
        Minecraft.getInstance().execute { screen.setBusy(value) }
    }
}
