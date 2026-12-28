package app.zapea.tv.saisie

import android.content.res.AssetManager
import android.os.SystemClock
import app.zapea.coeur.saisie.Carte
import app.zapea.coeur.saisie.adressesLocales
import app.zapea.coeur.saisie.codeAuHasard
import java.io.InputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException

class ContenuPage(
    val type: String,
    val octets: ByteArray,
)

/** Page fixe du téléphone. Seuls changent la langue, choisie parmi deux, et l'usage. */
class PageTelephone(
    private val ouvrir: (String) -> InputStream,
) {
    /** Nul si [chemin] n'est pas une partie de la page. */
    fun lire(
        chemin: String,
        langues: String?,
        usage: Usage = Usage.LISTE,
    ): ContenuPage? =
        when (chemin) {
            "/" -> {
                val langue = if (langues?.trim()?.startsWith("fr", ignoreCase = true) == true) "fr" else "en"
                val html = octets("page.html").decodeToString().replace(LANGUE, langue)
                ContenuPage("text/html; charset=utf-8", html.replace(USAGE, usage.name).toByteArray())
            }
            "/page.css" -> ContenuPage("text/css; charset=utf-8", octets("page.css"))
            "/page.js" -> ContenuPage("text/javascript; charset=utf-8", octets("page.js"))
            else -> null
        }

    private fun octets(nom: String) = ouvrir(nom).use { it.readBytes() }

    private companion object {
        const val LANGUE = "LANGUE_DE_LA_PAGE"
        const val USAGE = "USAGE_DE_LA_PAGE"
    }
}

/** Ouvre la page de saisie sur le réseau de la maison, avec un nouveau code à chaque fois. */
class Telephone(
    private val adresses: () -> List<InetAddress>,
    private val page: PageTelephone,
    private val horloge: () -> Long = SystemClock::elapsedRealtime,
) {
    constructor(fichiers: AssetManager) : this(::adressesDeLAppareil, PageTelephone { fichiers.open("telephone/$it") })

    fun adresses(): List<InetAddress> = adresses.invoke()

    fun ouvrir(
        adresse: InetAddress,
        usage: Usage = Usage.LISTE,
    ) = ServeurTelephone(adresse, codeAuHasard(), horloge, page, usage = usage)
}

private fun adressesDeLAppareil(): List<InetAddress> =
    try {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        adressesLocales(
            interfaces.filterNot { it.isLoopback }.map {
                Carte(it.name, it.inetAddresses.toList(), it.isUp, it.isPointToPoint)
            },
        )
    } catch (_: SocketException) {
        emptyList()
    }
