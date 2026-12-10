package dev.magnusv.venuslocal.core.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import java.net.Inet4Address

/** The phone's address on the current Wi-Fi (or Ethernet), used to scope discovery. */
class AndroidLocalNetwork(context: Context) : LocalNetwork {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    override fun localIpv4(): String? = ipv4()?.address?.hostAddress

    override fun prefixLength(): Int? = ipv4()?.prefixLength

    private fun ipv4() = connectivity.allLocalNetworks()
        .flatMap { connectivity.getLinkProperties(it)?.linkAddresses.orEmpty() }
        .firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }

    private fun ConnectivityManager.allLocalNetworks() = allNetworks.filter { network ->
        getNetworkCapabilities(network)?.let {
            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } == true
    }
}
