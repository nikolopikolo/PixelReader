package com.pixelreader.mobile.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import com.pixelreader.shared.model.WatchDeviceInfo
import com.pixelreader.shared.protocol.TransferConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

class NsdDiscoveryManager(private val context: Context) {
    private val tag = "NsdDiscoveryManager"
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val apiClient = WatchApiClient(context)

    private var multicastLock: WifiManager.MulticastLock? = null

    private val _discoveredDevices = MutableStateFlow<List<WatchDeviceInfo>>(emptyList())
    val discoveredDevices: StateFlow<List<WatchDeviceInfo>> = _discoveredDevices.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _isSubnetScanning = MutableStateFlow(false)
    val isSubnetScanning: StateFlow<Boolean> = _isSubnetScanning.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var subnetScanJob: Job? = null

    fun startDiscovery() {
        startNsdDiscovery()
        startSubnetScan()
    }

    private fun startNsdDiscovery() {
        if (_isDiscovering.value || nsdManager == null) return

        try {
            multicastLock = wifiManager?.createMulticastLock("PixelReaderMobileMulticast")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (_: Exception) {
        }

        discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.d(tag, "NSD discovery started: $regType")
                _isDiscovering.value = true
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains("pixelreader", ignoreCase = true)) {
                    resolveService(service)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                _discoveredDevices.value = _discoveredDevices.value.filter {
                    it.deviceName != service.serviceName
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _isDiscovering.value = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(tag, "Start discovery failed: $errorCode")
                stopNsdDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.e(tag, "Stop discovery failed: $errorCode")
            }
        }

        try {
            nsdManager.discoverServices(
                TransferConstants.NSD_SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                discoveryListener
            )
        } catch (e: Exception) {
            Log.e(tag, "Failed to start NSD discovery", e)
            _isDiscovering.value = false
        }
    }

    /**
     * Fast parallel /24 Wi-Fi subnet probe on port 8990 (/status).
     * Ensures automatic Wi-Fi discovery works even when routers block mDNS/NSD multicast.
     */
    fun startSubnetScan() {
        subnetScanJob?.cancel()
        subnetScanJob = CoroutineScope(Dispatchers.IO).launch {
            _isSubnetScanning.value = true
            try {
                val localIp = getLocalWifiIpv4() ?: return@launch
                val prefix = localIp.substringBeforeLast('.')
                val probeClient = OkHttpClient.Builder()
                    .connectTimeout(350, TimeUnit.MILLISECONDS)
                    .readTimeout(600, TimeUnit.MILLISECONDS)
                    .build()

                coroutineScope {
                    val candidates = (1..254).map { hostByte ->
                        val targetIp = "$prefix.$hostByte"
                        async {
                            if (targetIp == localIp) return@async null
                            try {
                                val req = Request.Builder()
                                    .url("http://$targetIp:${TransferConstants.DEFAULT_PORT}${TransferConstants.ENDPOINT_STATUS}")
                                    .get()
                                    .build()
                                probeClient.newCall(req).execute().use { resp ->
                                    if (resp.isSuccessful) {
                                        val status = apiClient.getWatchStatus(targetIp, TransferConstants.DEFAULT_PORT).getOrNull()
                                        WatchDeviceInfo(
                                            deviceName = status?.deviceName ?: "Pixel Watch 3",
                                            host = targetIp,
                                            port = TransferConstants.DEFAULT_PORT,
                                            storageFreeBytes = status?.storageFreeBytes ?: 0L,
                                            storageTotalBytes = status?.storageTotalBytes ?: 0L,
                                            documentCount = status?.documentCount ?: 0
                                        )
                                    } else {
                                        null
                                    }
                                }
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }
                    val found = candidates.awaitAll().filterNotNull()
                    for (dev in found) {
                        addOrUpdateDevice(dev)
                    }
                }
            } catch (e: Exception) {
                Log.e(tag, "Subnet scan error", e)
            } finally {
                _isSubnetScanning.value = false
            }
        }
    }

    private fun getLocalWifiIpv4(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun addOrUpdateDevice(newDevice: WatchDeviceInfo) {
        val currentList = _discoveredDevices.value.toMutableList()
        val existingIdx = currentList.indexOfFirst { it.host == newDevice.host && it.port == newDevice.port }
        if (existingIdx >= 0) {
            currentList[existingIdx] = newDevice
        } else {
            currentList.add(newDevice)
        }
        _discoveredDevices.value = currentList
    }

    private fun resolveService(serviceInfo: NsdServiceInfo) {
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.e(tag, "Resolve failed for ${serviceInfo.serviceName}: $errorCode")
            }

            override fun onServiceResolved(resolvedInfo: NsdServiceInfo) {
                val host: InetAddress = resolvedInfo.host ?: return
                val hostAddress = host.hostAddress ?: return
                val newDevice = WatchDeviceInfo(
                    deviceName = resolvedInfo.serviceName,
                    host = hostAddress,
                    port = resolvedInfo.port
                )
                addOrUpdateDevice(newDevice)
            }
        }

        try {
            nsdManager?.resolveService(serviceInfo, resolveListener)
        } catch (e: Exception) {
            Log.e(tag, "Failed to resolve service", e)
        }
    }

    private fun stopNsdDiscovery() {
        if (_isDiscovering.value) {
            try {
                discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) }
            } catch (_: Exception) {
            } finally {
                _isDiscovering.value = false
                discoveryListener = null
            }
        }
        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    fun stopDiscovery() {
        subnetScanJob?.cancel()
        _isSubnetScanning.value = false
        stopNsdDiscovery()
    }
}
