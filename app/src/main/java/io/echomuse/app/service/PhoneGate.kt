package io.echomuse.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional Bluetooth presence gate: verifies that a configured owner phone MAC address
 * is actively connected over A2DP Sink (11), AVRCP Controller (12), HFP Client (16),
 * or ACL link. Fails open when disabled or address is blank; never crashes if Bluetooth
 * hardware or permissions are unavailable.
 */
object PhoneGate {
    const val PROFILE_A2DP_SINK = 11
    const val PROFILE_AVRCP_CONTROLLER = 12
    const val PROFILE_HEADSET_CLIENT = 16

    private val MONITORED_PROFILES = intArrayOf(
        PROFILE_A2DP_SINK,
        PROFILE_AVRCP_CONTROLLER,
        PROFILE_HEADSET_CLIENT,
    )

    private val proxies = ConcurrentHashMap<Int, BluetoothProfile>()
    private val bindingStarted = ConcurrentHashMap<Int, Boolean>()

    fun isAllowed(context: Context, enabled: Boolean, phoneGateAddress: String): Boolean {
        if (!enabled) return true
        val normalized = phoneGateAddress.trim().uppercase(Locale.US)
        if (normalized.isEmpty()) return true
        return isPhoneConnected(context, normalized)
    }

    @SuppressLint("MissingPermission")
    fun isPhoneConnected(context: Context, phoneGateAddress: String): Boolean {
        val normalized = phoneGateAddress.trim().uppercase(Locale.US)
        if (normalized.isEmpty()) return false
        if (!hasBluetoothPermission(context)) return false
        val adapter = getAdapter(context) ?: return false
        return try {
            if (!adapter.isEnabled) return false

            ensureProxiesBound(context.applicationContext, adapter)

            for (profile in MONITORED_PROFILES) {
                val proxy = proxies[profile] ?: continue
                val matched = runCatching {
                    proxy.connectedDevices.any { dev ->
                        dev.address.equals(normalized, ignoreCase = true)
                    }
                }.getOrDefault(false)
                if (matched) return true
            }

            val bondedMatch = runCatching {
                adapter.bondedDevices?.firstOrNull { dev ->
                    dev.address.equals(normalized, ignoreCase = true)
                }
            }.getOrNull()

            if (bondedMatch != null && isDeviceAclConnected(bondedMatch)) {
                return true
            }

            if (BluetoothAdapter.checkBluetoothAddress(normalized)) {
                val remote = runCatching { adapter.getRemoteDevice(normalized) }.getOrNull()
                if (remote != null && isDeviceAclConnected(remote)) {
                    return true
                }
            }

            false
        } catch (_: Throwable) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun listBondedDevices(context: Context): List<Pair<String, String>> {
        if (!hasBluetoothPermission(context)) return emptyList()
        val adapter = getAdapter(context) ?: return emptyList()
        return runCatching {
            adapter.bondedDevices
                .orEmpty()
                .map { dev ->
                    val addr = dev.address.orEmpty().uppercase(Locale.US)
                    val name = dev.name.orEmpty().ifBlank { addr }
                    addr to name
                }
                .filter { it.first.isNotEmpty() }
                .sortedBy { it.second.lowercase(Locale.US) }
        }.getOrDefault(emptyList())
    }

    private fun getAdapter(context: Context): BluetoothAdapter? =
        runCatching {
            val manager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            manager?.adapter
        }.getOrNull()

    private fun hasBluetoothPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return runCatching {
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    private fun ensureProxiesBound(appContext: Context, adapter: BluetoothAdapter) {
        for (profile in MONITORED_PROFILES) {
            if (proxies.containsKey(profile)) continue
            if (bindingStarted.putIfAbsent(profile, true) != null) continue
            runCatching {
                adapter.getProfileProxy(
                    appContext,
                    object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                            proxies[p] = proxy
                        }

                        override fun onServiceDisconnected(p: Int) {
                            proxies.remove(p)
                            bindingStarted.remove(p)
                        }
                    },
                    profile,
                )
            }.onFailure {
                bindingStarted.remove(profile)
            }
        }
    }

    private fun isDeviceAclConnected(device: BluetoothDevice): Boolean =
        runCatching {
            val method = device.javaClass.getMethod("isConnected")
            (method.invoke(device) as? Boolean) == true
        }.getOrDefault(false)
}
