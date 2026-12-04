package dev.caraalink.wireless

import dev.caraalink.diagnostics.DiagnosticLogger
import dev.caraalink.link.SocketTransport
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Looks for a car on the shared Wi-Fi network (phone hotspot or car hotspot) by
 * trying CarbitLink's hello port on every neighbour, then says hello so the car
 * connects back. Experimental: not every head unit listens outside Wi-Fi Direct.
 */
class HotspotFinder(private val packageName: String, private val logger: DiagnosticLogger) {

    @Volatile private var running = false
    private var worker: Thread? = null

    fun start() {
        running = true
        val before = SocketTransport.accepted
        worker = Thread({
            try {
                while (running && SocketTransport.accepted == before) {
                    search(before)
                    Thread.sleep(PAUSE_MS)
                }
            } catch (_: InterruptedException) {
            }
        }, "hotspot-finder").also { it.start() }
    }

    fun stop() {
        running = false
        worker?.interrupt()
        worker = null
    }

    private fun search(before: Int) {
        for (local in localAddresses()) {
            for (host in carsNear(local)) {
                for (pkg in listOf(packageName, CarHello.CARBITLINK_PACKAGE)) {
                    if (!running || SocketTransport.accepted > before) return
                    val answered = CarHello.send(host, local, pkg)
                    logger.log("hotspot hello to $host as $pkg: reply=$answered")
                    Thread.sleep(HELLO_WAIT_MS)
                }
            }
        }
    }

    private fun localAddresses(): List<Inet4Address> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && SocketTransport.acceptsLanInterface(it.name) }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
    }.getOrDefault(emptyList())

    /** Neighbours in the same /24 that accept a connection on the hello port. */
    private fun carsNear(local: Inet4Address): List<String> {
        val own = local.hostAddress ?: return emptyList()
        val prefix = own.substringBeforeLast('.')
        val pool = Executors.newFixedThreadPool(48)
        try {
            val checks = (1..254).map { "$prefix.$it" }.filter { it != own }.map { host ->
                Callable {
                    runCatching {
                        Socket().use {
                            it.bind(InetSocketAddress(local, 0))
                            it.connect(InetSocketAddress(host, CarHello.PORT), CONNECT_MS)
                        }
                        host
                    }.getOrNull()
                }
            }
            return pool.invokeAll(checks).mapNotNull { it.get() }
        } finally {
            pool.shutdownNow()
        }
    }

    private companion object {
        const val CONNECT_MS = 500
        const val HELLO_WAIT_MS = 3_000L
        const val PAUSE_MS = 3_000L
    }
}
