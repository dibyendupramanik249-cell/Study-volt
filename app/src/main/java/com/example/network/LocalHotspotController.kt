package com.example.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets

data class HotspotCredentials(
    val ssid: String,
    val passphrase: String,
    val ipAddress: String,
    val usingExistingHotspot: Boolean = false
)

sealed interface HotspotStartResult {
    data class Started(val credentials: HotspotCredentials) : HotspotStartResult
    data class Failed(
        val message: String,
        val requiresPermission: Boolean = false,
        val requiresLocationEnable: Boolean = false
    ) : HotspotStartResult
}

class LocalHotspotController(private val context: Context) {

    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    @Volatile private var baselineAddresses: Set<String> = emptySet()
    @Volatile private var baselineRecorded: Boolean = false

    fun hasRequiredPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.NEARBY_WIFI_DEVICES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun isLocationEnabledIfRequired(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            @Suppress("DEPRECATION")
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    @SuppressLint("MissingPermission")
    fun start(
        onResult: (HotspotStartResult) -> Unit,
        onStoppedUnexpectedly: () -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            val existingIp = findHotspotIpv4Address()
            if (existingIp != null) {
                onResult(
                    HotspotStartResult.Started(
                        HotspotCredentials(
                            ssid = "Active Device Hotspot",
                            passphrase = "Use system hotspot password",
                            ipAddress = existingIp,
                            usingExistingHotspot = true
                        )
                    )
                )
            } else {
                onResult(
                    HotspotStartResult.Failed(
                        "Local-Only Hotspot requires Android 8.0+ or manually turning on your phone's Portable Hotspot."
                    )
                )
            }
            return
        }

        if (!hasRequiredPermission()) {
            onResult(
                HotspotStartResult.Failed(
                    message = "Permission required to start a local-only hotspot.",
                    requiresPermission = true
                )
            )
            return
        }

        if (!isLocationEnabledIfRequired()) {
            onResult(
                HotspotStartResult.Failed(
                    message = "Android 8–12 requires Location Services turned ON to activate Local-Only Hotspot.",
                    requiresLocationEnable = true
                )
            )
            return
        }

        val manager = wifiManager
        if (manager == null) {
            onResult(HotspotStartResult.Failed("Wi-Fi hardware service is unavailable on this device."))
            return
        }

        stop()
        // Snapshot pre-existing STA Wi-Fi / LAN addresses so we never confuse wlan0
        // with the newly created Local-Only Hotspot AP interface.
        baselineAddresses = snapshotActiveIpv4Entries()
        baselineRecorded = true

        try {
            manager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(res: WifiManager.LocalOnlyHotspotReservation) {
                        reservation = res
                        val (ssid, passphrase) = extractCredentials(res)
                        val ip = findCurrentHotspotIpv4(requireDedicatedOrNew = true)
                            ?: findCurrentHotspotIpv4(requireDedicatedOrNew = false)
                            ?: "192.168.43.1"
                        onResult(
                            HotspotStartResult.Started(
                                HotspotCredentials(
                                    ssid = ssid,
                                    passphrase = passphrase,
                                    ipAddress = ip,
                                    usingExistingHotspot = false
                                )
                            )
                        )
                    }

                    override fun onStopped() {
                        reservation = null
                        baselineAddresses = emptySet()
                        baselineRecorded = false
                        onStoppedUnexpectedly()
                    }

                    override fun onFailed(reason: Int) {
                        reservation = null
                        baselineAddresses = emptySet()
                        baselineRecorded = false
                        if (reason == ERROR_INCOMPATIBLE_MODE) {
                            val existingIp = findHotspotIpv4Address()
                            if (existingIp != null) {
                                onResult(
                                    HotspotStartResult.Started(
                                        HotspotCredentials(
                                            ssid = "Phone Portable Hotspot (Active)",
                                            passphrase = "Use your system hotspot password",
                                            ipAddress = existingIp,
                                            usingExistingHotspot = true
                                        )
                                    )
                                )
                                return
                            }
                        }
                        val msg = when (reason) {
                            ERROR_NO_CHANNEL -> "No Wi-Fi hotspot channel is currently available."
                            ERROR_TETHERING_DISALLOWED -> "Hotspot is restricted by your device or carrier policy."
                            ERROR_INCOMPATIBLE_MODE -> "Turn off existing Wi-Fi tethering/hotspot or connect Windows directly to your active hotspot."
                            else -> "Could not start local-only hotspot (code $reason). You can also turn on your phone's Portable Hotspot and retry."
                        }
                        onResult(HotspotStartResult.Failed(msg))
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (se: SecurityException) {
            baselineAddresses = emptySet()
            baselineRecorded = false
            onResult(
                HotspotStartResult.Failed(
                    message = se.message ?: "Missing Wi-Fi permission for Local-Only Hotspot.",
                    requiresPermission = true
                )
            )
        } catch (t: Throwable) {
            baselineAddresses = emptySet()
            baselineRecorded = false
            onResult(HotspotStartResult.Failed("Failed to start hotspot: ${t.message ?: "Unknown error"}"))
        }
    }

    suspend fun waitForStableHotspotIpv4(
        fallbackIp: String,
        usingExistingHotspot: Boolean = false
    ): String {
        if (usingExistingHotspot) {
            repeat(6) {
                val detected = findHotspotIpv4Address()
                if (detected != null) return detected
                delay(250)
            }
            return fallbackIp
        }
        repeat(16) {
            val dedicated = findCurrentHotspotIpv4(requireDedicatedOrNew = true)
            if (dedicated != null) return dedicated
            delay(250)
        }
        return findCurrentHotspotIpv4(requireDedicatedOrNew = false) ?: fallbackIp
    }

    fun findCurrentHotspotIpv4(requireDedicatedOrNew: Boolean = false): String? {
        return findHotspotIpv4Address(
            baselineAddresses = baselineAddresses,
            baselineRecorded = baselineRecorded,
            requireDedicatedOrNew = requireDedicatedOrNew
        )
    }

    fun stop() {
        try {
            reservation?.close()
        } catch (_: Throwable) {
        } finally {
            reservation = null
            baselineAddresses = emptySet()
            baselineRecorded = false
        }
    }

    private fun extractCredentials(res: WifiManager.LocalOnlyHotspotReservation): Pair<String, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = res.softApConfiguration
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val wifiSsid = config.wifiSsid
                if (wifiSsid != null) {
                    String(wifiSsid.bytes, StandardCharsets.UTF_8).trim('"')
                } else {
                    @Suppress("DEPRECATION")
                    config.ssid ?: "PulseBeam_Hotspot"
                }
            } else {
                @Suppress("DEPRECATION")
                config.ssid ?: "PulseBeam_Hotspot"
            }
            val passphrase = config.passphrase ?: ""
            return ssid.ifBlank { "PulseBeam_Hotspot" } to passphrase
        } else {
            @Suppress("DEPRECATION")
            val wifiConfig = res.wifiConfiguration
            @Suppress("DEPRECATION")
            val ssid = wifiConfig?.SSID?.trim('"') ?: "PulseBeam_Hotspot"
            @Suppress("DEPRECATION")
            val pass = wifiConfig?.preSharedKey ?: ""
            return ssid to pass
        }
    }

    companion object {
        private fun isExcludedInterface(name: String): Boolean {
            return name.startsWith("rmnet") ||
                name.startsWith("r_rmnet") ||
                name.startsWith("ccmni") ||
                name.startsWith("pdp") ||
                name.startsWith("wwan") ||
                name.startsWith("tun") ||
                name.startsWith("ppp") ||
                name.startsWith("dummy") ||
                name.startsWith("v4-") ||
                name.startsWith("clat") ||
                name.startsWith("sit") ||
                name.startsWith("ip6tnl") ||
                name.startsWith("epdg")
        }

        private fun snapshotActiveIpv4Entries(): Set<String> {
            return try {
                val out = HashSet<String>()
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                for (iface in interfaces) {
                    if (!iface.isUp || iface.isLoopback) continue
                    val name = iface.name.lowercase()
                    if (isExcludedInterface(name)) continue
                    for (addr in iface.inetAddresses.toList()) {
                        if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                        val host = addr.hostAddress ?: continue
                        if (host.startsWith("169.254.")) continue
                        out.add("$name|$host")
                    }
                }
                out
            } catch (_: Throwable) {
                emptySet()
            }
        }

        /**
         * Strictly returns an IPv4 address on a local hotspot/AP interface (never IPv6 or APIPA).
         */
        fun findHotspotIpv4Address(): String? =
            findHotspotIpv4Address(
                baselineAddresses = emptySet(),
                baselineRecorded = false,
                requireDedicatedOrNew = false
            )

        fun findHotspotIpv4Address(
            baselineAddresses: Set<String>,
            baselineRecorded: Boolean,
            requireDedicatedOrNew: Boolean
        ): String? {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val candidates = mutableListOf<Pair<Int, String>>()

                for (iface in interfaces) {
                    if (!iface.isUp || iface.isLoopback) continue
                    val name = iface.name.lowercase()
                    // Never pick cellular, VPN, or virtual tunnel interfaces (e.g. 10.x.x.x mobile data IPs).
                    if (isExcludedInterface(name)) continue
                    val isApName = name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap")
                    val isSecondaryWlanOrP2p = (name.startsWith("wlan") && name != "wlan0") ||
                        name.contains("p2p")

                    for (addr in iface.inetAddresses.toList()) {
                        if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                        val host = addr.hostAddress ?: continue
                        if (host.startsWith("169.254.")) continue
                        val isNew = baselineRecorded && "$name|$host" !in baselineAddresses
                        val isKnownHotspotIp = host == "192.168.43.1" || host == "192.168.49.1"
                        val isSiteLocal = addr.isSiteLocalAddress

                        val priority = when {
                            isNew && (isApName || isSecondaryWlanOrP2p) && isSiteLocal -> 140
                            isNew && isKnownHotspotIp -> 135
                            isNew && isSiteLocal -> 130
                            isApName && isSiteLocal -> 100
                            isKnownHotspotIp -> 95
                            isSecondaryWlanOrP2p && isSiteLocal -> 90
                            requireDedicatedOrNew -> 0
                            (name.contains("wlan") || name.contains("wifi")) && host.startsWith("192.168.") -> 60
                            isSiteLocal && host.startsWith("192.168.") -> 55
                            name.contains("wlan") || name.contains("wifi") -> 40
                            else -> 0
                        }
                        if (priority > 0) {
                            candidates.add(priority to host)
                        }
                    }
                }
                candidates.maxByOrNull { it.first }?.second
            } catch (_: Throwable) {
                null
            }
        }
    }
}
