package com.mcel.engine

import com.dylibso.chicory.runtime.ExportFunction
import com.dylibso.chicory.runtime.HostFunction
import com.dylibso.chicory.runtime.ImportValues
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.runtime.Memory
import com.dylibso.chicory.runtime.WasmFunctionHandle
import com.dylibso.chicory.wasm.Parser
import com.dylibso.chicory.wasm.types.FunctionType
import com.dylibso.chicory.wasm.types.ValType
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import java.util.function.BiConsumer
import kotlin.concurrent.withLock

class EtException(message: String) : RuntimeException(message)

/**
 * 纯 JVM 的 EasyTier 引擎：用 Chicory 运行官方 easytier-core 的 wasm32-wasip1 构建，
 * 主机侧实现 wasi_snapshot_preview1（WASI 预览1 的最小集合）与 easytier_host（WebSocket 隧道 ABI）、
 * 数据面（TCP connect/bind/accept/read/write）以及 management-rpc（ListRoute 等）。
 *
 * 线程模型：所有 guest 调用都在唯一的 "mcel-et-engine" 线程上执行；外部线程通过 submit() 提交命令。
 * WebSocket 回调线程只更新 host 状态并唤醒引擎。
 */
class EtEngine private constructor(private val configToml: String, private val eventSink: BiConsumer<String, String>) {

    companion object {
        private const val HOST_PENDING = -1L
        private const val HOST_INVALID = -3L
        private const val HOST_UNSUPPORTED = -4L
        private const val HOST_TUNNEL_CLOSED = -10L

        private const val PACKET_SINK_HANDLE = 1L
        private const val EVENT_SINK_HANDLE = 2L
        private const val FIRST_WS_HANDLE = 3L

        private const val MAX_CONNECTIONS = 256
        private const val MAX_MESSAGE_BYTES = 1024 * 1024
        private const val MAX_QUEUED_MESSAGES = 64
        private const val MAX_QUEUED_BYTES_PER_CONNECTION = 2 * 1024 * 1024
        private const val MAX_QUEUED_BYTES_PER_OBJECT = 16 * 1024 * 1024
        private const val MAX_URL_BYTES = 16 * 1024

        private const val INSTANCE_RUNNING = 2L
        private const val INSTANCE_STOPPED = 4L
        private const val NO_DEADLINE = Long.MAX_VALUE
        private const val MAX_ZERO_DEADLINE_DRIVES = 64
        private const val MAX_START_DRIVES = 512
        private const val MAX_STOP_DRIVES = 512

        private const val DATA_PLANE_ABI_VERSION = 4L
        private const val DATA_PLANE_TCP_CAPABILITY = 1L shl 1
        private const val COMPLETION_RECORD_LENGTH = 12
        private const val COMPLETION_BATCH_SIZE = 64
        private const val SOCKET_ADDRESS_LENGTH = 27
        private const val STREAM_RESULT_LENGTH = 8 + SOCKET_ADDRESS_LENGTH * 2
        private const val LISTENER_RESULT_LENGTH = 8 + SOCKET_ADDRESS_LENGTH
        private const val INFINITE_TIMEOUT = -1L
        private const val RPC_STATUS_PENDING = -6

        private const val WASI_SUCCESS = 0
        private const val WASI_EINVAL = 28
        private const val WASI_ENOSYS = 52
        private const val MAX_TIMER_MILLIS = 2_147_483_647L
        private const val NANOS_PER_MILLI = 1_000_000L

        private val WASM_BYTES: ByteArray by lazy {
            EtEngine::class.java.getResourceAsStream("/wasm/easytier_core.wasm")?.use { it.readBytes() }
                ?: throw EtException("缺少 /wasm/easytier_core.wasm")
        }

        /** 启动一个 EasyTier 实例（阻塞直到进入 RUNNING 状态） */
        @JvmStatic
        fun start(configToml: String, eventSink: BiConsumer<String, String>): EtEngine {
            val engine = EtEngine(configToml, eventSink)
            engine.thread = Thread({ engine.runLoop() }, "mcel-et-engine").apply {
                isDaemon = true
                start()
            }
            try {
                engine.submit(60_000L) { engine.initialize() }
            } catch (t: Throwable) {
                engine.forceStop()
                t.printStackTrace()
                throw if (t is EtException) t else EtException("EasyTier 引擎启动失败: ${t.message ?: t.javaClass.simpleName}")
            }
            return engine
        }
    }

    // ---------------- 线程与命令队列 ----------------
    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    private val commands = ArrayDeque<EngineCommand>()
    @Volatile private var thread: Thread? = null
    @Volatile private var closed = false
    private var exitLoop = false
    private var commandWatchdog: Long = 0L

    private class EngineCommand(
        val deadlineNanos: Long,
        val action: () -> Any?,
        val future: CompletableFuture<Any?>
    )

    // ---------------- guest 实例与导出 ----------------
    private var instance: Instance? = null
    private lateinit var mem: Memory
    private val exportCache = HashMap<String, ExportFunction?>()
    private var instanceHandle = 0L
    private var ready = false
    private var dataPlaneEnabled = false
    private var rpcEnabled = false
    private var lastError: Throwable? = null

    // ---------------- 调度状态 ----------------
    private var completionRequested = false
    private var wakePending = false
    private var nextDeadlineAt = Long.MAX_VALUE

    // ---------------- host tunnel 状态 ----------------
    private class Incoming(val bytes: ByteArray?, val error: Int)

    private class SockState(val handle: Long) {
        var ws: WebSocket? = null
        val incoming = ArrayDeque<Incoming>()
        var queuedBytes = 0
        var pendingReceive: Long? = null
        var remoteClosed = false
        var guestOwned = false
        var connectOp: Long? = null
        var fragment: ByteArrayOutputStream? = null
        var textFragment: StringBuilder? = null
    }

    private sealed class HostOp
    private class ReceiveOp(val handle: Long, val capacity: Int) : HostOp() {
        var isReady = false
        var message: Incoming? = null
    }
    private class SendOp(val handle: Long, val status: Int) : HostOp()
    private class ConnectOp(val handle: Long) : HostOp() {
        var isReady = false
        var result: Long = HOST_PENDING
    }
    private class LeaseOp(val handle: Long, val port: Int) : HostOp()

    private val sockets = HashMap<Long, SockState>()
    private val leases = HashMap<Long, Int>()
    private val hostOps = HashMap<Long, HostOp>()
    private var nextHandle = FIRST_WS_HANDLE
    private var nextTcpPort = 49152
    private var totalQueuedBytes = 0

    // ---------------- 数据面 ----------------
    private class PendingOp(val kind: Int, val future: CompletableFuture<Any?>, val take: (Long) -> Any?)
    private val pendingOps = HashMap<Long, PendingOp>()

    // ---------------- host socket API（TCP 套接字宿主实现） ----------------
    private val ioExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "mcel-et-io").apply { isDaemon = true }
    }
    private class TcpSock(val handle: Long, val socket: java.net.Socket) {
        val readQueue = ArrayDeque<ReadReq>()
        val writeQueue = ArrayDeque<WriteReq>()
        @Volatile var closed = false
        @Volatile var eof = false
        var readerStarted = false
        var writerStarted = false
    }
    private class ReadReq(val handle: Long, val operation: Long, val capacity: Int) {
        @Volatile var done = false
        @Volatile var cancelled = false
        var data: ByteArray? = null
        var error = 0
    }
    private class WriteReq(val handle: Long, val operation: Long, val data: ByteArray) {
        @Volatile var done = false
        @Volatile var cancelled = false
        var status = 0
    }
    private class ConnectReq(val operation: Long) {
        @Volatile var done = false
        @Volatile var cancelled = false
        var status = 0
        var handle = 0L
        var local: ByteArray? = null
        var peer: ByteArray? = null
    }
    private class BindReq(val operation: Long) {
        @Volatile var done = false
        var status = 0
        var handle = 0L
        var local: ByteArray? = null
    }
    private class AcceptReq(val listener: Long, val operation: Long) {
        @Volatile var done = false
        @Volatile var cancelled = false
        var status = 0
        var handleOut = 0L
        var local: ByteArray? = null
        var peer: ByteArray? = null
    }
    private class LocalAddrReq(val operation: Long) {
        @Volatile var done = false
        var status = 0
        var addr: ByteArray? = null
    }
    private class TcpListenSock(val handle: Long, val server: java.net.ServerSocket) {
        val acceptQueue = ArrayDeque<AcceptReq>()
        @Volatile var closed = false
        var acceptStarted = false
    }
    private val tcpSockets = HashMap<Long, TcpSock>()
    private val tcpListeners = HashMap<Long, TcpListenSock>()
    private val socketOps = HashMap<Long, Any>()

    // ---------------- WASI 时钟 ----------------
    private var nowNanos: Long = System.currentTimeMillis() * NANOS_PER_MILLI
    private var pollWaiting = false
    private var pollInterrupt = false

    // ---------------- WebSocket ----------------
    private val wsExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "mcel-et-ws").apply { isDaemon = true }
    }
    private val sendExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mcel-et-ws-send").apply { isDaemon = true }
    }
    // EasyTier 官方 WebSocket 连接器跳过证书校验（见 easytier/src/tunnel/websocket.rs SkipServerVerification），
    // 这里保持一致，否则使用自签证书的 CDN/网关节点无法连接。
    private val httpClient: HttpClient = run {
        val trustManager = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val sslContext = javax.net.ssl.SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<javax.net.ssl.TrustManager>(trustManager), random)
        HttpClient.newBuilder().executor(wsExecutor).sslContext(sslContext).build()
    }
    private val random = SecureRandom()

    // =====================================================================================
    // 公共 API（任意线程可调用）
    // =====================================================================================

    val isRunning: Boolean get() = ready && !closed

    fun <T> submit(timeoutMs: Long, block: () -> T): T {
        if (Thread.currentThread() === thread) {
            @Suppress("UNCHECKED_CAST")
            return block() as T
        }
        val future = CompletableFuture<Any?>()
        // 注意：timeoutMs 很大时（如 Long.MAX_VALUE/4）nano 换算会溢出成负数，这里饱和处理为“不限时”
        val unlimited = timeoutMs <= 0L || timeoutMs > 86_400_000L * 3650L
        val deadline = if (unlimited) Long.MAX_VALUE else System.nanoTime() + timeoutMs * NANOS_PER_MILLI
        lock.withLock {
            if (closed) throw EtException("EasyTier 引擎已停止")
            if (lastError != null) throw EtException("EasyTier 引擎异常: ${lastError!!.message}")
            commands.add(EngineCommand(deadline, { block() as Any? }, future))
            if (pollWaiting) pollInterrupt = true
            cond.signalAll()
        }
        return try {
            @Suppress("UNCHECKED_CAST")
            if (unlimited) future.get() as T else future.get(timeoutMs + 30_000L, TimeUnit.MILLISECONDS) as T
        } catch (e: java.util.concurrent.ExecutionException) {
            val cause = e.cause
            throw if (cause is RuntimeException) cause else EtException(cause?.message ?: "engine error")
        }
    }

    /** 连接目标虚拟 IPv4:port；timeoutMs<=0 表示不限时 */
    fun connectTcp(ipv4: String, port: Int, timeoutMs: Long = 0L): EtStream {
        val address = encodeIpv4SocketAddress(ipv4, port)
        return runDataPlaneOp(1, timeoutMs, { opPtr ->
            val addressPtr = copyIntoGuest(address)
            try {
                call("easytier_data_plane_tcp_connect_submit", instanceHandle, addressPtr.toLong(), timeoutValue(timeoutMs), opPtr.toLong()).toInt()
            } finally {
                free(addressPtr)
            }
        }) { operation ->
            val pointer = alloc(STREAM_RESULT_LENGTH)
            try {
                requireSuccess(call("easytier_data_plane_tcp_connect_result_take", instanceHandle, operation, pointer.toLong()), "TCP connect result")
                streamFromResult(readGuest(pointer, STREAM_RESULT_LENGTH))
            } finally {
                free(pointer)
            }
        }
    }

    /** 监听虚拟端口；0 表示由 guest 分配端口 */
    fun bindTcp(localPort: Int, timeoutMs: Long = 0L): EtListener {
        if (localPort < 0 || localPort > 65535) throw EtException("TCP local port must be between 0 and 65535")
        return runDataPlaneOp(2, timeoutMs, { opPtr ->
            call("easytier_data_plane_tcp_bind_submit", instanceHandle, localPort.toLong(), timeoutValue(timeoutMs), opPtr.toLong()).toInt()
        }) { operation ->
            val pointer = alloc(LISTENER_RESULT_LENGTH)
            try {
                requireSuccess(call("easytier_data_plane_tcp_bind_result_take", instanceHandle, operation, pointer.toLong()), "TCP bind result")
                val result = readGuest(pointer, LISTENER_RESULT_LENGTH)
                val resource = readU64BE(result, 0)
                val addr = decodeIpv4SocketAddress(result, 8)
                EtListener(this, resource, addr.second)
            } finally {
                free(pointer)
            }
        }
    }

    internal fun acceptTcp(listenerResource: Long, timeoutMs: Long): EtStream =
        runDataPlaneOp(3, timeoutMs, { opPtr ->
            call("easytier_data_plane_tcp_accept_submit", instanceHandle, listenerResource, timeoutValue(timeoutMs), opPtr.toLong()).toInt()
        }) { operation ->
            val pointer = alloc(STREAM_RESULT_LENGTH)
            try {
                requireSuccess(call("easytier_data_plane_tcp_accept_result_take", instanceHandle, operation, pointer.toLong()), "TCP accept result")
                streamFromResult(readGuest(pointer, STREAM_RESULT_LENGTH))
            } finally {
                free(pointer)
            }
        }

    internal fun readTcp(resource: Long, maxLength: Int, timeoutMs: Long): EtRead {
        if (maxLength <= 0) throw EtException("TCP read length must be a positive integer")
        return runDataPlaneOp(4, timeoutMs, { opPtr ->
            call("easytier_data_plane_tcp_read_submit", instanceHandle, resource, maxLength.toLong(), opPtr.toLong()).toInt()
        }) { operation ->
            val resultLength = call("easytier_data_plane_result_size", instanceHandle, operation).toInt()
            requireSuccess(resultLength.toLong(), "TCP read result size")
            val dataPointer = if (resultLength == 0) 0 else alloc(resultLength)
            val metadataPointer = alloc(1)
            try {
                val readLength = call("easytier_data_plane_tcp_read_result_take", instanceHandle, operation, dataPointer.toLong(), resultLength.toLong(), metadataPointer.toLong()).toInt()
                requireSuccess(readLength.toLong(), "TCP read result")
                val data = if (readLength == 0) ByteArray(0) else readGuest(dataPointer, readLength)
                val eof = readGuest(metadataPointer, 1)[0].toInt() == 1
                EtRead(data, eof)
            } finally {
                if (dataPointer != 0) free(dataPointer)
                free(metadataPointer)
            }
        }
    }

    internal fun writeTcp(resource: Long, data: ByteArray, timeoutMs: Long): Int =
        runDataPlaneOp(5, timeoutMs, { opPtr ->
            val dataPointer = if (data.isEmpty()) 0 else copyIntoGuest(data)
            try {
                call("easytier_data_plane_tcp_write_submit", instanceHandle, resource, dataPointer.toLong(), data.size.toLong(), opPtr.toLong()).toInt()
            } finally {
                if (dataPointer != 0) free(dataPointer)
            }
        }) { operation ->
            val written = call("easytier_data_plane_tcp_write_result_take", instanceHandle, operation).toInt()
            requireSuccess(written.toLong(), "TCP write result")
            written
        }

    internal fun shutdownTcpWrite(resource: Long, timeoutMs: Long) {
        runDataPlaneOp(9, timeoutMs, { opPtr ->
            call("easytier_data_plane_tcp_shutdown_write_submit", instanceHandle, resource, opPtr.toLong()).toInt()
        }) { operation ->
            requireSuccess(call("easytier_data_plane_tcp_shutdown_write_result_take", instanceHandle, operation), "TCP write shutdown result")
            Unit
        }
    }

    internal fun closeResource(resource: Long) {
        submit(15_000L) {
            if (!dataPlaneEnabled) return@submit
            val status = call("easytier_data_plane_resource_close", instanceHandle, resource)
            requireSuccess(status, "TCP close")
        }
    }

    /** 通过 guest management-rpc 调用管理方法（如 api.instance.PeerManageRpc.ListRoute） */
    fun rpc(fullMethodName: String, request: ByteArray, timeoutMs: Long = 5_000L): ByteArray =
        submit(timeoutMs + 15_000L) {
            if (!rpcEnabled) throw EtException("该 wasm 未启用 management-rpc")
            val encoded = EtProto.encodeDirectRpcRequest(fullMethodName, request, timeoutMs)
            val requestPtr = copyIntoGuest(encoded)
            val outPtr = alloc(8)
            var operation = 0L
            try {
                val status = call("easytier_rpc_request_submit", instanceHandle, requestPtr.toLong(), encoded.size.toLong(), outPtr.toLong()).toInt()
                requireSuccess(status.toLong(), "rpc submit")
                operation = readU64BE(readGuest(outPtr, 8), 0)
            } finally {
                free(requestPtr)
                free(outPtr)
            }
            val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MILLI
            var result: ByteArray? = null
            while (result == null) {
                val size = call("easytier_rpc_response_take", instanceHandle, operation, 0L, 0L).toInt()
                if (size != RPC_STATUS_PENDING) {
                    requireSuccess(size.toLong(), "rpc response size")
                    val buffer = alloc(maxOf(size, 1))
                    try {
                        val got = call("easytier_rpc_response_take", instanceHandle, operation, buffer.toLong(), size.toLong()).toInt()
                        if (got != RPC_STATUS_PENDING) {
                            requireSuccess(got.toLong(), "rpc response take")
                            result = readGuest(buffer, got)
                        }
                    } finally {
                        free(buffer)
                    }
                    if (result != null) break
                }
                pumpOnce()
                if (System.nanoTime() - deadline >= 0) throw EtException("RPC 超时: $fullMethodName")
                awaitWake(deadline)
            }
            result!!
        }

    /** 查询当前路由表（hostname -> 虚拟 IPv4） */
    fun listRoutes(timeoutMs: Long = 5_000L): List<EtProto.Route> {
        val request = EtProto.encodeListRouteRequest()
        val response = rpc("api.instance.PeerManageRpc.ListRoute", request, timeoutMs)
        return EtProto.decodeListRouteResponse(EtProto.decodeRpcResponse(response))
    }

    /** 引擎线程内部命令（关闭阶段用，绕过 submit 的 closed 检查） */
    private fun enqueueControl(timeoutMs: Long, block: () -> Unit) {
        val future = CompletableFuture<Any?>()
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MILLI
        lock.withLock {
            val t = thread
            if (t == null || !t.isAlive) return
            commands.add(EngineCommand(deadline, { block() as Any? }, future))
            if (pollWaiting) pollInterrupt = true
            cond.signalAll()
        }
        try {
            future.get(timeoutMs + 5_000L, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        }
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            enqueueControl(20_000L) { stopInstance() }
        } catch (_: Throwable) {
        }
        lock.withLock {
            exitLoop = true
            cond.signalAll()
        }
        try {
            thread?.join(4000L)
        } catch (_: InterruptedException) {
        }
        sendExecutor.shutdownNow()
        wsExecutor.shutdownNow()
        ioExecutor.shutdownNow()
        try {
            httpClient.close()
        } catch (_: Throwable) {
        }
    }

    private fun forceStop() {
        closed = true
        lock.withLock { exitLoop = true; cond.signalAll() }
        try {
            thread?.join(1500L)
        } catch (_: InterruptedException) {
        }
        sendExecutor.shutdownNow()
        wsExecutor.shutdownNow()
        ioExecutor.shutdownNow()
    }

    // =====================================================================================
    // 引擎线程
    // =====================================================================================

    private fun runLoop() {
        lock.lock()
        try {
            while (true) {
                val command = commands.poll()
                if (command != null) {
                    try {
                        if (command.deadlineNanos != Long.MAX_VALUE && System.nanoTime() - command.deadlineNanos >= 0) {
                            command.future.completeExceptionally(TimeoutException("engine command timeout"))
                        } else {
                            command.future.complete(command.action())
                        }
                    } catch (t: Throwable) {
                        command.future.completeExceptionally(t)
                    }
                    continue
                }
                if (exitLoop) break
                val now = System.nanoTime()
                val due = nextDeadlineAt != Long.MAX_VALUE && now - nextDeadlineAt >= 0
                if (ready && (wakePending || due)) {
                    wakePending = false
                    try {
                        pumpOnce()
                    } catch (t: Throwable) {
                        lastError = t
                    }
                    continue
                }
                try {
                    if (ready && nextDeadlineAt != Long.MAX_VALUE) {
                        val wait = nextDeadlineAt - now
                        if (wait > 0) cond.awaitNanos(wait)
                    } else {
                        cond.await()
                    }
                } catch (_: InterruptedException) {
                    break
                }
            }
        } finally {
            lock.unlock()
        }
    }

    private fun pumpOnce() {
        wakePending = false
        if (completionRequested) {
            completionRequested = false
            val status = call("easytier_instance_notify_completions", instanceHandle)
            if (status != 0L) throw EtException("completion notification ($status): ${instanceError()}")
        }
        driveUntilIdle()
        armNextDrive()
    }

    private fun driveUntilIdle() {
        for (turn in 0 until MAX_ZERO_DEADLINE_DRIVES) {
            val state = call("easytier_instance_drive", instanceHandle)
            if (state < 0) throw EtException("core drive ($state): ${instanceError()}")
            if (dataPlaneEnabled) drainCompletions()
            val deadline = call("easytier_instance_next_deadline_millis", instanceHandle)
            if (deadline != 0L) return
        }
    }

    private fun armNextDrive() {
        val deadline = call("easytier_instance_next_deadline_millis", instanceHandle)
        nextDeadlineAt = when {
            deadline == NO_DEADLINE -> Long.MAX_VALUE
            deadline <= 0L -> System.nanoTime()
            else -> System.nanoTime() + minOf(deadline, 2_147_483_647L) * NANOS_PER_MILLI
        }
    }

    /** 在引擎线程上等待：唤醒或下一个 guest 定时器到点即返回；超时返回 */
    private fun awaitWake(deadlineNanos: Long) {
        if (wakePending) return
        val now = System.nanoTime()
        var wait = if (deadlineNanos == Long.MAX_VALUE) Long.MAX_VALUE else deadlineNanos - now
        if (nextDeadlineAt != Long.MAX_VALUE) {
            val toNext = nextDeadlineAt - now
            wait = if (toNext <= 0L) 0L else minOf(wait, toNext)
        }
        try {
            if (wait == Long.MAX_VALUE) cond.await() else cond.awaitNanos(maxOf(wait, 1_000_000L))
        } catch (e: InterruptedException) {
            throw EtException("interrupted")
        }
    }

    /**
     * 提交一个 data-plane 操作并等待其完成。
     * 关键：提交动作在引擎线程上执行并立即返回（只登记 pendingOps），
     * 等待 future 在调用线程上进行，这样长时间挂起的操作（accept/read）不会阻塞引擎线程处理其它命令。
     */
    private fun <T> runDataPlaneOp(
        kind: Int,
        userTimeoutMs: Long,
        submitFn: (opPtr: Int) -> Int,
        takeFn: (Long) -> T
    ): T {
        if (!dataPlaneEnabled) throw EtException("该 EasyTier guest 不含 data plane")
        val future = CompletableFuture<Any?>()
        val operation = submit(15_000L) {
            val opPtr = alloc(8)
            try {
                val status = submitFn(opPtr)
                requireSuccess(status.toLong(), "data-plane operation submission")
                val op = readU64BE(readGuest(opPtr, 8), 0)
                pendingOps[op] = PendingOp(kind, future, { takeFn(it) })
                wakePending = true
                cond.signalAll()
                op
            } finally {
                free(opPtr)
            }
        }
        try {
            @Suppress("UNCHECKED_CAST")
            return if (userTimeoutMs <= 0L) future.get() as T else future.get(userTimeoutMs + 5_000L, TimeUnit.MILLISECONDS) as T
        } catch (e: TimeoutException) {
            try {
                submit(5_000L) { pendingOps.remove(operation) }
            } catch (_: Throwable) {
            }
            throw EtException("data-plane operation timed out")
        } catch (e: java.util.concurrent.ExecutionException) {
            val cause = e.cause
            throw if (cause is RuntimeException) cause else EtException(cause?.message ?: "data-plane error")
        }
    }

    private fun drainCompletions() {
        if (pendingOps.isEmpty()) return
        val pointer = alloc(COMPLETION_BATCH_SIZE * COMPLETION_RECORD_LENGTH)
        try {
            while (true) {
                val count = call(
                    "easytier_data_plane_completion_drain",
                    instanceHandle, pointer.toLong(), COMPLETION_BATCH_SIZE.toLong()
                ).toInt()
                requireSuccess(count.toLong(), "data-plane completion drain")
                if (count == 0) return
                val records = readGuest(pointer, count * COMPLETION_RECORD_LENGTH)
                for (index in 0 until count) {
                    val offset = index * COMPLETION_RECORD_LENGTH
                    val operation = readU64BE(records, offset)
                    val kind = readU16BE(records, offset + 8)
                    val status = readU16BE(records, offset + 10)
                    handleCompletion(operation, kind, status)
                }
                if (count < COMPLETION_BATCH_SIZE) return
            }
        } finally {
            free(pointer)
        }
    }

    private fun handleCompletion(operation: Long, kind: Int, status: Int) {
        val pending = pendingOps.remove(operation)
        if (pending == null) {
            try {
                call("easytier_data_plane_operation_free", instanceHandle, operation)
            } catch (_: Throwable) {
            }
            return
        }
        try {
            if (kind != pending.kind) throw EtException("data-plane operation $operation completed as kind $kind; expected ${pending.kind}")
            val result = pending.take(operation)
            if (status != 0) throw EtException("data-plane operation $operation failed with status $status")
            pending.future.complete(result)
        } catch (t: Throwable) {
            pending.future.completeExceptionally(t)
        }
    }

    // =====================================================================================
    // 初始化 / 停止
    // =====================================================================================

    private fun initialize() {
        val module = Parser.parse(WASM_BYTES)
        val functions = buildImports(module)
        val importValues = ImportValues.builder().addFunction(*functions.toTypedArray()).build()
        val inst = Instance.builder(module).withImportValues(importValues).build()
        instance = inst
        mem = inst.memory()
        call("_start")
        val debugLevel = System.getProperty("mcel.et.debug")
        if (debugLevel != null && hasExport("easytier_logger_set_level")) {
            call("easytier_logger_set_level", (debugLevel.toIntOrNull() ?: 4).toLong())
        }
        val abiVersion = call("easytier_host_tunnel_abi_version")
        if (abiVersion != 1L) throw EtException("不支持的 host tunnel ABI $abiVersion")
        val createConfig = buildCreateConfig(configToml).toByteArray(Charsets.UTF_8)
        val configPointer = copyIntoGuest(createConfig)
        try {
            instanceHandle = call("easytier_instance_create", configPointer.toLong(), createConfig.size.toLong(), PACKET_SINK_HANDLE, EVENT_SINK_HANDLE)
        } finally {
            free(configPointer)
        }
        if (instanceHandle == 0L) throw EtException("core instance creation failed: ${instanceError()}")
        if (hasExport("easytier_data_plane_abi_version")) {
            val v = call("easytier_data_plane_abi_version")
            if (v != DATA_PLANE_ABI_VERSION) throw EtException("不支持的 data-plane ABI $v（需要 $DATA_PLANE_ABI_VERSION）")
            val caps = call("easytier_data_plane_capabilities")
            if (caps and DATA_PLANE_TCP_CAPABILITY == 0L) throw EtException("EasyTier guest 未提供 TCP data plane")
            dataPlaneEnabled = true
        }
        if (hasExport("easytier_rpc_request_submit")) {
            if (hasExport("easytier_rpc_abi_version")) {
                val v = call("easytier_rpc_abi_version")
                if (v == 2L) rpcEnabled = true
            }
        }
        val startStatus = call("easytier_instance_start", instanceHandle)
        if (startStatus != 0L) throw EtException("core start ($startStatus): ${instanceError()}")
        var lastState = 0L
        for (attempt in 0 until MAX_START_DRIVES) {
            lastState = call("easytier_instance_drive", instanceHandle)
            if (dataPlaneEnabled) drainCompletions()
            if (lastState == INSTANCE_RUNNING) {
                ready = true
                armNextDrive()
                return
            }
            if (lastState < 0) throw EtException("core drive ($lastState): ${instanceError()}")
            val deadline = call("easytier_instance_next_deadline_millis", instanceHandle)
            if (deadline in 1 until NO_DEADLINE) {
                val wait = minOf(deadline, 1000L)
                awaitMillis(wait)
            }
        }
        throw EtException("core did not reach running state: state=$lastState")
    }

    private fun awaitMillis(millis: Long) {
        try {
            cond.awaitNanos(millis * NANOS_PER_MILLI)
        } catch (_: InterruptedException) {
        }
    }

    private fun stopInstance() {
        var failure: Throwable? = null
        try {
            val stopStatus = call("easytier_instance_stop", instanceHandle)
            if (stopStatus != 0L) throw EtException("core stop ($stopStatus): ${instanceError()}")
            var lastState = 0L
            for (attempt in 0 until MAX_STOP_DRIVES) {
                if (completionRequested) {
                    completionRequested = false
                    val notifyStatus = call("easytier_instance_notify_completions", instanceHandle)
                    if (notifyStatus != 0L) throw EtException("completion notification ($notifyStatus): ${instanceError()}")
                }
                lastState = call("easytier_instance_drive", instanceHandle)
                if (lastState < 0) throw EtException("core drive ($lastState): ${instanceError()}")
                if (dataPlaneEnabled) drainCompletions()
                if (lastState == INSTANCE_STOPPED) break
                val deadline = call("easytier_instance_next_deadline_millis", instanceHandle)
                if (deadline in 1 until NO_DEADLINE) {
                    awaitMillis(minOf(deadline, 1000L))
                } else if (deadline == NO_DEADLINE) {
                    awaitMillis(1L)
                }
            }
            if (lastState != INSTANCE_STOPPED) throw EtException("core did not stop: state=$lastState")
        } catch (t: Throwable) {
            failure = t
        }
        try {
            if (instanceHandle != 0L) {
                val dropStatus = call("easytier_instance_drop", instanceHandle)
                if (dropStatus != 0L) throw EtException("core drop ($dropStatus): ${instanceError()}")
            }
        } catch (t: Throwable) {
            if (failure == null) failure = t
        } finally {
            instanceHandle = 0L
            ready = false
            releaseRuntimeResources()
        }
        if (failure != null) throw failure!!
    }

    private fun releaseRuntimeResources() {
        try {
            for (state in ArrayList(sockets.values)) releaseSocket(state.handle, state, 1000, "EasyTier runtime stopped")
            for (tcp in ArrayList(tcpSockets.values)) closeTcpSock(tcp)
            for (listener in ArrayList(tcpListeners.values)) {
                listener.closed = true
                try { listener.server.close() } catch (_: Throwable) {}
            }
            tcpSockets.clear()
            tcpListeners.clear()
            socketOps.clear()
            sockets.clear()
            leases.clear()
            hostOps.clear()
            totalQueuedBytes = 0
            // 让所有还在等待的 data-plane 调用立刻失败返回，避免桥接线程永久阻塞
            for (pending in ArrayList(pendingOps.values)) {
                pending.future.completeExceptionally(EtException("EasyTier 引擎已停止"))
            }
            pendingOps.clear()
        } catch (_: Throwable) {
        }
        nextDeadlineAt = Long.MAX_VALUE
        completionRequested = false
        wakePending = false
    }

    // =====================================================================================
    // guest 导出调用 & 错误信息
    // =====================================================================================

    private fun exportFunction(name: String): ExportFunction? {
        if (exportCache.containsKey(name)) return exportCache[name]
        val inst = instance ?: return null
        val fn: ExportFunction? = try {
            inst.export(name)
        } catch (_: Throwable) {
            null
        }
        exportCache[name] = fn
        return fn
    }

    private fun hasExport(name: String): Boolean = exportFunction(name) != null

    private fun call(name: String, vararg args: Long): Long {
        val fn = exportFunction(name) ?: throw EtException("guest export $name is unavailable")
        val result: LongArray? = fn.apply(*args)
        return if (result == null || result.isEmpty()) 0L else result[0]
    }

    private fun instanceError(): String {
        return try {
            val length = call("easytier_instance_error_len", instanceHandle).toInt()
            if (length <= 0) return "failed"
            val pointer = alloc(length)
            try {
                val copied = call("easytier_instance_error_copy", instanceHandle, pointer.toLong(), length.toLong()).toInt()
                if (copied < 0) return "error copy returned $copied"
                String(readGuest(pointer, copied), Charsets.UTF_8)
            } finally {
                free(pointer)
            }
        } catch (t: Throwable) {
            "failed (${t.message})"
        }
    }

    private fun requireSuccess(status: Long, context: String) {
        if (status < 0) throw EtException("$context ($status): ${instanceError()}")
    }

    private fun alloc(length: Int): Int {
        val pointer = call("easytier_buffer_alloc", length.toLong()).toInt()
        if (pointer == 0) throw EtException("guest buffer allocation failed")
        return pointer
    }

    private fun free(pointer: Int) {
        if (pointer != 0) call("easytier_buffer_free", pointer.toLong())
    }

    private fun copyIntoGuest(bytes: ByteArray): Int {
        val pointer = alloc(bytes.size)
        mem.write(pointer, bytes)
        return pointer
    }

    private fun readGuest(pointer: Int, length: Int): ByteArray = mem.readBytes(pointer, length)

    private fun buildCreateConfig(toml: String): String {
        val gson = Gson()
        val root = JsonObject()
        root.addProperty("version", 14)
        root.addProperty("config", toml)
        val env = JsonObject()
        env.add("public_ipv4", null)
        env.add("interface_ipv4s", JsonArray())
        env.add("public_ipv6", null)
        env.add("interface_ipv6s", JsonArray())
        env.add("mapped_listeners", JsonArray())
        env.add("local_ips", JsonArray())
        env.add("protected_tcp_ports", JsonArray())
        env.add("preferred_ipv6_sources", JsonArray())
        root.add("environment", env)
        return gson.toJson(root)
    }

    // =====================================================================================
    // WASI preview1 导入
    // =====================================================================================

    private fun syncWallClock() {
        val wall = System.currentTimeMillis() * NANOS_PER_MILLI
        if (wall > nowNanos) nowNanos = wall
    }

    private fun wasiClockTimeGet(clockId: Int, resultPointer: Int): Int {
        if (clockId < 0 || clockId > 3) return WASI_EINVAL
        syncWallClock()
        mem.writeLong(resultPointer, nowNanos)
        return WASI_SUCCESS
    }

    private fun wasiPollOneoff(subscriptionsPointer: Int, eventsPointer: Int, subscriptionCount: Int, resultCountPointer: Int): Int {
        if (subscriptionCount <= 0) return WASI_EINVAL
        try {
            syncWallClock()
            var selectedUserdata = 0L
            var selectedDeadline = 0L
            var selectedWait = Long.MAX_VALUE
            var found = false
            val count = minOf(subscriptionCount, 4096)
            for (index in 0 until count) {
                val offset = subscriptionsPointer + index * 48
                val type = mem.read(offset + 8).toInt() and 0xFF
                if (type != 0) continue
                val userdata = mem.readLong(offset)
                val timeout = mem.readLong(offset + 24)
                val flags = mem.readShort(offset + 40).toInt() and 0xFFFF
                val deadline = if (flags and 1 == 0) nowNanos + timeout else timeout
                val wait = if (deadline > nowNanos) deadline - nowNanos else 0L
                if (!found || wait < selectedWait) {
                    found = true
                    selectedWait = wait
                    selectedDeadline = deadline
                    selectedUserdata = userdata
                }
            }
            if (!found) return WASI_ENOSYS
            val bounded = minOf(selectedWait, MAX_TIMER_MILLIS * NANOS_PER_MILLI)
            var remaining = bounded
            var interrupted = false
            pollWaiting = true
            try {
                while (remaining > 0L) {
                    if (pollInterrupt) {
                        pollInterrupt = false
                        interrupted = true
                        break
                    }
                    try {
                        remaining = cond.awaitNanos(remaining)
                    } catch (_: InterruptedException) {
                        interrupted = true
                        break
                    }
                }
                if (pollInterrupt) {
                    pollInterrupt = false
                    interrupted = true
                }
            } finally {
                pollWaiting = false
            }
            if (!interrupted) {
                nowNanos = selectedDeadline
            }
            syncWallClock()
            // event: userdata(u64) error(u16) type(u8) ... 共 32 字节
            for (i in 0 until 32) mem.writeByte(eventsPointer + i, 0)
            mem.writeLong(eventsPointer, selectedUserdata)
            mem.writeShort(eventsPointer + 8, 0)
            mem.writeByte(eventsPointer + 10, 0)
            mem.writeI32(resultCountPointer, 1)
            return WASI_SUCCESS
        } catch (t: Throwable) {
            return WASI_EINVAL
        }
    }

    private fun wasiFdWrite(descriptor: Int, iovecsPointer: Int, iovecCount: Int, writtenPointer: Int): Int {
        try {
            var total = 0
            val out = ByteArrayOutputStream()
            for (index in 0 until iovecCount) {
                val offset = iovecsPointer + index * 8
                val pointer = mem.readInt(offset)
                val length = mem.readInt(offset + 4)
                if (length <= 0) continue
                val bytes = mem.readBytes(pointer, length)
                out.write(bytes)
                total += length
            }
            mem.writeI32(writtenPointer, total)
            if ((descriptor == 1 || descriptor == 2) && total > 0) {
                val text = String(out.toByteArray(), Charsets.UTF_8).trimEnd()
                if (text.isNotEmpty()) {
                    if (descriptor == 2) System.err.println("[EasyTier] $text") else println("[EasyTier] $text")
                }
            }
            return WASI_SUCCESS
        } catch (t: Throwable) {
            return WASI_EINVAL
        }
    }

    private fun wasiRandomGet(pointer: Int, length: Int): Int {
        val bytes = ByteArray(length)
        random.nextBytes(bytes)
        mem.write(pointer, bytes)
        return WASI_SUCCESS
    }

    private fun wasiEnvironSizesGet(countPointer: Int, sizePointer: Int): Int {
        mem.writeI32(countPointer, 0)
        mem.writeI32(sizePointer, 0)
        return WASI_SUCCESS
    }

    // =====================================================================================
    // easytier_host 导入（WebSocket 隧道宿主）
    // =====================================================================================

    private fun buildImports(module: com.dylibso.chicory.wasm.WasmModule): List<HostFunction> {
        val wasi = HashMap<String, (LongArray) -> LongArray>()
        wasi["random_get"] = { a -> longArrayOf(wasiRandomGet(a[0].toInt(), a[1].toInt()).toLong()) }
        wasi["clock_time_get"] = { a -> longArrayOf(wasiClockTimeGet(a[0].toInt(), a[2].toInt()).toLong()) }
        wasi["environ_get"] = { longArrayOf(0L) }
        wasi["environ_sizes_get"] = { a -> longArrayOf(wasiEnvironSizesGet(a[0].toInt(), a[1].toInt()).toLong()) }
        wasi["fd_write"] = { a -> longArrayOf(wasiFdWrite(a[0].toInt(), a[1].toInt(), a[2].toInt(), a[3].toInt()).toLong()) }
        wasi["poll_oneoff"] = { a -> longArrayOf(wasiPollOneoff(a[0].toInt(), a[1].toInt(), a[2].toInt(), a[3].toInt()).toLong()) }
        wasi["proc_exit"] = { a -> throw EtException("WASI process exited with status ${a[0]}") }
        wasi["sched_yield"] = { longArrayOf(0L) }

        val host = HashMap<String, (LongArray) -> LongArray>()
        host["emit_event"] = { a -> longArrayOf(emitEvent(a)) }
        host["start_tunnel_receive"] = { a -> longArrayOf(startReceive(a[0], a[1], a[2].toInt())) }
        host["take_tunnel_receive"] = { a -> longArrayOf(takeReceive(a[0], a[1].toInt(), a[2].toInt())) }
        host["start_tunnel_send"] = { a -> longArrayOf(startSend(a[0], a[1], a[2].toInt(), a[3].toInt())) }
        host["take_tunnel_send"] = { a -> longArrayOf(takeSend(a[0])) }
        host["start_tunnel_connect"] = { a -> longArrayOf(startConnect(a[0], a[1].toInt(), a[2].toInt())) }
        host["take_tunnel_connect"] = { a -> longArrayOf(takeConnect(a[0])) }
        host["cancel_operation"] = { a -> longArrayOf(cancelOperation(a[0])) }
        host["close"] = { a -> longArrayOf(closeHandle(a[0])) }
        host["try_packet_write"] = { a -> longArrayOf(if (a[0] == PACKET_SINK_HANDLE) 0L else HOST_INVALID) }
        host["take_environment_update"] = { longArrayOf(0L) }
        host["start_read"] = { a -> longArrayOf(startRead(a[0], a[1], a[2].toInt())) }
        host["take_read"] = { a -> longArrayOf(takeRead(a[0], a[1].toInt(), a[2].toInt())) }
        host["start_write"] = { a -> longArrayOf(startWrite(a[0], a[1], a[2].toInt(), a[3].toInt())) }
        host["take_write"] = { a -> longArrayOf(takeWrite(a[0])) }
        host["start_tcp_connect"] = { a -> longArrayOf(startTcpConnect(a[0], a[1].toInt(), a[2].toInt())) }
        host["take_tcp_connect"] = { a -> longArrayOf(takeTcpConnect(a[0], a[1].toInt(), a[2].toInt())) }
        host["start_tcp_bind"] = { a -> longArrayOf(startTcpBind(a[0], a[1].toInt(), a[2].toInt())) }
        host["take_tcp_bind"] = { a -> longArrayOf(takeTcpBind(a[0], a[1].toInt(), a[2].toInt())) }
        host["start_tcp_accept"] = { a -> longArrayOf(startTcpAccept(a[0], a[1])) }
        host["take_tcp_accept"] = { a -> longArrayOf(takeTcpAccept(a[0], a[1].toInt(), a[2].toInt())) }
        host["start_local_addr_for_remote"] = { a -> longArrayOf(startLocalAddrForRemote(a[0], a[1].toInt(), a[2].toInt(), a[3].toInt(), a[4].toInt())) }
        host["take_local_addr_for_remote"] = { a -> longArrayOf(takeLocalAddrForRemote(a[0], a[1].toInt(), a[2].toInt())) }
        for (name in listOf(
            "start_packet_write_ready", "take_packet_write_ready",
            "start_udp_recv", "take_udp_recv", "try_udp_send", "start_udp_send_ready", "take_udp_send_ready",
            "start_udp_bind", "take_udp_bind",
            "start_dns_resolve", "take_dns_resolve", "start_dns_txt", "take_dns_txt", "start_dns_srv", "take_dns_srv"
        )) {
            val fnName = name
            host[fnName] = { a ->
                System.err.println("[EtEngine] unimplemented host fn $fnName args=${a.toList()}")
                longArrayOf(HOST_UNSUPPORTED)
            }
        }

        val imports = module.importSection()
        val types = module.typeSection()
        val out = ArrayList<HostFunction>()
        for (i in 0 until imports.importCount()) {
            val imp = imports.getImport(i)
            if (imp !is com.dylibso.chicory.wasm.types.FunctionImport) continue
            val moduleName = imp.module()
            val name = imp.name()
            val handler = when (moduleName) {
                "wasi_snapshot_preview1" -> wasi[name]
                "easytier_host" -> host[name]
                else -> null
            } ?: throw EtException("未实现的 wasm 导入: $moduleName.$name")
            val ft = types.getType(imp.typeIndex())
            out.add(HostFunction(moduleName, name, ft, object : WasmFunctionHandle {
                override fun apply(inst: Instance, vararg args: Long): LongArray = handler(args)
            }))
        }
        return out
    }

    private fun emitEvent(args: LongArray): Long {
        if (args[0] != EVENT_SINK_HANDLE) return HOST_INVALID
        return try {
            val kind = String(mem.readBytes(args[1].toInt(), args[2].toInt()), Charsets.UTF_8)
            val message = String(mem.readBytes(args[3].toInt(), args[4].toInt()), Charsets.UTF_8)
            eventSink.accept(kind, message)
            0L
        } catch (t: Throwable) {
            0L
        }
    }

    private fun wakeGuest() {
        completionRequested = true
        if (pollWaiting) pollInterrupt = true
        wakePending = true
        cond.signalAll()
    }

    private fun canAccept(): Boolean = sockets.size < MAX_CONNECTIONS

    private fun allocateHandle(): Long {
        while (sockets.containsKey(nextHandle) || leases.containsKey(nextHandle) || tcpSockets.containsKey(nextHandle) || tcpListeners.containsKey(nextHandle)) {
            nextHandle += 1
            if (nextHandle == 0L) nextHandle = FIRST_WS_HANDLE
        }
        val handle = nextHandle
        nextHandle += 1
        return handle
    }

    private fun startConnect(operation: Long, urlPointer: Int, urlLength: Int): Long {
        if (urlLength <= 0 || urlLength > MAX_URL_BYTES || hostOps.containsKey(operation) || !canAccept()) {
            return HOST_INVALID
        }
        val url: String
        val uri: URI
        try {
            url = String(mem.readBytes(urlPointer, urlLength), Charsets.UTF_8)
            uri = URI(url)
            val scheme = uri.scheme?.lowercase()
            if (scheme != "ws" && scheme != "wss") return HOST_INVALID
        } catch (t: Throwable) {
            return HOST_INVALID
        }
        val handle = allocateHandle()
        val state = SockState(handle)
        state.connectOp = operation
        sockets[handle] = state
        hostOps[operation] = ConnectOp(handle)
        val listener = WsListener(handle)
        try {
            httpClient.newWebSocketBuilder().buildAsync(uri, listener).whenComplete { ws, error ->
                lock.withLock {
                    if (error != null) {
                        System.err.println("[EtEngine] WebSocket connect to $url failed: $error")
                        failConnect(operation, handle, HOST_TUNNEL_CLOSED)
                    } else {
                        state.ws = ws
                        completeConnect(operation, handle)
                    }
                }
            }
        } catch (t: Throwable) {
            failConnect(operation, handle, HOST_TUNNEL_CLOSED)
            return HOST_INVALID
        }
        return 0L
    }

    private fun completeConnect(operation: Long, handle: Long) {
        val pending = hostOps[operation]
        if (pending !is ConnectOp || pending.handle != handle || pending.isReady) return
        pending.isReady = true
        pending.result = handle
        wakeGuest()
    }

    private fun failConnect(operation: Long, handle: Long, status: Long): Boolean {
        val pending = hostOps[operation]
        if (pending !is ConnectOp || pending.handle != handle) return false
        val state = sockets[handle]
        if (state != null) {
            sockets.remove(handle)
            totalQueuedBytes -= state.queuedBytes
            closeSocketQuietly(state.ws, 1011, "WebSocket connect failed")
        }
        if (pending.isReady) return false
        pending.isReady = true
        pending.result = status
        wakeGuest()
        return true
    }

    private fun takeConnect(operation: Long): Long {
        val pending = hostOps[operation]
        if (pending !is ConnectOp) return HOST_INVALID
        if (!pending.isReady) return HOST_PENDING
        hostOps.remove(operation)
        if (pending.result > 0) sockets[pending.handle]?.guestOwned = true
        return pending.result
    }

    private fun startReceive(handle: Long, operation: Long, capacity: Int): Long {
        if (capacity < 0 || capacity > MAX_MESSAGE_BYTES || hostOps.containsKey(operation)) return HOST_INVALID
        val state = sockets[handle] ?: return HOST_INVALID
        if (state.pendingReceive != null) return HOST_INVALID
        val queued = if (state.incoming.isEmpty()) null else state.incoming.removeFirst()
        if (queued != null) {
            val op = ReceiveOp(handle, capacity)
            op.isReady = true
            op.message = queued
            hostOps[operation] = op
            return 0L
        }
        if (state.remoteClosed) {
            val op = ReceiveOp(handle, capacity)
            op.isReady = true
            op.message = Incoming(null, HOST_TUNNEL_CLOSED.toInt())
            hostOps[operation] = op
            return 0L
        }
        state.pendingReceive = operation
        hostOps[operation] = ReceiveOp(handle, capacity)
        return 0L
    }

    private fun takeReceive(operation: Long, destination: Int, capacity: Int): Long {
        val pending = hostOps[operation]
        if (pending !is ReceiveOp) return HOST_INVALID
        if (!pending.isReady) return HOST_PENDING
        val message = pending.message ?: return HOST_INVALID
        val error = message.error
        if (message.bytes == null) {
            hostOps.remove(operation)
            return error.toLong()
        }
        val bytes = message.bytes
        if (bytes.size > pending.capacity) {
            hostOps.remove(operation)
            removeQueuedBytes(pending.handle, message)
            return HOST_INVALID
        }
        if (destination == 0 && capacity == 0) return bytes.size.toLong()
        hostOps.remove(operation)
        removeQueuedBytes(pending.handle, message)
        if (bytes.size > capacity) return HOST_INVALID
        mem.write(destination, bytes)
        return bytes.size.toLong()
    }

    private fun startSend(handle: Long, operation: Long, source: Int, length: Int): Long {
        if (length < 0 || length > MAX_MESSAGE_BYTES || hostOps.containsKey(operation)) return HOST_INVALID
        val state = sockets[handle] ?: return HOST_INVALID
        if (state.remoteClosed) return HOST_TUNNEL_CLOSED
        val message = mem.readBytes(source, length)
        val ws = state.ws
        val status: Long = if (ws == null || ws.isOutputClosed) {
            HOST_TUNNEL_CLOSED
        } else {
            try {
                sendExecutor.submit {
                    try {
                        ws.sendBinary(ByteBuffer.wrap(message), true).get(10, TimeUnit.SECONDS)
                    } catch (t: Throwable) {
                        lock.withLock { remoteError(handle) }
                    }
                }
                0L
            } catch (t: Throwable) {
                HOST_TUNNEL_CLOSED
            }
        }
        hostOps[operation] = SendOp(handle, status.toInt())
        return 0L
    }

    private fun takeSend(operation: Long): Long {
        val pending = hostOps[operation]
        if (pending !is SendOp) return HOST_INVALID
        hostOps.remove(operation)
        return pending.status.toLong()
    }

    private fun cancelOperation(operation: Long): Long {
        val pending = hostOps[operation]
        if (pending is ConnectOp) {
            val state = sockets[pending.handle]
            if (state != null) releaseSocket(pending.handle, state, 1000, "WebSocket connect cancelled")
        } else if (pending is ReceiveOp) {
            val state = sockets[pending.handle]
            if (!pending.isReady) {
                if (state != null && state.pendingReceive == operation) state.pendingReceive = null
            } else if (state != null && pending.message != null) {
                removeQueuedBytes(pending.handle, pending.message!!)
            }
        } else if (pending is LeaseOp) {
            leases.remove(pending.handle)
        }
        if (hostOps.containsKey(operation)) {
            hostOps.remove(operation)
            return 0L
        }
        val socketOp = socketOps.remove(operation)
        when (socketOp) {
            is ConnectReq -> { socketOp.cancelled = true }
            is ReadReq -> { socketOp.cancelled = true }
            is WriteReq -> { socketOp.cancelled = true }
            is AcceptReq -> { socketOp.cancelled = true }
            is BindReq -> {
                if (socketOp.handle != 0L && !tcpListeners.containsKey(socketOp.handle)) leases.remove(socketOp.handle)
            }
            else -> {}
        }
        return 0L
    }

    private fun closeHandle(handle: Long): Long {
        if (handle == PACKET_SINK_HANDLE) return 0L
        if (leases.remove(handle) != null) return 0L
        val tcp = tcpSockets.remove(handle)
        if (tcp != null) {
            closeTcpSock(tcp)
            return 0L
        }
        val listener = tcpListeners.remove(handle)
        if (listener != null) {
            listener.closed = true
            try {
                listener.server.close()
            } catch (_: Throwable) {
            }
            cond.signalAll()
            return 0L
        }
        val state = sockets[handle] ?: return 0L
        releaseSocket(handle, state, 1000, "EasyTier tunnel closed")
        return 0L
    }

    private fun enqueue(handle: Long, state: SockState, message: Incoming, byteLength: Int) {
        val pendingOp = state.pendingReceive
        if (pendingOp != null) {
            if (!canQueueBytes(state, byteLength)) {
                terminateWithError(handle, state, 1009, "receive queue limit")
                return
            }
            addQueuedBytes(state, byteLength)
            completeReceive(pendingOp, message)
            return
        }
        if (state.incoming.size >= MAX_QUEUED_MESSAGES || !canQueueBytes(state, byteLength)) {
            terminateWithError(handle, state, 1009, "receive queue limit")
            return
        }
        state.incoming.addLast(message)
        addQueuedBytes(state, byteLength)
    }

    private fun completeReceive(operation: Long, message: Incoming) {
        val pending = hostOps[operation]
        if (pending !is ReceiveOp || pending.isReady) return
        val state = sockets[pending.handle]
        if (state != null && state.pendingReceive == operation) state.pendingReceive = null
        pending.isReady = true
        pending.message = message
        wakeGuest()
    }

    private fun terminateWithError(handle: Long, state: SockState, closeCode: Int, reason: String) {
        state.remoteClosed = true
        val pendingOp = state.pendingReceive
        if (pendingOp != null) {
            completeReceive(pendingOp, Incoming(null, HOST_INVALID.toInt()))
        } else {
            state.incoming.addLast(Incoming(null, HOST_INVALID.toInt()))
        }
        closeSocketQuietly(state.ws, closeCode, reason)
        if (!state.guestOwned) releaseSocket(handle, state, closeCode, reason)
    }

    private fun releaseSocket(handle: Long, state: SockState, closeCode: Int, reason: String) {
        sockets.remove(handle)
        totalQueuedBytes -= state.queuedBytes
        val iterator = hostOps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val op = entry.value
            val opHandle = when (op) {
                is ReceiveOp -> op.handle
                is SendOp -> op.handle
                is ConnectOp -> op.handle
                is LeaseOp -> op.handle
            }
            if (opHandle == handle) iterator.remove()
        }
        closeSocketQuietly(state.ws, closeCode, reason)
    }

    private fun closeSocketQuietly(ws: WebSocket?, code: Int, reason: String) {
        if (ws == null) return
        try {
            if (!ws.isOutputClosed) ws.sendClose(code, reason.take(100))
            ws.abort()
        } catch (_: Throwable) {
        }
    }

    private fun removeQueuedBytes(handle: Long, message: Incoming) {
        val bytes = message.bytes ?: return
        val state = sockets[handle] ?: return
        state.queuedBytes -= bytes.size
        totalQueuedBytes -= bytes.size
    }

    private fun canQueueBytes(state: SockState, byteLength: Int): Boolean =
        state.queuedBytes + byteLength <= MAX_QUEUED_BYTES_PER_CONNECTION &&
            totalQueuedBytes + byteLength <= MAX_QUEUED_BYTES_PER_OBJECT

    private fun addQueuedBytes(state: SockState, byteLength: Int) {
        state.queuedBytes += byteLength
        totalQueuedBytes += byteLength
    }

    // =====================================================================================
    // host socket API：TCP connect / read / write / bind / accept / local_addr_for_remote
    // =====================================================================================

    private fun parseSocketAddress(bytes: ByteArray, offset: Int): java.net.InetSocketAddress? {
        val family = bytes[offset].toInt() and 0xFF
        val port = readU16BE(bytes, offset + 17)
        return when (family) {
            4 -> java.net.InetSocketAddress(java.net.InetAddress.getByAddress(bytes.copyOfRange(offset + 1, offset + 5)), port)
            6 -> java.net.InetSocketAddress(java.net.InetAddress.getByAddress(bytes.copyOfRange(offset + 1, offset + 17)), port)
            else -> null
        }
    }

    private fun encodeSocketAddress(address: java.net.SocketAddress?): ByteArray {
        val out = ByteArray(SOCKET_ADDRESS_LENGTH)
        if (address !is java.net.InetSocketAddress) return out
        val raw = address.address?.address ?: return out
        if (raw.size == 4) {
            out[0] = 4
            System.arraycopy(raw, 0, out, 1, 4)
        } else {
            out[0] = 6
            System.arraycopy(raw, 0, out, 1, 16)
        }
        writeU16BE(out, 17, address.port)
        return out
    }

    private fun startTcpConnect(operation: Long, optionsPointer: Int, optionsLength: Int): Long {
        if (optionsLength < 60 || socketOps.containsKey(operation) || hostOps.containsKey(operation)) return HOST_INVALID
        val options = try {
            mem.readBytes(optionsPointer, optionsLength)
        } catch (t: Throwable) {
            return HOST_INVALID
        }
        if (options[0].toInt() != 3) return HOST_UNSUPPORTED
        val remote = parseSocketAddress(options, 1) ?: return HOST_INVALID
        val local = parseSocketAddress(options, 28)
        val req = ConnectReq(operation)
        socketOps[operation] = req
        try {
            ioExecutor.submit {
                val socket = java.net.Socket()
                try {
                    socket.tcpNoDelay = true
                    if (local != null && local.address != null && !local.address.isAnyLocalAddress) socket.bind(local)
                    socket.connect(remote, 15_000)
                    lock.withLock {
                        if (req.cancelled) {
                            try { socket.close() } catch (_: Throwable) {}
                            socketOps.remove(operation, req)
                        } else {
                            val handle = allocateHandle()
                            tcpSockets[handle] = TcpSock(handle, socket)
                            req.handle = handle
                            req.local = encodeSocketAddress(socket.localSocketAddress)
                            req.peer = encodeSocketAddress(socket.remoteSocketAddress)
                            req.status = 0
                            req.done = true
                            wakeGuest()
                        }
                    }
                } catch (t: Throwable) {
                    try { socket.close() } catch (_: Throwable) {}
                    lock.withLock {
                        req.status = when (t) {
                            is java.net.ConnectException -> -6
                            is java.net.SocketTimeoutException -> -7
                            is java.net.NoRouteToHostException -> -6
                            else -> -3
                        }
                        req.done = true
                        wakeGuest()
                    }
                }
            }
        } catch (t: Throwable) {
            socketOps.remove(operation)
            return HOST_INVALID
        }
        return 0L
    }

    private fun takeTcpConnect(operation: Long, resultPointer: Int, resultLength: Int): Long {
        val req = socketOps[operation] as? ConnectReq ?: return HOST_INVALID
        if (!req.done) return HOST_PENDING
        socketOps.remove(operation)
        if (req.status != 0) return req.status.toLong()
        if (resultLength < STREAM_RESULT_LENGTH) return HOST_INVALID
        val out = ByteArray(STREAM_RESULT_LENGTH)
        writeU64BE(out, 0, req.handle)
        System.arraycopy(req.local ?: ByteArray(SOCKET_ADDRESS_LENGTH), 0, out, 8, SOCKET_ADDRESS_LENGTH)
        System.arraycopy(req.peer ?: ByteArray(SOCKET_ADDRESS_LENGTH), 0, out, 8 + SOCKET_ADDRESS_LENGTH, SOCKET_ADDRESS_LENGTH)
        mem.write(resultPointer, out)
        return 0L
    }

    private fun startRead(handle: Long, operation: Long, capacity: Int): Long {
        if (capacity <= 0 || capacity > 4 * 1024 * 1024 || socketOps.containsKey(operation) || hostOps.containsKey(operation)) return HOST_INVALID
        val sock = tcpSockets[handle] ?: return HOST_INVALID
        val req = ReadReq(handle, operation, capacity)
        socketOps[operation] = req
        if (sock.closed) {
            req.error = -9
            req.done = true
            return 0L
        }
        if (sock.eof) {
            req.data = ByteArray(0)
            req.done = true
            return 0L
        }
        sock.readQueue.addLast(req)
        ensureReaderStarted(sock)
        cond.signalAll()
        return 0L
    }

    private fun takeRead(operation: Long, destination: Int, capacity: Int): Long {
        val req = socketOps[operation] as? ReadReq ?: return HOST_INVALID
        if (!req.done) return HOST_PENDING
        socketOps.remove(operation)
        if (req.error != 0) return req.error.toLong()
        val data = req.data ?: ByteArray(0)
        if (data.size > capacity) return HOST_INVALID
        if (data.isNotEmpty()) mem.write(destination, data)
        return data.size.toLong()
    }

    private fun startWrite(handle: Long, operation: Long, source: Int, length: Int): Long {
        if (length < 0 || length > 4 * 1024 * 1024 || socketOps.containsKey(operation) || hostOps.containsKey(operation)) return HOST_INVALID
        val sock = tcpSockets[handle] ?: return HOST_INVALID
        val data = mem.readBytes(source, length)
        val req = WriteReq(handle, operation, data)
        socketOps[operation] = req
        if (sock.closed) {
            req.status = -9
            req.done = true
            return 0L
        }
        sock.writeQueue.addLast(req)
        ensureWriterStarted(sock)
        cond.signalAll()
        return 0L
    }

    private fun takeWrite(operation: Long): Long {
        val req = socketOps[operation] as? WriteReq ?: return HOST_INVALID
        if (!req.done) return HOST_PENDING
        socketOps.remove(operation)
        return req.status.toLong()
    }

    private fun ensureReaderStarted(sock: TcpSock) {
        if (sock.readerStarted) return
        sock.readerStarted = true
        ioExecutor.submit {
            try {
                val input = sock.socket.getInputStream()
                while (true) {
                    var req: ReadReq? = null
                    lock.withLock {
                        while (!sock.closed && sock.readQueue.isEmpty()) {
                            try { cond.await(500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { return@submit }
                        }
                        if (sock.closed) return@submit
                        while (sock.readQueue.isNotEmpty()) {
                            val candidate = sock.readQueue.removeFirst()
                            if (!candidate.cancelled) {
                                req = candidate
                                break
                            }
                        }
                    }
                    val r = req ?: continue
                    val buffer = ByteArray(r.capacity)
                    try {
                        val n = input.read(buffer, 0, r.capacity)
                        lock.withLock {
                            if (sock.eof) {
                                if (socketOps[r.operation] === r) { r.data = ByteArray(0); r.done = true; wakeGuest() }
                                return@withLock
                            }
                            if (n < 0) sock.eof = true
                            if (socketOps[r.operation] === r) {
                                r.data = if (n <= 0) ByteArray(0) else if (n == buffer.size) buffer else buffer.copyOf(n)
                                r.done = true
                                wakeGuest()
                            }
                        }
                    } catch (t: Throwable) {
                        lock.withLock {
                            if (socketOps[r.operation] === r) {
                                r.error = -8
                                r.done = true
                                wakeGuest()
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun ensureWriterStarted(sock: TcpSock) {
        if (sock.writerStarted) return
        sock.writerStarted = true
        ioExecutor.submit {
            try {
                val output = sock.socket.getOutputStream()
                while (true) {
                    var req: WriteReq? = null
                    lock.withLock {
                        while (!sock.closed && sock.writeQueue.isEmpty()) {
                            try { cond.await(500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { return@submit }
                        }
                        if (sock.closed) return@submit
                        while (sock.writeQueue.isNotEmpty()) {
                            val candidate = sock.writeQueue.removeFirst()
                            if (!candidate.cancelled) {
                                req = candidate
                                break
                            }
                        }
                    }
                    val r = req ?: continue
                    try {
                        output.write(r.data)
                        output.flush()
                        lock.withLock {
                            if (socketOps[r.operation] === r) { r.status = 0; r.done = true; wakeGuest() }
                        }
                    } catch (t: Throwable) {
                        lock.withLock {
                            if (socketOps[r.operation] === r) { r.status = -8; r.done = true; wakeGuest() }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun closeTcpSock(sock: TcpSock) {
        sock.closed = true
        try { sock.socket.close() } catch (_: Throwable) {}
        val iterator = socketOps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            when (val op = entry.value) {
                is ReadReq -> if (op.handle == sock.handle && !op.done) { op.error = -9; op.done = true }
                is WriteReq -> if (op.handle == sock.handle && !op.done) { op.status = -9; op.done = true }
                else -> {}
            }
        }
        wakeGuest()
    }

    private fun startTcpBind(operation: Long, optionsPointer: Int, optionsLength: Int): Long {
        if (hostOps.containsKey(operation) || socketOps.containsKey(operation) || optionsLength < 49) return HOST_INVALID
        val options = try {
            mem.readBytes(optionsPointer, optionsLength)
        } catch (t: Throwable) {
            return HOST_INVALID
        }
        if (options[0].toInt() != 3) return HOST_UNSUPPORTED
        val netnsLength = readU32BE(options, 35)
        if (netnsLength < 0) return HOST_INVALID
        val purposeOffset = 42 + netnsLength
        if (purposeOffset >= options.size) return HOST_INVALID
        val purpose = options[purposeOffset].toInt() and 0xFF
        val req = BindReq(operation)
        if (purpose == 6) {
            // PortLease：仅向宿主申请一个端口号（不真正监听）
            val requestedPort = readU16BE(options, 18)
            val port = allocateTcpPort(requestedPort) ?: return HOST_INVALID
            val handle = allocateHandle()
            leases[handle] = port
            val sockAddr = ByteArray(SOCKET_ADDRESS_LENGTH)
            sockAddr[0] = 4
            writeU16BE(sockAddr, 17, port)
            req.done = true
            req.status = 0
            req.handle = handle
            req.local = sockAddr
            socketOps[operation] = req
            return 0L
        }
        try {
            val server = java.net.ServerSocket()
            server.reuseAddress = true
            val local = parseSocketAddress(options, 1)
            if (local != null && local.address != null && !local.address.isAnyLocalAddress) {
                server.bind(local, 128)
            } else {
                server.bind(java.net.InetSocketAddress(local?.port ?: 0), 128)
            }
            val handle = allocateHandle()
            tcpListeners[handle] = TcpListenSock(handle, server)
            req.handle = handle
            req.local = encodeSocketAddress(server.localSocketAddress)
            req.status = 0
            req.done = true
        } catch (t: Throwable) {
            req.status = -3
            req.done = true
        }
        socketOps[operation] = req
        return 0L
    }

    private fun takeTcpBind(operation: Long, destination: Int, capacity: Int): Long {
        val req = socketOps[operation] as? BindReq ?: return HOST_INVALID
        if (!req.done) return HOST_PENDING
        socketOps.remove(operation)
        if (req.status != 0) return req.status.toLong()
        if (capacity < 8 + SOCKET_ADDRESS_LENGTH) return HOST_INVALID
        val out = ByteArray(8 + SOCKET_ADDRESS_LENGTH)
        writeU64BE(out, 0, req.handle)
        System.arraycopy(req.local ?: ByteArray(SOCKET_ADDRESS_LENGTH), 0, out, 8, SOCKET_ADDRESS_LENGTH)
        mem.write(destination, out)
        return 0L
    }

    private fun startTcpAccept(handle: Long, operation: Long): Long {
        val listener = tcpListeners[handle] ?: return HOST_INVALID
        if (hostOps.containsKey(operation) || socketOps.containsKey(operation)) return HOST_INVALID
        val req = AcceptReq(handle, operation)
        socketOps[operation] = req
        if (listener.closed) {
            req.status = -9
            req.done = true
            return 0L
        }
        listener.acceptQueue.addLast(req)
        ensureAcceptStarted(listener)
        cond.signalAll()
        return 0L
    }

    private fun takeTcpAccept(operation: Long, destination: Int, capacity: Int): Long {
        val req = socketOps[operation] as? AcceptReq ?: return HOST_INVALID
        if (!req.done) return HOST_PENDING
        socketOps.remove(operation)
        if (req.status != 0) return req.status.toLong()
        if (capacity < STREAM_RESULT_LENGTH) return HOST_INVALID
        val out = ByteArray(STREAM_RESULT_LENGTH)
        writeU64BE(out, 0, req.handleOut)
        System.arraycopy(req.local ?: ByteArray(SOCKET_ADDRESS_LENGTH), 0, out, 8, SOCKET_ADDRESS_LENGTH)
        System.arraycopy(req.peer ?: ByteArray(SOCKET_ADDRESS_LENGTH), 0, out, 8 + SOCKET_ADDRESS_LENGTH, SOCKET_ADDRESS_LENGTH)
        mem.write(destination, out)
        return 0L
    }

    private fun ensureAcceptStarted(listener: TcpListenSock) {
        if (listener.acceptStarted) return
        listener.acceptStarted = true
        ioExecutor.submit {
            while (true) {
                var req: AcceptReq? = null
                lock.withLock {
                    while (!listener.closed && listener.acceptQueue.isEmpty()) {
                        try { cond.await(500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { return@submit }
                    }
                    if (listener.closed) return@submit
                    while (listener.acceptQueue.isNotEmpty()) {
                        val candidate = listener.acceptQueue.removeFirst()
                        if (!candidate.cancelled) {
                            req = candidate
                            break
                        }
                    }
                }
                val r = req ?: continue
                try {
                    val socket = listener.server.accept()
                    socket.tcpNoDelay = true
                    lock.withLock {
                        if (r.cancelled || listener.closed) {
                            try { socket.close() } catch (_: Throwable) {}
                        } else if (socketOps[r.operation] === r) {
                            val h = allocateHandle()
                            tcpSockets[h] = TcpSock(h, socket)
                            r.handleOut = h
                            r.local = encodeSocketAddress(socket.localSocketAddress)
                            r.peer = encodeSocketAddress(socket.remoteSocketAddress)
                            r.status = 0
                            r.done = true
                            wakeGuest()
                        } else {
                            try { socket.close() } catch (_: Throwable) {}
                        }
                    }
                } catch (t: Throwable) {
                    lock.withLock {
                        if (socketOps[r.operation] === r) {
                            r.status = if (listener.closed) -9 else -3
                            r.done = true
                            wakeGuest()
                        }
                    }
                }
            }
        }
    }

    private fun startLocalAddrForRemote(operation: Long, remotePtr: Int, remoteLen: Int, contextPtr: Int, contextLen: Int): Long {
        if (socketOps.containsKey(operation) || hostOps.containsKey(operation)) return HOST_INVALID
        val req = LocalAddrReq(operation)
        try {
            val remoteBytes = mem.readBytes(remotePtr, remoteLen)
            val remote = if (remoteLen >= SOCKET_ADDRESS_LENGTH) parseSocketAddress(remoteBytes, 0) else null
            var local: java.net.InetSocketAddress? = null
            if (remote != null && remote.address != null) {
                try {
                    val probe = java.net.DatagramSocket()
                    try {
                        probe.connect(remote.address, if (remote.port > 0) remote.port else 1)
                        val addr = probe.localAddress
                        if (addr != null && !addr.isAnyLocalAddress) local = java.net.InetSocketAddress(addr, 0)
                    } finally {
                        probe.close()
                    }
                } catch (_: Throwable) {
                }
            }
            if (local != null) {
                req.addr = encodeSocketAddress(local)
                req.status = 0
            } else {
                req.status = -3
            }
        } catch (t: Throwable) {
            req.status = -3
        }
        req.done = true
        socketOps[operation] = req
        return 0L
    }

    private fun takeLocalAddrForRemote(operation: Long, resultPtr: Int, resultLen: Int): Long {
        val req = socketOps[operation] as? LocalAddrReq ?: return HOST_INVALID
        if (!req.done) return HOST_PENDING
        socketOps.remove(operation)
        if (req.status != 0) return req.status.toLong()
        if (resultLen < SOCKET_ADDRESS_LENGTH) return HOST_INVALID
        mem.write(resultPtr, req.addr ?: ByteArray(SOCKET_ADDRESS_LENGTH))
        return 0L
    }

    private fun allocateTcpPort(requestedPort: Int): Int? {
        if (requestedPort != 0) {
            return if (leases.containsValue(requestedPort)) null else requestedPort
        }
        for (attempt in 0 until 16384) {
            val port = nextTcpPort
            nextTcpPort = if (port == 65535) 49152 else port + 1
            if (!leases.containsValue(port)) return port
        }
        return null
    }

    // =====================================================================================
    // WebSocket 监听器
    // =====================================================================================

    private inner class WsListener(private val handle: Long) : WebSocket.Listener {
        override fun onOpen(webSocket: WebSocket) {
            wsRequest(webSocket)
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            val chunk = ByteArray(data.remaining())
            data.get(chunk)
            lock.withLock {
                val state = sockets[handle]
                if (state != null && !state.remoteClosed) {
                    try {
                        var frag = state.fragment
                        if (frag == null) {
                            frag = ByteArrayOutputStream()
                            state.fragment = frag
                        }
                        frag.write(chunk)
                        if (last) {
                            val bytes = frag.toByteArray()
                            state.fragment = null
                            receiveBytes(handle, state, bytes)
                        }
                    } catch (_: Throwable) {
                        state.fragment = null
                    }
                }
            }
            wsRequest(webSocket)
            return null
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            lock.withLock {
                val state = sockets[handle] ?: return@withLock
                val sb = state.textFragment ?: StringBuilder().also { state.textFragment = it }
                sb.append(data)
                if (last) {
                    state.textFragment = null
                    if (!state.remoteClosed) terminateWithError(handle, state, 1003, "binary tunnel payload required")
                }
            }
            wsRequest(webSocket)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            lock.withLock {
                val state = sockets[handle] ?: return@withLock
                val op = state.connectOp
                if (op == null || !failConnect(op, handle, HOST_TUNNEL_CLOSED)) {
                    remoteClose(handle)
                }
            }
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            lock.withLock {
                val state = sockets[handle] ?: return@withLock
                val op = state.connectOp
                if (op == null || !failConnect(op, handle, HOST_TUNNEL_CLOSED)) {
                    remoteError(handle)
                }
            }
        }

        private fun wsRequest(ws: WebSocket) {
            try {
                ws.request(1)
            } catch (_: Throwable) {
            }
        }
    }

    private fun receiveBytes(handle: Long, state: SockState, bytes: ByteArray) {
        if (state.remoteClosed) return
        if (bytes.size > MAX_MESSAGE_BYTES) {
            terminateWithError(handle, state, 1009, "message too large")
            return
        }
        enqueue(handle, state, Incoming(bytes.copyOf(), 0), bytes.size)
    }

    private fun remoteClose(handle: Long) {
        val state = sockets[handle] ?: return
        if (state.remoteClosed) return
        state.remoteClosed = true
        val pendingOp = state.pendingReceive
        if (pendingOp != null && state.incoming.isEmpty()) {
            completeReceive(pendingOp, Incoming(null, HOST_TUNNEL_CLOSED.toInt()))
        }
    }

    private fun remoteError(handle: Long) {
        val state = sockets[handle] ?: return
        if (state.remoteClosed) return
        terminateWithError(handle, state, 1011, "WebSocket error")
    }

    // =====================================================================================
    // 数据面结果解析
    // =====================================================================================

    private fun streamFromResult(result: ByteArray): EtStream {
        val resource = readU64BE(result, 0)
        val local = decodeIpv4SocketAddress(result, 8)
        val peer = decodeIpv4SocketAddress(result, 8 + SOCKET_ADDRESS_LENGTH)
        return EtStream(this, resource, "${local.first}:${local.second}", "${peer.first}:${peer.second}")
    }

    private fun timeoutValue(milliseconds: Long): Long = if (milliseconds <= 0L) INFINITE_TIMEOUT else milliseconds

    private fun encodeIpv4SocketAddress(ipv4: String, port: Int): ByteArray {
        if (port !in 1..65535) throw EtException("TCP port must be between 1 and 65535")
        val parts = ipv4.split(".")
        if (parts.size != 4) throw EtException("invalid IPv4 address: $ipv4")
        val octets = IntArray(4)
        for (i in 0 until 4) {
            val v = parts[i].toIntOrNull() ?: throw EtException("invalid IPv4 address: $ipv4")
            if (v < 0 || v > 255) throw EtException("invalid IPv4 address: $ipv4")
            octets[i] = v
        }
        val encoded = ByteArray(SOCKET_ADDRESS_LENGTH)
        encoded[0] = 4
        for (i in 0 until 4) encoded[1 + i] = octets[i].toByte()
        writeU16BE(encoded, 17, port)
        return encoded
    }

    private fun decodeIpv4SocketAddress(bytes: ByteArray, offset: Int): Pair<String, Int> {
        if (bytes[offset].toInt() != 4) throw EtException("guest returned a non-IPv4 socket address")
        val ip = "${bytes[offset + 1].toInt() and 0xFF}.${bytes[offset + 2].toInt() and 0xFF}.${bytes[offset + 3].toInt() and 0xFF}.${bytes[offset + 4].toInt() and 0xFF}"
        val port = readU16BE(bytes, offset + 17)
        return ip to port
    }


}

/** 数据面 TCP 流 */
class EtStream internal constructor(
    private val engine: EtEngine,
    val resource: Long,
    val localAddress: String,
    val peerAddress: String
) {
    @Volatile private var closed = false

    fun read(maxLength: Int = 65536, timeoutMs: Long = 0L): EtRead {
        if (closed) throw EtException("TCP stream is closed")
        return engine.readTcp(resource, maxLength, timeoutMs)
    }

    fun write(data: ByteArray, timeoutMs: Long = 0L): Int {
        if (closed) throw EtException("TCP stream is closed")
        return engine.writeTcp(resource, data, timeoutMs)
    }

    fun shutdownWrite(timeoutMs: Long = 5_000L) {
        if (closed) return
        engine.shutdownTcpWrite(resource, timeoutMs)
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            engine.closeResource(resource)
        } catch (_: Throwable) {
        }
    }
}

/** 数据面 TCP 监听器 */
class EtListener internal constructor(
    private val engine: EtEngine,
    val resource: Long,
    val localPort: Int
) {
    @Volatile private var closed = false

    /** 等待一条入站连接；timeoutMs<=0 表示不限时（超时抛 EtException） */
    fun accept(timeoutMs: Long = 0L): EtStream {
        if (closed) throw EtException("TCP listener is closed")
        return engine.acceptTcp(resource, timeoutMs)
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            engine.closeResource(resource)
        } catch (_: Throwable) {
        }
    }
}

data class EtRead(val data: ByteArray, val eof: Boolean)

private fun readU16BE(b: ByteArray, off: Int): Int = ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
private fun writeU16BE(b: ByteArray, off: Int, v: Int) {
    b[off] = ((v ushr 8) and 0xFF).toByte()
    b[off + 1] = (v and 0xFF).toByte()
}
private fun readU32BE(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
private fun readU64BE(b: ByteArray, off: Int): Long {
    var v = 0L
    for (i in 0 until 8) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
    return v
}
private fun writeU64BE(b: ByteArray, off: Int, value: Long) {
    var v = value
    for (i in 7 downTo 0) {
        b[off + i] = (v and 0xFF).toByte()
        v = v ushr 8
    }
}
