package app.zapea.coeur.listes

import java.net.Inet6Address
import java.net.InetAddress

/** Box elle-même, réseau de la maison ou de l'opérateur : rien qu'un serveur d'internet doive viser. */
fun estPrivee(adresse: InetAddress): Boolean {
    val octets = adresse.address.map { it.toInt() and 0xff }
    val uniqueLocale = adresse is Inet6Address && octets[0] and 0xfe == 0xfc
    val partagee = octets.size == 4 && octets[0] == 100 && octets[1] and 0xc0 == 64
    return adresse.isLoopbackAddress || adresse.isAnyLocalAddress || adresse.isLinkLocalAddress ||
        adresse.isSiteLocalAddress || uniqueLocale || partagee
}

/** Un serveur d'internet ne doit pas renvoyer la box vers la maison. Une adresse locale saisie reste permise. */
fun redirectionPermise(
    depart: List<InetAddress>,
    vers: List<InetAddress>,
): Boolean = depart.any(::estPrivee) || vers.none(::estPrivee)
