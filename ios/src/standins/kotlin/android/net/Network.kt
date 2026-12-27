package android.net

import kotlin.concurrent.Volatile
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_uses_interface_type
import platform.darwin.dispatch_get_main_queue

object NetWatch {
    @Volatile var cellular = false
        private set

    fun start() {
        val monitor = nw_path_monitor_create()
        nw_path_monitor_set_update_handler(monitor) { path -> cellular = path != null && nw_path_uses_interface_type(path, nw_interface_type_cellular) }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
    }
}

class Network
class NetworkCapabilities {
    fun hasTransport(transport: Int): Boolean = transport == if (NetWatch.cellular) TRANSPORT_CELLULAR else TRANSPORT_WIFI
    fun hasCapability(capability: Int): Boolean = true

    companion object {
        const val TRANSPORT_CELLULAR = 0
        const val TRANSPORT_WIFI = 1
        const val TRANSPORT_ETHERNET = 3
        const val NET_CAPABILITY_INTERNET = 12
        const val NET_CAPABILITY_NOT_METERED = 11
    }
}

open class ConnectivityManager {
    val activeNetwork: Network? get() = Network()
    fun getNetworkCapabilities(network: Network?): NetworkCapabilities? = NetworkCapabilities()
    val isActiveNetworkMetered: Boolean get() = false
}
