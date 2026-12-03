package com.irq.torrent.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.irq.torrent.diagnostics.NetworkDiagnosticInfo
import java.net.Inet4Address
import java.net.Inet6Address
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class NetworkConnectivityMonitor(
    context: Context,
    private val onNetworkChanged: (NetworkDiagnosticInfo, Boolean) -> Unit,
    private val onNetworkRestored: () -> Unit,
) {

  private val cm =
      context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

  private val _networkInfo = MutableStateFlow(snapshotCurrentNetwork())
  val networkInfo: StateFlow<NetworkDiagnosticInfo> = _networkInfo.asStateFlow()

  private var registered = false
  private var wasDisconnected = !_networkInfo.value.isConnected
  private var lastTransportLabel = _networkInfo.value.transportLabel

  private val callback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          val info = snapshotCurrentNetwork()
          val transportChanged = info.transportLabel != lastTransportLabel
          lastTransportLabel = info.transportLabel
          _networkInfo.value = info
          onNetworkChanged(info, transportChanged)
          if (wasDisconnected && info.isConnected) {
            wasDisconnected = false
            onNetworkRestored()
          }
        }

        override fun onLost(network: Network) {
          val info = snapshotCurrentNetwork()
          val transportChanged = info.transportLabel != lastTransportLabel
          lastTransportLabel = info.transportLabel
          _networkInfo.value = info
          wasDisconnected = !info.isConnected
          onNetworkChanged(info, transportChanged)
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities,
        ) {
          val info = snapshotCurrentNetwork()
          val transportChanged = info.transportLabel != lastTransportLabel
          lastTransportLabel = info.transportLabel
          _networkInfo.value = info
          onNetworkChanged(info, transportChanged)
        }
      }

  fun start() {
    if (registered) return
    val request =
        NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
    runCatching {
      cm.registerNetworkCallback(request, callback)
      registered = true
    }
    onNetworkChanged(_networkInfo.value, false)
  }

  fun stop() {
    if (!registered) return
    runCatching {
      cm.unregisterNetworkCallback(callback)
      registered = false
    }
  }

  fun snapshotCurrentNetwork(): NetworkDiagnosticInfo {
    val active = cm.activeNetwork
    val caps = if (active != null) cm.getNetworkCapabilities(active) else null
    val links = if (active != null) cm.getLinkProperties(active) else null

    val isConnected =
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
    val isEthernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
    val isMetered = cm.isActiveNetworkMetered

    val addresses = links?.linkAddresses?.map { it.address }.orEmpty()
    val hasIpv4 = addresses.any { it is Inet4Address && !it.isLoopbackAddress }
    val hasIpv6 = addresses.any { it is Inet6Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
    val routeAddressesKnown = links != null && addresses.isNotEmpty()

    val label =
        when {
          !isConnected && caps == null -> "Offline"
          isWifi -> "Wi-Fi"
          isEthernet -> "Ethernet"
          isCellular -> "Cellular"
          else -> "Network"
        }

    return NetworkDiagnosticInfo(
        isConnected = isConnected || caps != null,
        isWifi = isWifi,
        isMetered = isMetered,
        hasIpv4 = hasIpv4,
        hasIpv6 = hasIpv6,
        transportLabel = label,
        routeAddressesKnown = routeAddressesKnown,
    )
  }
}
