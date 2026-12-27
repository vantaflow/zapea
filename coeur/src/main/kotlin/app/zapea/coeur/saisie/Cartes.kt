package app.zapea.coeur.saisie

import java.net.Inet4Address
import java.net.InetAddress

/** Interface réseau de l'appareil. [directe] : liaison point à point, comme un VPN. */
class Carte(
    val nom: String,
    val adresses: List<InetAddress>,
    val active: Boolean = true,
    val directe: Boolean = false,
)

/** Du plus au moins probable : câble, wifi, autres, puis wifi direct. */
private val ORDRE = listOf("eth", "wlan", "", "p2p")

/** Adresses du réseau de la maison seulement : ni publiques, ni mobiles, ni VPN. */
fun adressesLocales(cartes: List<Carte>): List<InetAddress> =
    cartes
        .filter { it.active && !it.directe }
        .sortedBy { carte -> rang(carte.nom) }
        .flatMap { it.adresses }
        .filter { estLocale(it) }

/** Réseaux privés d'IPv4 : 10/8, 172.16/12 et 192.168/16. */
fun estLocale(adresse: InetAddress): Boolean = adresse is Inet4Address && adresse.isSiteLocalAddress

private fun rang(nom: String): Int {
    val connu = ORDRE.indexOfFirst { it.isNotEmpty() && nom.startsWith(it) }
    return if (connu < 0) ORDRE.indexOf("") else connu
}
