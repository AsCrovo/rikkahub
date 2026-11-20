package me.rerere.workspace.ssh

import com.jcraft.jsch.Channel
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一条已经开始的本地端口转发, 相当于 `ssh -L [bindAddress:]localPort:remoteHost:remotePort`。
 *
 * 在 [rule] 指定的本地端口上监听, 每条进来的连接都经 [connection] 向 [SshForwardRule.remoteEndpoint]
 * 开一条 direct-tcpip channel: 本地 socket 的输入流交给 JSch 的 channel 线程搬运, 远端回来的数据由
 * JSch 直接写进本地 socket 的输出流, 这里不用自己搬。
 *
 * 打开期间一直占用所在的 SSH 连接, 不会被连接池当成空闲断开; [close] 后释放。
 * 连接掉线后转发无法继续, 会通过 `onFailure` 通知持有方关闭并重建, 见 `SshForwardManager`。
 */
class SshLocalForwarder internal constructor(
    val rule: SshForwardRule,
    private val connection: SshConnection,
    private val onClose: () -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val serverSocket = ServerSocket()
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val channels = ConcurrentHashMap.newKeySet<Channel>()
    private val workers: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "ssh-forward-worker").apply { isDaemon = true }
    }
    private val acceptor: Thread
    private val watchdog: Thread

    /** 实际监听的端口: [SshForwardRule.localPort] 为 0 时由系统分配 */
    val localPort: Int

    init {
        serverSocket.reuseAddress = true
        serverSocket.bind(InetSocketAddress(rule.listenAddress, rule.localPort), BACKLOG)
        localPort = serverSocket.localPort
        acceptor = Thread({ acceptLoop() }, "ssh-forward-accept-$localPort").apply {
            isDaemon = true
            start()
        }
        // 没有连接进来时也要能发现掉线, 否则转发会一直挂着却谁也连不上
        watchdog = Thread({ watchConnection() }, "ssh-forward-watch-$localPort").apply {
            isDaemon = true
            start()
        }
    }

    val localEndpoint: String
        get() = "${rule.listenAddress}:$localPort"

    /** 所在的 SSH 连接是否已经断开, 断开后转发已经没有意义 */
    val connectionLost: Boolean
        get() = !connection.isConnected

    private fun acceptLoop() {
        while (!closed.get()) {
            val client = try {
                serverSocket.accept()
            } catch (e: IOException) {
                // 关闭时 accept 会抛 SocketException, 属于正常退出路径
                if (closed.get()) return
                fail(e)
                return
            }
            clients += client
            workers.execute { serve(client) }
        }
    }

    private fun watchConnection() {
        while (!closed.get()) {
            if (connectionLost) {
                fail(IOException("SSH connection lost: ${connection.config.address}"))
                return
            }
            try {
                Thread.sleep(WATCH_INTERVAL_MS)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    // 一条本地连接对应一条 channel; 单个 channel 打不开只丢这一条, 掉线才让整条转发重建
    private fun serve(client: Socket) {
        val channel = try {
            openChannel(client)
        } catch (e: Throwable) {
            releaseClient(client)
            if (!closed.get() && connectionLost) fail(e)
            return
        }
        channels += channel
        try {
            awaitClosed(client)
        } finally {
            channels -= channel
            runCatching { channel.disconnect() }
            releaseClient(client)
            if (!closed.get() && connectionLost) fail(IOException("SSH connection lost during forwarding"))
        }
    }

    /**
     * channel 打开前必须先接上两条流: JSch 的 channel 线程从输入流读到什么就往远端发什么, 远端回来的数据
     * 则直接写进输出流。顺序反了 (或先调 getInputStream) 会让 JSch 换掉其中一个, 数据就接不上。
     */
    private fun openChannel(client: Socket): Channel =
        connection.openStreamForwarder(rule.remoteHost, rule.remotePort) { channel ->
            channel.setInputStream(client.getInputStream())
            channel.setOutputStream(client.getOutputStream())
        }

    /**
     * 等这条转发用完。
     *
     * direct-tcpip channel 的 [Channel.isConnected] 一直是 false (JSch 只在异常退出路径里才把 connected
     * 置真), 所以不能靠它判断结束, 改看本地 socket: 远端发来 EOF 时 JSch 会关掉我们设进去的输出流,
     * socket 随之关闭。关闭转发或连接掉线时也一起退出。
     */
    private fun awaitClosed(client: Socket) {
        while (!closed.get() && !client.isClosed && !connectionLost) {
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    private fun releaseClient(client: Socket) {
        clients -= client
        runCatching { client.close() }
    }

    private fun fail(error: Throwable) {
        if (closed.get()) return
        onFailure(error)
        close()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { serverSocket.close() }
        // 关掉本地 socket 会让 JSch 的 channel 线程读到结尾, 各自把 channel 收掉
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        channels.forEach { runCatching { it.disconnect() } }
        channels.clear()
        workers.shutdownNow()
        acceptor.interrupt()
        watchdog.interrupt()
        onClose()
    }

    override fun toString(): String = "SshLocalForwarder($rule)"

    private companion object {
        const val BACKLOG = 16
        const val POLL_INTERVAL_MS = 50L
        const val WATCH_INTERVAL_MS = 2_000L
    }
}
