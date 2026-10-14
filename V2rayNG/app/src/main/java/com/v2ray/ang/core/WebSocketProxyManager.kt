package com.v2ray.ang.core

import android.content.Context
import android.util.Log
import cn.wowspeeder.SWLocal
import com.google.gson.FieldNamingPolicy
import com.google.gson.GsonBuilder
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.util.LogUtil
import io.netty.util.internal.logging.InternalLoggerFactory
import io.netty.util.internal.logging.JdkLoggerFactory
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.Locale
import java.util.logging.Formatter
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Owns the bundled `netty-websocket-proxy` client that a `SOCKS-N` server dials.
 *
 * The distribution under `app/libs/netty-websocket-proxy` is a Java 8 program whose
 * `bin/start-local-wc-proxy.sh` runs
 * `java -Xms512m -Xmx512m -jar lib/netty-websocket-proxy-1.3.5.jar -c -conf=<file>`.
 * Android has no `java` launcher, so the same jars are compiled into the app and the `-c`
 * branch is driven in process through `cn.wowspeeder.SWLocal`, the class that
 * `cn.wowspeeder.Application` selects for that flag. Start and shutdown keep the script's
 * semantics: one `conf/config.json` in a private directory, started when a `SOCKS-N` server
 * becomes the running one and stopped together with the core.
 *
 * That config file is a runtime artifact. The client can only be handed a path, so the fields
 * the script reads from a hand-edited file — the remote `swserver`, the remote port and its
 * password, and the local listener — are taken from the selected `SOCKS-N` node instead, and
 * rewritten whenever that node changes. See [WebSocketProxyPlan.buildConfJson].
 *
 * The proxy runs in the daemon process only, next to the native core. VPN, proxy-only, and
 * root mode all reach this manager through [CoreServiceManager], so no mode owns it alone.
 */
object WebSocketProxyManager {

    /**
     * Upper bound for waiting on the previously stopped listener's socket. `SWLocal.stop()`
     * releases listeners through `EventLoopGroup.shutdownGracefully()`, whose default quiet
     * period is 2 s, so an immediate stop/start toggle would otherwise fail to bind.
     */
    private const val LISTEN_RELEASE_TIMEOUT_MS = 5_000L
    private const val LISTEN_RELEASE_POLL_MS = 100L

    /** True while this process owns listeners for the bundled client. */
    @Volatile
    private var running = false

    /**
     * Matches the bundled client to the running server: it runs for `SOCKS-N` and for nothing
     * else, configured from the selected node.
     *
     * Call before the native core starts, so the `SOCKS-N` outbound already has its local
     * SOCKS5 listener when the core begins dialing it. A node that cannot describe a remote
     * endpoint is rejected here rather than started, because the client could only fail to
     * handshake with it.
     */
    fun sync(context: Context, profile: ProfileItem) {
        if (!WebSocketProxyPlan.shouldRun(profile.configType)) {
            stop()
            return
        }

        val confJson = WebSocketProxyPlan.buildConfJson(profile)
            ?: throw IllegalArgumentException(
                "SOCKS-N ${profile.remarks.ifBlank { profile.server.orEmpty() }}: " +
                    "a remote address, port, and password are required"
            )
        val confFile = WebSocketProxyPlan.confFile(context.filesDir)

        // An unchanged node keeps its listeners; a changed one has to be rebuilt, because the
        // client reads its configuration once, at start.
        if (running && matchesConfFile(confFile, confJson)) return
        if (running) stop()

        try {
            writeConfFile(confFile, confJson)
            awaitListenersReleased(WebSocketProxyPlan.localListenPorts(confJson))
            NettyProxy.start(confFile.absolutePath)
            running = true
            LogUtil.i(AppConfig.TAG, "WebSocketProxy: started, conf=${confFile.absolutePath}")
        } catch (e: Exception) {
            running = false
            // A failed start still leaves the Netty event loops alive; their threads are
            // non-daemon and would keep the daemon process running without a core to stop it.
            runCatching { NettyProxy.stop() }
                .onFailure { LogUtil.e(AppConfig.TAG, "WebSocketProxy: cleanup after a failed start failed", it) }
            LogUtil.e(AppConfig.TAG, "WebSocketProxy: failed to start, conf=${confFile.absolutePath}", e)
            throw e
        }
    }

    /**
     * Stops the bundled client. Repeated calls are no-ops until the next [sync] starts it
     * again. `SWLocal.stop()` shuts its event loop groups down asynchronously and returns
     * without blocking.
     */
    fun stop() {
        if (!running) return
        running = false

        try {
            NettyProxy.stop()
            LogUtil.i(AppConfig.TAG, "WebSocketProxy: stopped")
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "WebSocketProxy: failed to stop", e)
        }
    }

    /**
     * True when the on-disk configuration already describes the selected node, so a running
     * client can keep its listeners instead of being restarted for an unchanged one.
     */
    private fun matchesConfFile(confFile: File, confJson: String): Boolean =
        runCatching { confFile.readText() == confJson }.getOrDefault(false)

    /** Writes the client configuration generated from the selected node, replacing the previous one. */
    private fun writeConfFile(confFile: File, confJson: String) {
        confFile.parentFile?.mkdirs()
        confFile.writeText(confJson, Charsets.UTF_8)
        LogUtil.i(AppConfig.TAG, "WebSocketProxy: wrote conf to ${confFile.absolutePath}")
    }

    /**
     * Waits, with [LISTEN_RELEASE_TIMEOUT_MS] as the explicit bound, until the ports the client
     * binds can be bound again. The bound exists because the previous listener may still be
     * closing, and the wait keeps ordering safe: the caller starts the native core right
     * afterwards, so the `SOCKS-N` outbound must find a listener as soon as it dials.
     */
    private fun awaitListenersReleased(ports: List<Int>) {
        if (ports.isEmpty()) return

        val deadline = System.currentTimeMillis() + LISTEN_RELEASE_TIMEOUT_MS
        for (port in ports) {
            while (System.currentTimeMillis() < deadline && !isLoopbackPortFree(port)) {
                try {
                    Thread.sleep(LISTEN_RELEASE_POLL_MS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    LogUtil.w(AppConfig.TAG, "WebSocketProxy: interrupted while waiting for port $port")
                    return
                }
            }
        }
    }

    /**
     * True when nothing listens on `port` any more. A plain loopback bind is the probe: an
     * active listener makes it fail regardless of `SO_REUSEADDR`, while a socket in `TIME_WAIT`
     * does not, which is exactly the state left by the bundled client's graceful shutdown.
     */
    private fun isLoopbackPortFree(port: Int): Boolean = try {
        ServerSocket().use { it.bind(InetSocketAddress(WebSocketProxyPlan.LOCAL_ADDRESS, port)) }
        true
    } catch (_: IOException) {
        false
    }

    /**
     * The only place that touches the bundled third-party classes.
     *
     * Every record the client writes comes from Netty's `InternalLogger`, whose backend Netty
     * resolves on first use and prefers SLF4J for. The distribution ships no slf4j binding, and
     * its own `log4j-core` cannot be compiled into the app because it uses `MethodHandle.invoke`,
     * which is unavailable below API 26. Pinning Netty to its `java.util.logging` backend and
     * publishing that to logcat keeps startup, handshake, and decryption failures visible on
     * device.
     *
     * `InternalLoggerFactory.setDefaultFactory` writes the backend field directly, so the
     * detection in `newDefaultFactory` — the one place that would load the absent slf4j, log4j,
     * and log4j2 backends — never runs as long as this pin comes before the first client logger
     * is created.
     *
     * Removal condition: the pinning goes away together with the bundled client, or once it ships
     * a logging backend that compiles for this app's `minSdk`.
     */
    private object NettyProxy {

        fun start(confPath: String) {
            installLogcatLogging()
            // Must precede the first Base64Encrypt use: the client caches one instance per
            // password, and the key it derives has to match the desktop server's.
            JdkCompatibleSha1Prng.install()
            SWLocal.getInstance().start(confPath)
        }

        fun stop() {
            SWLocal.getInstance().stop()
        }

        private fun installLogcatLogging() {
            InternalLoggerFactory.setDefaultFactory(JdkLoggerFactory.INSTANCE)

            // The daemon process has no other consumer of java.util.logging, and the platform
            // handler would duplicate every record into the unstructured System.err stream.
            val root = Logger.getLogger("")
            if (root.handlers.none { it is LogcatHandler }) {
                root.handlers.forEach(root::removeHandler)
                root.addHandler(LogcatHandler())
            }

            // Re-read on every start: the level can change between runs. The daemon process reads
            // the same MMKV setting the config builder does, so one switch covers core and client.
            val appLogLevel = MmkvManager.decodeSettingsString(AppConfig.PREF_LOGLEVEL)
            val julLevel = WebSocketProxyPlan.julLevel(appLogLevel)
            root.level = julLevel
            LogUtil.d(
                AppConfig.TAG,
                "WebSocketProxy: jul level=${julLevel.name} for app log level ${appLogLevel ?: "unset"}"
            )
        }
    }
}

/**
 * Publishes `java.util.logging` records to logcat. Installed only by
 * [WebSocketProxyManager.NettyProxy]'s root logger, as the replacement for the bundled client's
 * log4j2 appenders, which cannot be compiled below API 26.
 */
private class LogcatHandler : Handler() {

    private val formatter = object : Formatter() {
        override fun format(record: LogRecord): String = formatMessage(record)
    }

    override fun publish(record: LogRecord?) {
        if (record == null || !isLoggable(record)) return

        val throwable = record.thrown?.let { "\n" + Log.getStackTraceString(it) }.orEmpty()
        Log.println(priorityOf(record.level), tagOf(record), formatter.format(record) + throwable)
    }

    override fun flush() = Unit

    override fun close() = Unit

    private fun priorityOf(level: Level): Int = when {
        level.intValue() >= Level.SEVERE.intValue() -> Log.ERROR
        level.intValue() >= Level.WARNING.intValue() -> Log.WARN
        level.intValue() >= Level.INFO.intValue() -> Log.INFO
        else -> Log.DEBUG
    }

    private fun tagOf(record: LogRecord): String {
        val name = record.loggerName.orEmpty().ifEmpty { AppConfig.TAG }
        return name.substringAfterLast('.').take(LOG_TAG_MAX_LENGTH)
    }

    private companion object {
        /** android.util.Log drops longer tags on some releases. */
        const val LOG_TAG_MAX_LENGTH = 23
    }
}

/**
 * Deterministic, Android- and Netty-free planning for [WebSocketProxyManager]: where its
 * runtime files live, which ports it binds, whether it should run at all, and which
 * `java.util.logging` level gates its records. Kept apart from the manager so the JVM test source
 * set can assert these decisions without a device.
 */
internal object WebSocketProxyPlan {

    /** Directory name under `Context.filesDir`, matching the distribution's own name. */
    const val DIR_NAME = "netty-websocket-proxy"

    /**
     * Local SOCKS5 endpoint the bundled client binds, and the only address the `SOCKS-N`
     * outbound dials. The distribution calls these `local_address` and `local_port`; here they
     * are an app-side convention rather than a node setting, because the core has to dial one
     * known address and nothing else may listen on it.
     */
    const val LOCAL_ADDRESS = "127.0.0.1"
    const val LOCAL_PORT = 18080

    private const val MAX_PORT = 65535

    private val JSON = GsonBuilder()
        .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
        .create()

    fun rootDir(filesDir: File): File = File(filesDir, DIR_NAME)

    /**
     * The client config the bundled client loads, the `-conf` argument of
     * `start-local-wc-proxy.sh`. Written from the selected node on every start, so it is a
     * runtime artifact: edit the `SOCKS-N` node, never this file.
     */
    fun confFile(filesDir: File): File = File(rootDir(filesDir), "conf/config.json")

    /** The bundled client is only meaningful to a `SOCKS-N` server. */
    fun shouldRun(configType: EConfigType?): Boolean = configType == EConfigType.SOCKS_N

    /**
     * Renders the client configuration for a `SOCKS-N` node, in the shape
     * `cn.wowspeeder.config.ConfigLoader` reads: the node's own address, port, and password
     * describe the remote `swserver` endpoint, and the local listener comes from
     * [LOCAL_ADDRESS] / [LOCAL_PORT].
     *
     * A node with no address, no usable port, or no password cannot describe a remote endpoint,
     * so this returns null and the caller refuses to start a client that could only fail its
     * handshake.
     */
    fun buildConfJson(profile: ProfileItem): String? {
        val server = profile.server?.trim().orEmpty()
        val remotePort = profile.serverPort?.trim()?.toIntOrNull() ?: return null
        val password = profile.password.orEmpty()
        if (server.isEmpty() || remotePort !in 1..MAX_PORT || password.isEmpty()) return null

        return JSON.toJson(
            ClientConfig(
                server = server,
                portPassword = mapOf(remotePort to password),
                localAddress = LOCAL_ADDRESS,
                localPort = LOCAL_PORT
            )
        )
    }

    /**
     * `java.util.logging` level that gates the client's records, derived from the app's own log
     * level setting ([AppConfig.PREF_LOGLEVEL]) so a single switch controls both.
     *
     * `info` answers for an unset value, for `info`, and for `warning`, the app default, because
     * the distribution's `log4j2.xml` pins its root logger to `info`: the records that confirm a
     * working start (`load config !`, `listen at 127.0.0.1:18080`) stay as visible as they are on
     * a desktop. Asking for `debug` or `verbose` additionally surfaces the client's protocol-level
     * records (`connect`, `handshake`, `aes-*-gcm`), which that desktop configuration keeps silent;
     * `verbose` also admits Netty's per-selection tracing and is correspondingly chatty.
     * `error` and `none` are honoured as written.
     */
    fun julLevel(appLogLevel: String?): Level = when (appLogLevel?.trim()?.lowercase(Locale.US)) {
        "verbose" -> Level.FINEST
        "debug" -> Level.FINE
        "error" -> Level.SEVERE
        "none", "off" -> Level.OFF
        else -> Level.INFO
    }

    /**
     * Local SOCKS5 ports the client binds for a given config, following the distribution's
     * rule: one port per entry in `port_password`, ascending by remote port, starting at
     * `local_port`. Returns an empty list when the config is not usable, which the caller
     * treats as "nothing to wait for" instead of a failure.
     */
    fun localListenPorts(configJson: String): List<Int> {
        val config = runCatching {
            JSON.fromJson(configJson, ClientConfig::class.java)
        }.getOrNull()
        val localPort = config?.localPort ?: return emptyList()
        val remotePorts = config.portPassword?.keys?.sorted() ?: return emptyList()
        return remotePorts.mapIndexed { index, _ -> localPort + index }
    }

    /** Subset of `cn.wowspeeder.config.Config` the app writes and reads back. */
    private data class ClientConfig(
        val server: String?,
        val portPassword: Map<Int, String>?,
        val localAddress: String?,
        val localPort: Int?,
    )
}
