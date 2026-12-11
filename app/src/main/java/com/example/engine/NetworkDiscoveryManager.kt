package com.example.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.example.model.DiscoveredTv
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class WifiSubnetSnapshot(
    val isWifiConnected: Boolean,
    val localIp: String?,
    val prefixLength: Int,
    val gatewayIp: String?,
    val wifiNetwork: Network?
) {
    val cidrLabel: String
        get() = if (localIp != null) "$localIp/$prefixLength" else "وای‌فای متصل نیست"
}

class NetworkDiscoveryManager(
    context: Context,
    private val tvHttpClient: TvHttpClient
) {
    private val appContext = context.applicationContext
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val nsdManager =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    fun inspectActiveWifiSubnet(): WifiSubnetSnapshot {
        val cm = connectivityManager
        val wifiNetwork = cm?.let { findWifiNetwork(it) }
        val linkProps = if (cm != null && wifiNetwork != null) cm.getLinkProperties(wifiNetwork) else null

        val v4Addr = linkProps?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && !it.address.isLoopbackAddress
        }
        var localIp = v4Addr?.address?.hostAddress
        var prefix = v4Addr?.prefixLength ?: 24
        val gateway = linkProps?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress

        // Fallback for Mobile Hotspot / Wi-Fi AP / Ethernet bridges where ConnectivityManager omits TRANSPORT_WIFI
        if (localIp == null) {
            val ifaceFallback = findLanInterfaceAddress()
            if (ifaceFallback != null) {
                localIp = ifaceFallback.first
                prefix = ifaceFallback.second
            }
        }

        val connected = wifiNetwork != null || localIp != null
        return WifiSubnetSnapshot(
            isWifiConnected = connected,
            localIp = localIp,
            prefixLength = prefix,
            gatewayIp = gateway,
            wifiNetwork = wifiNetwork
        )
    }

    private fun findLanInterfaceAddress(): Pair<String, Int>? {
        return try {
            val candidates = mutableListOf<Triple<Int, String, Int>>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") || name.startsWith("ppp")) {
                    continue
                }
                val priority = when {
                    name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("softap") -> 0
                    name.startsWith("eth") || name.startsWith("rndis") -> 1
                    else -> 2
                }
                for (la in iface.interfaceAddresses) {
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        val prefix = la.networkPrefixLength.toInt().takeIf { it in 8..30 } ?: 24
                        candidates.add(Triple(priority, host, prefix))
                    }
                }
            }
            val best = candidates.minByOrNull { it.first } ?: return null
            best.second to best.third
        } catch (_: Exception) {
            null
        }
    }

    suspend fun discoverTvDevices(
        httpPort: Int = 18088,
        adbPort: Int = 5555,
        onCandidateChecked: (checkedCount: Int, totalCount: Int) -> Unit = { _, _ -> }
    ): Result<List<DiscoveredTv>> = withContext(Dispatchers.IO) {
        val snapshot = inspectActiveWifiSubnet()
        val localIp = snapshot.localIp
            ?: return@withContext Result.failure(
                IllegalStateException("اتصال Wi-Fi فعال با آدرس IPv4 پیدا نشد. لطفاً گوشی را به همان وای‌فای تلویزیون متصل کنید.")
            )

        val candidateIps = computeScanIpRange(localIp, snapshot.prefixLength)
        if (candidateIps.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("محاسبه رنج آدرس شبکه (${snapshot.cidrLabel}) نتیجه‌ای نداشت.")
            )
        }

        val socketFactory: SocketFactory = snapshot.wifiNetwork?.socketFactory ?: SocketFactory.getDefault()
        val semaphore = Semaphore(36)
        var completed = 0
        val total = candidateIps.size

        val (mdnsHints, subnetFound) = coroutineScope {
            val mdnsDeferred = async { discoverViaMdns(durationMs = 1500L) }
            val scanDeferred = async {
                candidateIps.map { ip ->
                    async {
                        semaphore.withPermit {
                            val tv = probeSingleHost(
                                ip = ip,
                                httpPort = httpPort,
                                adbPort = adbPort,
                                socketFactory = socketFactory,
                                wifiNetwork = snapshot.wifiNetwork
                            )
                            synchronized(this@NetworkDiscoveryManager) {
                                completed++
                                onCandidateChecked(completed, total)
                            }
                            tv
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            mdnsDeferred.await() to scanDeferred.await()
        }

        val mergedByIp = LinkedHashMap<String, DiscoveredTv>()
        subnetFound.forEach { tv -> mergedByIp[tv.ip] = tv }

        // Merge mDNS discoveries (including dynamic Android 11+ Wireless Debugging ports and Android TVs with ADB off)
        mdnsHints.values.forEach { hint ->
            if (hint.ip == localIp) return@forEach
            val existing = mergedByIp[hint.ip]
            if (existing != null) {
                val resolvedAdbPort = hint.adbPort ?: existing.adbPort
                val adbOpen = existing.isAdbPortOpen || (hint.adbPort != null)
                val bestName = when {
                    existing.isHttpReachable -> existing.name
                    !hint.friendlyName.isNullOrBlank() -> "${hint.friendlyName} (${hint.ip})"
                    else -> existing.name
                }
                mergedByIp[hint.ip] = existing.copy(
                    name = bestName,
                    adbPort = resolvedAdbPort,
                    isAdbPortOpen = adbOpen,
                    isAndroidTvDetected = existing.isAndroidTvDetected || hint.isAndroidTv
                )
            } else {
                val resolvedAdbPort = hint.adbPort ?: adbPort
                val adbOpen = hint.adbPort != null ||
                    isTcpPortOpen(hint.ip, resolvedAdbPort, timeoutMs = 240, socketFactory = socketFactory)
                val label = when {
                    !hint.friendlyName.isNullOrBlank() -> "${hint.friendlyName} (${hint.ip})"
                    adbOpen -> "Android TV ADB (${hint.ip})"
                    else -> "Android TV (${hint.ip})"
                }
                mergedByIp[hint.ip] = DiscoveredTv(
                    ip = hint.ip,
                    name = label,
                    httpPort = httpPort,
                    adbPort = resolvedAdbPort,
                    isHttpReachable = false,
                    isAdbPortOpen = adbOpen,
                    isAndroidTvDetected = hint.isAndroidTv || adbOpen
                )
            }
        }

        Result.success(
            mergedByIp.values.sortedWith(
                compareByDescending<DiscoveredTv> { it.isHttpReachable }
                    .thenByDescending { it.isAdbPortOpen }
                    .thenByDescending { it.isAndroidTvDetected }
                    .thenBy { it.ip }
            )
        )
    }

    private data class MdnsTvHint(
        val ip: String,
        val friendlyName: String? = null,
        val adbPort: Int? = null,
        val isAndroidTv: Boolean = false
    )

    /**
     * Uses Android NsdManager (mDNS) to discover Android TVs, Google Cast receivers,
     * classic TCP ADB (_adb._tcp), and Android 11+ Wireless Debugging (_adb-tls-connect._tcp)
     * even when Wireless Debugging is OFF or running on a dynamic high port.
     */
    private suspend fun discoverViaMdns(durationMs: Long = 1500L): Map<String, MdnsTvHint> {
        val manager = nsdManager ?: return emptyMap()
        val found = ConcurrentHashMap<String, MdnsTvHint>()
        val activeListeners = mutableListOf<NsdManager.DiscoveryListener>()
        val serviceTypes = listOf(
            "_adb._tcp.",
            "_adb-tls-connect._tcp.",
            "_androidtvremote2._tcp.",
            "_googlecast._tcp."
        )

        fun recordHint(ip: String, serviceType: String, serviceName: String, port: Int) {
            if (ip.isBlank() || ip == "127.0.0.1") return
            val isAdbService = serviceType.contains("_adb", ignoreCase = true)
            val cleanName = serviceName
                .replace(Regex("-[0-9a-fA-F]{16,}$"), "")
                .replace("_", " ")
                .trim()
                .takeIf { it.isNotBlank() && !it.startsWith("adb-", ignoreCase = true) }

            found.compute(ip) { _, prev ->
                MdnsTvHint(
                    ip = ip,
                    friendlyName = prev?.friendlyName ?: cleanName,
                    adbPort = if (isAdbService && port in 1..65535) port else prev?.adbPort,
                    isAndroidTv = (prev?.isAndroidTv == true) || !isAdbService
                )
            }
        }

        try {
            for (type in serviceTypes) {
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(regType: String?) {}
                    override fun onDiscoveryStopped(serviceType: String?) {}
                    override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                    override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                    override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}

                    override fun onServiceFound(serviceInfo: NsdServiceInfo?) {
                        val info = serviceInfo ?: return
                        runCatching {
                            @Suppress("DEPRECATION")
                            manager.resolveService(info, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) {}
                                override fun onServiceResolved(resolved: NsdServiceInfo?) {
                                    val r = resolved ?: return
                                    @Suppress("DEPRECATION")
                                    val host = r.host
                                    if (host is Inet4Address && !host.isLoopbackAddress) {
                                        recordHint(
                                            ip = host.hostAddress ?: return,
                                            serviceType = r.serviceType ?: type,
                                            serviceName = r.serviceName ?: "",
                                            port = r.port
                                        )
                                    }
                                }
                            })
                        }
                    }
                }
                val started = runCatching {
                    manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                    true
                }.getOrDefault(false)
                if (started) activeListeners.add(listener)
            }
            if (activeListeners.isNotEmpty()) {
                delay(durationMs)
            }
        } catch (_: Throwable) {
            // Safe ignore on environments without mDNS support
        } finally {
            activeListeners.forEach { listener ->
                runCatching { manager.stopServiceDiscovery(listener) }
            }
        }
        return found
    }

    private suspend fun probeSingleHost(
        ip: String,
        httpPort: Int,
        adbPort: Int,
        socketFactory: SocketFactory,
        wifiNetwork: Network?
    ): DiscoveredTv? {
        val adbOpen = isTcpPortOpen(ip, adbPort, timeoutMs = 240, socketFactory = socketFactory)

        var resolvedPort = httpPort
        var pingInfo = probeXboxSubPing(ip, httpPort, adbOpen, socketFactory, wifiNetwork)
        if (pingInfo == null && httpPort != 8088) {
            val legacyPing = probeXboxSubPing(ip, 8088, adbOpen, socketFactory, wifiNetwork)
            if (legacyPing != null) {
                resolvedPort = 8088
                pingInfo = legacyPing
            }
        }

        val httpOk = pingInfo != null

        // Even if Wireless Debugging & ADB are OFF and XboxSub TV is not installed yet,
        // detect Android TV / Google TV via Android TV Remote v2 (6466) or Cast Eureka (8008).
        var androidTvFriendlyName: String? = null
        var androidTvDetected = false
        if (!httpOk && !adbOpen) {
            val remoteOpen = isTcpPortOpen(ip, 6466, timeoutMs = 180, socketFactory = socketFactory)
            val castOpen = isTcpPortOpen(ip, 8008, timeoutMs = 180, socketFactory = socketFactory)
            if (castOpen) {
                androidTvFriendlyName = probeGoogleCastFriendlyName(ip, socketFactory)
                androidTvDetected = remoteOpen || androidTvFriendlyName != null
            } else if (remoteOpen) {
                androidTvDetected = true
            }
            if (!androidTvDetected) return null
        }

        val tvLabel = when {
            httpOk && !pingInfo?.deviceName.isNullOrBlank() -> pingInfo!!.deviceName
            httpOk -> "XboxSub TV ($ip)"
            adbOpen -> "Android TV ADB ($ip)"
            !androidTvFriendlyName.isNullOrBlank() -> "$androidTvFriendlyName ($ip)"
            else -> "Android TV ($ip)"
        }

        return DiscoveredTv(
            ip = ip,
            name = tvLabel,
            httpPort = resolvedPort,
            adbPort = adbPort,
            isHttpReachable = httpOk,
            isAdbPortOpen = adbOpen,
            isAndroidTvDetected = androidTvDetected || httpOk || adbOpen,
            tvVersionName = pingInfo?.versionName
        )
    }

    /**
     * Queries the standard LAN Chromecast/Android TV /setup/eureka_info endpoint on port 8008
     * to read the television's real friendly name even when ADB is disabled.
     */
    private fun probeGoogleCastFriendlyName(ip: String, socketFactory: SocketFactory): String? {
        return try {
            socketFactory.createSocket().use { socket ->
                socket.soTimeout = 450
                socket.connect(InetSocketAddress(ip, 8008), 250)
                val out = socket.getOutputStream()
                out.write("GET /setup/eureka_info HTTP/1.1\r\nHost: $ip:8008\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.flush()
                val raw = socket.getInputStream().bufferedReader(Charsets.UTF_8).readText()
                val body = raw.substringAfter("\r\n\r\n", "")
                if (body.isBlank() || !body.trimStart().startsWith("{")) return null
                val json = JSONObject(body)
                json.optString("name").takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun probeXboxSubPing(
        ip: String,
        port: Int,
        adbOpen: Boolean,
        socketFactory: SocketFactory,
        wifiNetwork: Network?
    ): TvPingInfo? {
        val portOpen = isTcpPortOpen(ip, port, timeoutMs = 260, socketFactory = socketFactory)
        if (!portOpen && !adbOpen) return null
        val pingRes = tvHttpClient.ping(ip, port, wifiNetwork, timeoutMs = 700L)
        val info = pingRes.getOrNull() ?: return null
        return if (info.ok && info.app.equals("XboxSub-TV", ignoreCase = true)) info else null
    }

    private fun findWifiNetwork(cm: ConnectivityManager): Network? {
        val active = cm.activeNetwork
        if (active != null) {
            val caps = cm.getNetworkCapabilities(active)
            if (caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            ) {
                return active
            }
        }
        // Scan all networks to find Wi-Fi even if a VPN is currently active
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { net ->
            val caps = cm.getNetworkCapabilities(net)
            caps != null &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }

    companion object {
        fun isTcpPortOpen(
            ip: String,
            port: Int,
            timeoutMs: Int = 300,
            socketFactory: SocketFactory = SocketFactory.getDefault()
        ): Boolean {
            try {
                socketFactory.createSocket().use { socket ->
                    socket.connect(InetSocketAddress(ip, port), timeoutMs)
                    return true
                }
            } catch (_: Exception) {
                if (socketFactory !== SocketFactory.getDefault()) {
                    return try {
                        SocketFactory.getDefault().createSocket().use { socket ->
                            socket.connect(InetSocketAddress(ip, port), timeoutMs)
                            true
                        }
                    } catch (_: Exception) {
                        false
                    }
                }
                return false
            }
        }

        /**
         * Calculates exact host IPs from local IPv4 + CIDR prefix length (never hardcoded 192.168.1.x).
         * Caps wide subnets (e.g. /16) around the active /24 block up to [maxHosts] while ordering
         * nearest addresses first.
         */
        fun computeScanIpRange(localIp: String, prefixLength: Int, maxHosts: Int = 510): List<String> {
            val ipInt = ipv4ToInt(localIp) ?: return emptyList()
            val clampedPrefix = prefixLength.coerceIn(8, 30)
            val mask = if (clampedPrefix == 0) 0 else (-1 shl (32 - clampedPrefix))
            val network = ipInt and mask
            val broadcast = network or mask.inv()

            val firstHost = network + 1
            val lastHost = broadcast - 1
            if (lastHost < firstHost) return emptyList()

            val totalPossible = (lastHost.toLong() - firstHost.toLong() + 1L)
            val out = mutableListOf<String>()

            if (totalPossible <= maxHosts) {
                var cur = firstHost
                while (cur <= lastHost) {
                    if (cur != ipInt) out.add(intToIpv4(cur))
                    cur++
                }
            } else {
                // Prioritize the immediate /24 surrounding localIp first, then expand outward
                val local24Net = ipInt and -256
                val local24Start = maxOf(firstHost, local24Net + 1)
                val local24End = minOf(lastHost, local24Net + 254)
                for (cur in local24Start..local24End) {
                    if (cur != ipInt) out.add(intToIpv4(cur))
                }
                var offset = 1
                while (out.size < maxHosts && (local24Start - offset >= firstHost || local24End + offset <= lastHost)) {
                    val up = local24End + offset
                    if (up <= lastHost && up != ipInt) out.add(intToIpv4(up))
                    if (out.size >= maxHosts) break
                    val down = local24Start - offset
                    if (down >= firstHost && down != ipInt) out.add(intToIpv4(down))
                    offset++
                }
            }
            return out
        }

        fun ipv4ToInt(ip: String): Int? {
            val parts = ip.trim().split('.')
            if (parts.size != 4) return null
            var result = 0
            for (p in parts) {
                val b = p.toIntOrNull() ?: return null
                if (b !in 0..255) return null
                result = (result shl 8) or b
            }
            return result
        }

        fun intToIpv4(ipInt: Int): String =
            "${(ipInt ushr 24) and 0xFF}.${(ipInt ushr 16) and 0xFF}.${(ipInt ushr 8) and 0xFF}.${ipInt and 0xFF}"
    }
}
