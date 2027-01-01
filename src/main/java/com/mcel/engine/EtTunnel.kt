package com.mcel.engine

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.BiConsumer

/**
 * 纯 JVM EasyTier 隧道的高层封装：负责生成 TOML 配置、启动 [EtEngine]、
 * 把虚拟网络端口桥接到本机端口（服务端/局域网共享），以及本地端口 → 虚拟 IP:端口 的转发（客户端）。
 *
 * 用法：
 *  - 服务端：`EtTunnel.start(name, secret, peer, ipv4, hostname, bindVirtualPort=25565, sink)`，
 *    引擎在虚拟网络里监听该端口，accept 出来的流会被桥接到 127.0.0.1:端口。
 *  - 客户端：`EtTunnel.start(name, secret, peer, ipv4, hostname, bindVirtualPort=0, sink)`，
 *    然后用 `lookupPeer(hostname)` 找对端虚拟 IP，再 `startForwarder(ip, port)` 开本地转发。
 */
class EtTunnel private constructor(
    private val engine: EtEngine,
    private val bridgeTargetPort: Int
) {
    @Volatile
    private var stopped = false
    private var listener: EtListener? = null
    private val forwarders = CopyOnWriteArrayList<Forwarder>()

    val isRunning: Boolean
        get() = !stopped && engine.isRunning

    /** 通过管理 RPC 查询路由表里是否存在指定 hostname 的对端，返回虚拟 IPv4（不带前缀） */
    fun lookupPeer(hostname: String): String? {
        return try {
            val routes = engine.listRoutes(3_000L)
            var fallback: String? = null
            val alias = hostname.substringBefore('.')
            for (route in routes) {
                val ip = route.ipv4.substringBefore('/').trim()
                if (ip.isEmpty() || !ip[0].isDigit()) continue
                val host = route.hostname.trim()
                if (host.equals(hostname, ignoreCase = true)) return ip
                if (fallback == null && host.isNotEmpty() && host.equals(alias, ignoreCase = true)) fallback = ip
            }
            fallback
        } catch (t: Throwable) {
            null
        }
    }

    /** 当前路由表文本表格，用于 `mcel peers` 和 `status` */
    fun listPeersText(): String {
        return try {
            val routes = engine.listRoutes(3_000L)
            if (routes.isEmpty()) return ""
            val sb = StringBuilder()
            sb.append(String.format("%-16s %-24s %s", "IPV4", "HOSTNAME", "PEER_ID")).append('\n')
            for (route in routes) {
                sb.append(
                    String.format(
                        "%-16s %-24s %d%n",
                        route.ipv4.ifEmpty { "-" },
                        route.hostname.ifEmpty { "-" },
                        route.peerId
                    )
                )
            }
            sb.toString().trimEnd()
        } catch (t: Throwable) {
            "查询失败: " + (t.message ?: t.javaClass.simpleName)
        }
    }

    /** 本地转发：监听 127.0.0.1:本地端口 → 通过虚拟网络连 targetHost:targetPort。返回本地端口 */
    @Synchronized
    fun startForwarder(targetHost: String, targetPort: Int, preferredLocalPort: Int): Int {
        if (stopped) throw EtException("隧道已停止")
        val server = ServerSocket()
        var localPort = preferredLocalPort
        if (preferredLocalPort > 0) {
            var bound = false
            for (p in preferredLocalPort until preferredLocalPort + 100) {
                try {
                    server.bind(InetSocketAddress("127.0.0.1", p))
                    localPort = p
                    bound = true
                    break
                } catch (_: Throwable) {
                }
            }
            if (!bound) throw EtException("没有可用的本地端口: $preferredLocalPort")
        } else {
            server.bind(InetSocketAddress("127.0.0.1", 0))
            localPort = server.localPort
        }
        val forwarder = Forwarder(server, targetHost, targetPort, localPort)
        forwarders.add(forwarder)
        forwarder.start()
        return localPort
    }

    @Synchronized
    fun stopForwarder(localPort: Int) {
        val iterator = forwarders.iterator()
        while (iterator.hasNext()) {
            val forwarder = iterator.next()
            if (forwarder.localPort == localPort) {
                forwarder.close()
                iterator.remove()
            }
        }
    }

    @Synchronized
    fun stopForwarders() {
        for (forwarder in forwarders) forwarder.close()
        forwarders.clear()
    }

    @Synchronized
    fun stop() {
        if (stopped) return
        stopped = true
        stopForwarders()
        try {
            listener?.close()
        } catch (_: Throwable) {
        }
        listener = null
        try {
            engine.close()
        } catch (_: Throwable) {
        }
    }

    private fun startAcceptLoop(bound: EtListener, targetPort: Int) {
        listener = bound
        Thread({
            while (!stopped) {
                try {
                    val stream = bound.accept(0L)
                    Thread({ bridge(stream, InetSocketAddress("127.0.0.1", targetPort)) }, "mcel-bridge")
                        .apply { isDaemon = true }.start()
                } catch (t: Throwable) {
                    if (stopped) break
                    try {
                        Thread.sleep(200L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }, "mcel-accept").apply { isDaemon = true }.start()
    }

    private fun bridge(stream: EtStream, target: InetSocketAddress) {
        val socket = Socket()
        try {
            socket.tcpNoDelay = true
            socket.connect(target, 5_000)
        } catch (t: Throwable) {
            System.err.println("[EtTunnel] bridge connect $target failed: $t")
            try {
                socket.close()
            } catch (_: Throwable) {
            }
            try {
                stream.close()
            } catch (_: Throwable) {
            }
            return
        }
        pump(stream, socket)
    }

    private fun pump(stream: EtStream, socket: Socket) {
        val up = Thread({
            try {
                val input = socket.getInputStream()
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) stream.write(if (n == buf.size) buf.copyOf() else buf.copyOf(n), 0L)
                }
                try {
                    stream.shutdownWrite(3_000L)
                } catch (_: Throwable) {
                }
            } catch (_: Throwable) {
                try {
                    stream.shutdownWrite(1_000L)
                } catch (_: Throwable) {
                }
                try {
                    stream.close()
                } catch (_: Throwable) {
                }
            }
        }, "mcel-pump-up")
        up.isDaemon = true
        val down = Thread({
            try {
                val output = socket.getOutputStream()
                while (true) {
                    val read = stream.read(32 * 1024, 0L)
                    if (read.eof) break
                    if (read.data.isEmpty()) continue
                    output.write(read.data)
                    output.flush()
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    socket.shutdownOutput()
                } catch (_: Throwable) {
                }
            }
        }, "mcel-pump-down")
        down.isDaemon = true
        up.start()
        down.start()
        try {
            down.join()
        } catch (_: InterruptedException) {
        }
        try {
            socket.shutdownOutput()
        } catch (_: Throwable) {
        }
        try {
            up.join(5_000L)
        } catch (_: InterruptedException) {
        }
        try {
            socket.close()
        } catch (_: Throwable) {
        }
        try {
            stream.close()
        } catch (_: Throwable) {
        }
    }

    private inner class Forwarder(
        private val server: ServerSocket,
        private val targetHost: String,
        private val targetPort: Int,
        val localPort: Int
    ) {
        fun start() {
            Thread({
                while (!stopped && !server.isClosed) {
                    try {
                        val client = server.accept()
                        client.tcpNoDelay = true
                        Thread({
                            try {
                                val stream = engine.connectTcp(targetHost, targetPort, 15_000L)
                                pump(stream, client)
                            } catch (t: Throwable) {
                                System.err.println("[EtTunnel] forward connect $targetHost:$targetPort failed: $t")
                                try {
                                    client.close()
                                } catch (_: Throwable) {
                                }
                            }
                        }, "mcel-fwd").apply { isDaemon = true }.start()
                    } catch (t: Throwable) {
                        if (stopped || server.isClosed) break
                    }
                }
            }, "mcel-fwd-accept").apply { isDaemon = true }.start()
        }

        fun close() {
            try {
                server.close()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        @JvmStatic
        fun buildToml(
            networkName: String,
            secret: String?,
            peerUri: String,
            ipv4: String,
            hostname: String?
        ): String {
            val sb = StringBuilder()
            sb.append("instance_id = \"").append(UUID.randomUUID()).append("\"\n")
            sb.append("instance_name = \"").append(escapeToml(hostname?.takeIf { it.isNotBlank() } ?: networkName)).append("\"\n")
            if (!hostname.isNullOrBlank()) {
                sb.append("hostname = \"").append(escapeToml(hostname)).append("\"\n")
            }
            val cidr = if (ipv4.contains('/')) ipv4.trim() else ipv4.trim() + "/24"
            sb.append("ipv4 = \"").append(escapeToml(cidr)).append("\"\n")
            sb.append("listeners = []\n")
            sb.append("[network_identity]\n")
            sb.append("network_name = \"").append(escapeToml(networkName)).append("\"\n")
            sb.append("network_secret = \"").append(escapeToml(secret ?: "")).append("\"\n")
            sb.append("[[peer]]\n")
            sb.append("uri = \"").append(escapeToml(peerUri.trim())).append("\"\n")
            sb.append("[flags]\n")
            sb.append("no_tun = true\n")
            sb.append("use_smoltcp = true\n")
            sb.append("disable_p2p = true\n")
            sb.append("enable_encryption = true\n")
            sb.append("bind_device = false\n")
            return sb.toString()
        }

        private fun escapeToml(s: String): String =
            s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")

        /**
         * 启动隧道（虚拟端口与本地目标端口相同）。
         * @param bindVirtualPort >0 时在虚拟网络里监听该端口并桥接到 127.0.0.1:同端口（局域网共享）；
         *                        0 时只作为客户端/出站节点启动
         */
        @JvmStatic
        fun start(
            networkName: String,
            secret: String?,
            peerUri: String,
            ipv4: String,
            hostname: String?,
            bindVirtualPort: Int,
            eventSink: BiConsumer<String, String>?
        ): EtTunnel = start(networkName, secret, peerUri, ipv4, hostname, bindVirtualPort, bindVirtualPort, eventSink)

        /**
         * 启动隧道。
         * @param bindVirtualPort 虚拟网络里监听的端口；>0 时接受连接并桥接到本机 127.0.0.1:targetLocalPort
         * @param targetLocalPort 本机实际服务端口（专用服务端固定虚拟 25565，桥接到真实 MC 端口）
         */
        @JvmStatic
        @Synchronized
        fun start(
            networkName: String,
            secret: String?,
            peerUri: String,
            ipv4: String,
            hostname: String?,
            bindVirtualPort: Int,
            targetLocalPort: Int,
            eventSink: BiConsumer<String, String>?
        ): EtTunnel {
            if (peerUri.isBlank()) throw EtException("节点地址为空")
            val toml = buildToml(networkName, secret, peerUri, ipv4, hostname)
            val sink = eventSink ?: BiConsumer { _, _ -> }
            val engine = EtEngine.start(toml, sink)
            val tunnel = EtTunnel(engine, bindVirtualPort)
            try {
                if (bindVirtualPort > 0) {
                    val bound = engine.bindTcp(bindVirtualPort)
                    tunnel.startAcceptLoop(bound, targetLocalPort)
                }
            } catch (t: Throwable) {
                tunnel.stop()
                throw t
            }
            return tunnel
        }
    }
}