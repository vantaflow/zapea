package app.zapea.tv.lecture

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Vrai tant que la télé a un réseau. Suivi pendant toute la vie de l'application. */
fun suivreReseau(android: ConnectivityManager): StateFlow<Boolean> {
    val enLigne = MutableStateFlow(android.activeNetwork != null)
    android.registerDefaultNetworkCallback(
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                enLigne.value = true
            }

            override fun onLost(network: Network) {
                enLigne.value = false
            }
        },
    )
    return enLigne
}
