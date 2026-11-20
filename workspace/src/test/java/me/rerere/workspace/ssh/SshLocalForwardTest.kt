package me.rerere.workspace.ssh

import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.server.forward.AcceptAllForwardingFilter
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

class SshLocalForwardTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: SshServer
    private lateinit var remoteDir: File
    private lateinit var echo: ServerSocket
    private lateinit var pool: SshConnectionPool

    /** 转发自己发现的失败, 断言里带上, 免得只看到连锁反应的那个异常 */
    private val failures = Collections.synchronizedList(mutableListOf<Throwable>())

    @Before
    fun setUp() {
        remoteDir = tempFolder.newFolder("remote").canonicalFile
        server = startServer()
        // 显式绑到 127.0.0.1: sshd 是按 IPv4 字面量去连的, 绑到 IPv6 回环上会连不上
        echo = ServerSocket()
        echo.bind(InetSocketAddress(InetAddress.getByName(SshForwardRule.LOOPBACK), 0), 4)
        thread(isDaemon = true) { echoLoop() }
        pool = SshConnectionPool()
    }

    @After
    fun tearDown() {
        pool.close()
        runCatching { echo.close() }
        server.stop(true)
    }

    private fun startServer(): SshServer =
        SshServer.setUpDefaultServer().apply {
            host = SshForwardRule.LOOPBACK
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(File(tempFolder.root, "host_key").toPath())
            passwordAuthenticator = PasswordAuthenticator { u, p, _ -> u == USER && p == PASSWORD }
            // 没有这个过滤器 sshd 会拒绝 direct-tcpip, 转发直接失败
            forwardingFilter = AcceptAllForwardingFilter.INSTANCE
            subsystemFactories = listOf(SftpSubsystemFactory())
            start()
        }

    /** 把收到的每个字节原样写回, 用来确认转发两端的数据没有走样 */
    private fun echoLoop() {
        while (true) {
            val client = try {
                echo.accept()
            } catch (e: IOException) {
                return
            }
            thread(isDaemon = true) {
                client.use { socket ->
                    val input = socket.getInputStream()
                    val output = socket.getOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        output.flush()
                    }
                }
            }
        }
    }

    private fun config(hostKey: SshHostKey? = null) = SshConnectionConfig(
        host = SshForwardRule.LOOPBACK,
        port = server.port,
        username = USER,
        authType = SshAuthType.PASSWORD,
        password = PASSWORD,
        remoteDir = remoteDir.path,
        hostKey = hostKey,
    )

    private fun trustedConfig(): SshConnectionConfig {
        val hostKey = assertThrows(SshUnknownHostKeyException::class.java) {
            SshConnection.probe(config())
        }.hostKey
        return config(hostKey = hostKey)
    }

    private fun echoRule() = SshForwardRule(
        id = "echo",
        localPort = 0,
        remoteHost = SshForwardRule.LOOPBACK,
        remotePort = echo.localPort,
    )

    private fun openForwarder(
        pool: SshConnectionPool = this.pool,
        rule: SshForwardRule = echoRule(),
        id: String = "test",
    ): SshLocalForwarder = pool.openForwarder(id, trustedConfig()) { connection, onClose ->
        SshLocalForwarder(rule, connection, onClose, { failures += it })
    }

    private fun connect(forwarder: SshLocalForwarder): Socket =
        Socket(SshForwardRule.LOOPBACK, forwarder.localPort).apply { soTimeout = 20_000 }

    @Test
    fun forwardsBytesBothWays() {
        openForwarder().use { forwarder ->
            connect(forwarder).use { client ->
                val payload = ByteArray(256 * 1024) { index -> (index % 251).toByte() }
                val input = client.getInputStream()
                val output = client.getOutputStream()
                // 读写分开跑: 只写不读的话两边窗口都会占满
                val received = ByteArray(payload.size)
                val reader = thread(isDaemon = true) {
                    var offset = 0
                    while (offset < received.size) {
                        val read = input.read(received, offset, received.size - offset)
                        if (read < 0) break
                        offset += read
                    }
                }
                try {
                    output.write(payload)
                    output.flush()
                } catch (e: IOException) {
                    throw AssertionError("forwarder failed: $failures", e)
                }
                reader.join(30_000)
                assertFalse("echo did not come back: $failures", reader.isAlive)
                assertArrayEquals(payload, received)
            }
        }
        assertEquals(emptyList<Throwable>(), failures)
    }

    @Test
    fun closingForwarderStopsListening() {
        val forwarder = openForwarder()
        val localPort = forwarder.localPort
        Socket(SshForwardRule.LOOPBACK, localPort).close()
        forwarder.close()

        assertThrows(IOException::class.java) {
            Socket(SshForwardRule.LOOPBACK, localPort).use { }
        }
    }

    @Test
    fun losingConnectionReportsFailureAndClosesForwarder() {
        val forwarder = openForwarder()

        server.stop(true)

        // 没有连接进来时也要发现掉线, 由 watchdog 报出来并关掉转发
        assertTrue("no failure reported", waitUntil(15_000) { failures.isNotEmpty() })
        assertTrue(waitUntil(5_000) { forwarder.connectionLost })
    }

    @Test
    fun unreachableRemotePortClosesOnlyThatConnection() {
        val closedPort = ServerSocket(0, 1, InetAddress.getByName(SshForwardRule.LOOPBACK)).use { it.localPort }
        openForwarder(rule = echoRule().copy(remotePort = closedPort)).use { forwarder ->
            // 规则本身是好的, 只有这一次连接打不开: 对端直接收到 EOF, 而不是挂住
            connect(forwarder).use { client ->
                assertEquals(-1, client.getInputStream().read())
            }
            // 监听还在, 后面的连接照旧会去开 channel
            connect(forwarder).close()
        }
    }

    @Test
    fun openForwarderKeepsConnectionFromIdleSweep() {
        // 空闲清理按引用计数判断, 打开中的转发必须一直占着这条连接
        val impatient = SshConnectionPool(idleTimeoutMillis = 300, sweepIntervalMillis = 100)
        try {
            val forwarder = openForwarder(pool = impatient)
            Thread.sleep(1_500)
            assertTrue("connection was swept while forwarding", impatient.isConnected("test"))
            forwarder.close()
            assertTrue(waitUntil(10_000) { !impatient.isConnected("test") })
        } finally {
            impatient.close()
        }
    }

    private fun waitUntil(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    private companion object {
        const val USER = "tester"
        const val PASSWORD = "secret"
    }
}
