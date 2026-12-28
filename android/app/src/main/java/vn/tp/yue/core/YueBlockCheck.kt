package vn.tp.yue.core

import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Distinguishes ISP DNS poisoning from a down server by checking whether the system resolver
 * returned no address or a bogus/private IPv4 while DoH returns a real public IPv4.
 */
object YueBlockCheck {

    const val UNKNOWN = 0
    const val SAME = 1
    const val DNS_BLOCKED = 2

    private const val CACHE_TTL_MS = 5L * 60L * 1000L
    private val dnsCache = ConcurrentHashMap<String, Pair<Boolean, Long>>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val exec by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "YueBlockCheck").apply { isDaemon = true } }
    }

    /** Non-blocking DNS precheck suitable for calling from WebView's IO thread. */
    fun precheckAsync(host: String, onPoisoned: () -> Unit) {
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty() || '.' !in key) return
        val now = System.currentTimeMillis()
        dnsCache[key]?.let { (cached, ts) ->
            if (now - ts < CACHE_TTL_MS) {
                if (cached) onPoisoned()
                return
            }
        }
        if (!inFlight.add(key)) return
        exec.execute {
            try {
                if (isSystemDnsPoisoned(key)) onPoisoned()
            } finally {
                inFlight.remove(key)
            }
        }
    }

    fun isBogusIpv4(ip: String?): Boolean {
        if (ip == null) return true
        val p = ip.split('.')
        if (p.size != 4) return false
        val a = p[0].toIntOrNull() ?: return false
        val b = p[1].toIntOrNull() ?: return false
        return a == 0 || a == 127 || a == 10 || (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) || (a == 100 && b in 64..127) || (a == 169 && b == 254)
    }

    /** Cached system-DNS check (5-min TTL): true only when system resolver returns NXDOMAIN or solely bogus IPv4s. */
    fun isSystemDnsPoisoned(host: String): Boolean {
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty() || '.' !in key) return false
        val now = System.currentTimeMillis()
        dnsCache[key]?.let { (cached, ts) ->
            if (now - ts < CACHE_TTL_MS) return cached
        }
        val poisoned = try {
            val addrs = InetAddress.getAllByName(key)
            if (addrs.isEmpty()) true
            else {
                var anyReal = false
                var anyV4 = false
                for (a in addrs) {
                    val ip = a.hostAddress.orEmpty()
                    if (ip.contains(':')) {
                        if (!a.isLoopbackAddress && !a.isAnyLocalAddress && !a.isLinkLocalAddress) anyReal = true
                    } else {
                        anyV4 = true
                        if (!isBogusIpv4(ip)) anyReal = true
                    }
                }
                !anyReal && anyV4
            }
        } catch (_: UnknownHostException) {
            true
        } catch (_: Exception) {
            false
        }
        if (dnsCache.size > 256) dnsCache.clear()
        dnsCache[key] = poisoned to now
        return poisoned
    }

    fun verdict(systemIps: List<String>?, dohIp: String?): Int {
        if (dohIp == null || isBogusIpv4(dohIp)) return UNKNOWN
        if (systemIps.isNullOrEmpty()) return DNS_BLOCKED
        var anyReal = false
        for (ip in systemIps) {
            if (ip == dohIp) return SAME
            if (!ip.contains(':') && !isBogusIpv4(ip)) anyReal = true
        }
        return if (anyReal) SAME else DNS_BLOCKED
    }

    fun worthChecking(webViewErrorCode: Int): Boolean = when (webViewErrorCode) {
        -2, -6, -8, -11, -1, -7 -> true
        else -> false
    }
}
