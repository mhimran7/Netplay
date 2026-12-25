package com.wistream.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/**
 * LAN auto-discovery. FTP servers do not announce themselves, so the
 * app probes port 21 across the phone's own Wi-Fi subnet, then
 * verifies each open port is really FTP with an anonymous login
 * before the server is added. Only the local subnet is scanned;
 * the phone's address comes from LinkProperties, so no location
 * permission is needed.
 */
object Discovery {

    private const val PROBE_TIMEOUT_MS = 450
    // 24, not 48: probing is LAN-only, but 48 simultaneous
    // connects still saturate a weak router/Wi-Fi link that a
    // scan or playback is sharing. 253 hosts still finish in
    // a few seconds at the 450 ms probe timeout.
    private const val MAX_PROBE_CONCURRENCY = 24
    private val progressLock = Any()

    /** Host addresses to probe, or empty if not on a usable Wi-Fi. */
    fun localSubnetHosts(context: Context): List<String> {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
            ?: return emptyList()
        val network = connectivity.activeNetwork ?: return emptyList()
        val properties = connectivity.getLinkProperties(network) ?: return emptyList()
        val ipv4: LinkAddress = properties.linkAddresses.firstOrNull { address ->
            val inet = address.address
            inet is Inet4Address && !inet.isLoopbackAddress
        } ?: return emptyList()

        val address = ipv4.address as Inet4Address
        val bytes = address.address
        val ownLast = bytes[3].toInt() and 0xFF
        // Scan the /24 around the phone. Wider ISP subnets are not
        // scanned: probing thousands of strangers' addresses would
        // be slow and abusive, and ISP movie servers are added by
        // the user once, then auto-reconnected.
        return (1..254)
            .filter { it != ownLast }
            .map { last ->
                "${bytes[0].toInt() and 0xFF}.${bytes[1].toInt() and 0xFF}." +
                    "${bytes[2].toInt() and 0xFF}.$last"
            }
    }

    private fun portOpen(host: String, port: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), PROBE_TIMEOUT_MS)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Probe the subnet and return verified anonymous FTP servers.
     * [onProgress] receives (checked, total) for the UI.
     */
    suspend fun scanLan(
        context: Context,
        onProgress: (Int, Int) -> Unit
    ): List<Server> = coroutineScope {
        val hosts = localSubnetHosts(context)
        if (hosts.isEmpty()) return@coroutineScope emptyList()
        val semaphore = Semaphore(MAX_PROBE_CONCURRENCY)
        var checked = 0
        val openHosts = hosts.map { host ->
            async(Dispatchers.IO) {
                val open = semaphore.withPermit { portOpen(host, 21) }
                synchronized(progressLock) {
                    checked++
                    onProgress(checked, hosts.size)
                }
                if (open) host else null
            }
        }.awaitAll().filterNotNull()

        // Verify each open port really speaks FTP and allows
        // anonymous login before it joins the library.
        openHosts.mapNotNull { host ->
            val candidate = Server(
                name = "LAN FTP $host",
                host = host,
                port = 21,
                basePath = "/",
                autoDiscovered = true
            )
            try {
                Ftp.testConnection(candidate)
                candidate
            } catch (_: Exception) {
                null
            }
        }
    }
}
