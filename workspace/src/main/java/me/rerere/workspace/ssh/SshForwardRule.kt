package me.rerere.workspace.ssh

import kotlinx.serialization.Serializable

/**
 * 本地端口转发规则, 相当于 `ssh -L [bindAddress:]localPort:remoteHost:remotePort`。
 *
 * 本地监听 [bindAddress] 的 [localPort], 每条进来的连接都会通过 SSH 连接向 [remoteHost]:[remotePort] 开一条
 * direct-tcpip channel。地址都从服务器那一侧看: 默认的 `127.0.0.1` 就是服务器自己。
 */
@Serializable
data class SshForwardRule(
    /** 稳定的规则标识, 用来在规则列表里对应到运行中的转发 */
    val id: String,
    val localPort: Int,
    val remoteHost: String = "127.0.0.1",
    val remotePort: Int,
    /** 只在本地回环上监听; 关掉时监听所有网卡, 局域网里的其他设备也能连 */
    val localhostOnly: Boolean = true,
    /** 打开应用时自动开始转发 */
    val autoStart: Boolean = false,
) {
    val listenAddress: String
        get() = if (localhostOnly) LOOPBACK else ALL_INTERFACES

    val localEndpoint: String
        get() = "$listenAddress:$localPort"

    val remoteEndpoint: String
        get() = "$remoteHost:$remotePort"

    override fun toString(): String = "$localEndpoint -> $remoteEndpoint"

    companion object {
        const val LOOPBACK = "127.0.0.1"
        const val ALL_INTERFACES = "0.0.0.0"
    }
}
