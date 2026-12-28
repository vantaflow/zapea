package app.zapea.coeur.listes

import java.net.Inet6Address
import java.net.InetAddress

/** Règles communes aux listes, aux guides, aux logos et aux vidéos. */
val PROTOCOLES = setOf("http", "https")
val REDIRECTIONS = setOf(301, 302, 303, 307, 308)
const val REDIRECTIONS_MAX = 5

/** Box elle-même, réseau de la maison ou de l'opérateur : rien qu'un serveur d'internet doive viser. */
fun estPrivee(adresse: InetAddress): Boolean {
    val octets = adresse.address.map { it.toInt() and 0xff }
    val uniqueLocale = adresse is Inet6Address && octets[0] and 0xfe == 0xfc
    val partagee = octets.size == 4 && octets[0] == 100 && octets[1] and 0xc0 == 64
    val connue = adresse.isLoopbackAddress || adresse.isLinkLocalAddress || adresse.isSiteLocalAddress
    return connue || adresse.isAnyLocalAddress || uniqueLocale || partagee
}

/** Vrai si un nom ne mène qu'à des appareils de la maison. */
fun estMaison(adresses: List<InetAddress>): Boolean = adresses.isNotEmpty() && adresses.all(::estPrivee)

/** Un serveur d'internet ne doit pas renvoyer la box vers la maison. Une adresse locale saisie reste permise. */
fun redirectionPermise(
    depart: List<InetAddress>,
    vers: List<InetAddress>,
): Boolean = estMaison(depart) || vers.none(::estPrivee)
