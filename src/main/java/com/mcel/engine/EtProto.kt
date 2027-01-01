package com.mcel.engine

import java.security.SecureRandom
import java.util.Base64

/** 轻量 protobuf 编解码：只覆盖 MCEL 需要的几个 EasyTier 管理 RPC 消息 */
object EtProto {
    class ProtoReader(private val buf: ByteArray) {
        var pos = 0
        fun hasMore() = pos < buf.size
        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("varint too long")
        }
        fun readTag(): Int = readVarint().toInt()
        fun readBytes(): ByteArray {
            val len = readVarint().toInt()
            val out = buf.copyOfRange(pos, pos + len)
            pos += len
            return out
        }
        fun skip(wireType: Int) {
            when (wireType) {
                0 -> readVarint()
                1 -> pos += 8
                2 -> { val len = readVarint().toInt(); pos += len }
                5 -> pos += 4
                else -> throw IllegalArgumentException("bad wire type $wireType")
            }
        }
    }

    private fun writeVarint(out: java.io.ByteArrayOutputStream, v: Long) {
        var x = v
        while (true) {
            if (x and 0x7FL.inv() == 0L) { out.write(x.toInt()); return }
            out.write(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
    }
    private fun writeTag(out: java.io.ByteArrayOutputStream, field: Int, wire: Int) = writeVarint(out, ((field shl 3) or wire).toLong())
    private fun writeBytesField(out: java.io.ByteArrayOutputStream, field: Int, data: ByteArray) {
        writeTag(out, field, 2); writeVarint(out, data.size.toLong()); out.write(data)
    }
    private fun writeStringField(out: java.io.ByteArrayOutputStream, field: Int, s: String) = writeBytesField(out, field, s.toByteArray(Charsets.UTF_8))
    private fun writeVarintField(out: java.io.ByteArrayOutputStream, field: Int, v: Long) {
        writeTag(out, field, 0); writeVarint(out, v)
    }

    /** common.DirectRpcRequest { string full_method_name=1; bytes request=2; optional uint64 timeout_ms=3; } */
    fun encodeDirectRpcRequest(fullMethodName: String, request: ByteArray, timeoutMs: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        writeStringField(out, 1, fullMethodName)
        writeBytesField(out, 2, request)
        writeVarintField(out, 3, timeoutMs)
        return out.toByteArray()
    }

    /** api.instance.ListRouteRequest { InstanceIdentifier instance = 1; } -- 留空 = UnambiguousDefault */
    fun encodeListRouteRequest(): ByteArray = ByteArray(0)

    /** api.instance.ListPeerRequest { InstanceIdentifier instance = 1; } */
    fun encodeListPeerRequest(): ByteArray = ByteArray(0)

    class RpcError(message: String) : RuntimeException(message)

    /** common.RpcResponse { bytes response=1; error.Error error=2; uint64 runtime_us=3; } */
    fun decodeRpcResponse(buf: ByteArray): ByteArray {
        val r = ProtoReader(buf)
        var response: ByteArray? = null
        var error: ByteArray? = null
        while (r.hasMore()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when {
                field == 1 && wire == 2 -> response = r.readBytes()
                field == 2 && wire == 2 -> error = r.readBytes()
                else -> r.skip(wire)
            }
        }
        if (error != null) throw RpcError("RPC 返回错误: " + decodeError(error))
        return response ?: ByteArray(0)
    }

    /** error.Error { oneof error_kind { ... } } — 尽量取出可读信息 */
    private fun decodeError(buf: ByteArray): String {
        return try {
            val r = ProtoReader(buf)
            val sb = StringBuilder()
            while (r.hasMore()) {
                val tag = r.readTag()
                val field = tag ushr 3
                val wire = tag and 7
                if (wire == 2) {
                    val inner = r.readBytes()
                    // OtherError{ message=1 } / ExecuteError 等常见结构里通常含字符串字段
                    sb.append(extractStrings(inner))
                } else r.skip(wire)
            }
            if (sb.isEmpty()) "error" else sb.toString()
        } catch (t: Throwable) {
            "error"
        }
    }

    private fun extractStrings(buf: ByteArray): String {
        val sb = StringBuilder()
        try {
            val r = ProtoReader(buf)
            while (r.hasMore()) {
                val tag = r.readTag()
                val field = tag ushr 3
                val wire = tag and 7
                if (wire == 2) {
                    val b = r.readBytes()
                    val s = String(b, Charsets.UTF_8)
                    if (s.isNotEmpty() && s.all { it.code in 32..126 || it.code > 127 }) sb.append(s).append(' ')
                } else r.skip(wire)
            }
        } catch (_: Throwable) {}
        return sb.toString().trim()
    }

    data class Route(val peerId: Long, val hostname: String, val ipv4: String)

    /** api.instance.ListRouteResponse { repeated Route routes=1; } */
    fun decodeListRouteResponse(buf: ByteArray): List<Route> {
        val out = ArrayList<Route>()
        val r = ProtoReader(buf)
        while (r.hasMore()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            if (field == 1 && wire == 2) {
                out.add(decodeRoute(r.readBytes()))
            } else r.skip(wire)
        }
        return out
    }

    /** api.instance.Route { uint32 peer_id=1; common.Ipv4Inet ipv4_addr=2; string hostname=6; } */
    private fun decodeRoute(buf: ByteArray): Route {
        val r = ProtoReader(buf)
        var peerId = 0L
        var hostname = ""
        var ipv4 = ""
        while (r.hasMore()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when {
                field == 1 && wire == 0 -> peerId = r.readVarint()
                field == 2 && wire == 2 -> ipv4 = decodeIpv4Inet(r.readBytes())
                field == 6 && wire == 2 -> hostname = String(r.readBytes(), Charsets.UTF_8)
                else -> r.skip(wire)
            }
        }
        return Route(peerId, hostname, ipv4)
    }

    /** common.Ipv4Inet { common.Ipv4Addr address=1; uint32 network_length=2; } */
    private fun decodeIpv4Inet(buf: ByteArray): String {
        val r = ProtoReader(buf)
        var addr = 0L
        while (r.hasMore()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when {
                field == 1 && wire == 2 -> addr = decodeIpv4Addr(r.readBytes())
                else -> r.skip(wire)
            }
        }
        if (addr == 0L) return ""
        return "${(addr ushr 24) and 0xFF}.${(addr ushr 16) and 0xFF}.${(addr ushr 8) and 0xFF}.${addr and 0xFF}"
    }

    /** common.Ipv4Addr { oneof addr { uint32 ipv4 = 1; ... } } — 也可能是 bytes；两种都兼容 */
    private fun decodeIpv4Addr(buf: ByteArray): Long {
        val r = ProtoReader(buf)
        var result = 0L
        while (r.hasMore()) {
            val tag = r.readTag()
            val field = tag ushr 3
            val wire = tag and 7
            when {
                field == 1 && wire == 0 -> {
                    val v = r.readVarint()
                    // protobuf 里的 IPv4 可能是 uint32 host order（小端字节序写成 u32）；常见为 network order
                    // 直接按 big-endian 转点分十进制
                    result = v and 0xFFFFFFFFL
                }
                field == 1 && wire == 2 -> {
                    val b = r.readBytes()
                    if (b.size == 4) {
                        result = ((b[0].toLong() and 0xFF) shl 24) or ((b[1].toLong() and 0xFF) shl 16) or
                            ((b[2].toLong() and 0xFF) shl 8) or (b[3].toLong() and 0xFF)
                    }
                }
                else -> r.skip(wire)
            }
        }
        return result
    }
}