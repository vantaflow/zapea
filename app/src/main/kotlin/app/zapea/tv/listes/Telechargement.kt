package app.zapea.tv.listes

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.LIMITE_LISTE
import app.zapea.coeur.listes.certificatRefuse
import app.zapea.coeur.listes.ouvrirFlux
import app.zapea.tv.BuildConfig
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.net.UnknownHostException

private const val REDIRECTIONS_MAX = 5
private val REDIRECTIONS = setOf(301, 302, 303, 307, 308)

class Delais(
    val connexionMs: Int = 10_000,
    val silenceMs: Int = 30_000,
    val totalMs: Long = 600_000,
)

/** [adresses] : celle demandée, puis chaque redirection. */
class Recu(
    val flux: InputStream,
    val adresses: List<String>,
)

/**
 * Seul endroit de l'application qui télécharge. Toute panne devient un [EchecLecture] sans adresse ni message ;
 * son genre est noté dans le journal local.
 */
class Telechargement(
    private val noter: (String, Throwable?) -> Unit,
    private val limite: Long = LIMITE_LISTE,
    private val delais: Delais = Delais(),
) {
    suspend fun <T> lire(
        adresse: String,
        utiliser: suspend (Recu) -> T,
    ): T =
        try {
            withContext(Dispatchers.IO) { withTimeout(delais.totalMs) { suivre(adresse, utiliser) } }
        } catch (e: TimeoutCancellationException) {
            // Une annulation demandée par l'utilisateur, elle, continue son chemin.
            currentCoroutineContext().ensureActive()
            noter("Téléchargement trop long", e)
            throw EchecLecture(CauseEchec.SANS_REPONSE)
        }

    private suspend fun <T> suivre(
        depart: String,
        utiliser: suspend (Recu) -> T,
    ): T {
        val adresses = mutableListOf(depart.trim())
        while (true) {
            val connexion = protege { ouvrir(adresses.last()) }
            val resultat =
                avecAnnulation(connexion) {
                    val suite = protege { suite(connexion) }
                    if (suite != null) adresses += suite
                    if (suite == null) Resultat(utiliser(Recu(flux(connexion), adresses))) else null
                }
            if (resultat != null) return resultat.valeur
            if (adresses.size > REDIRECTIONS_MAX + 1) throw EchecLecture(CauseEchec.SERVEUR)
        }
    }

    /** Une lecture bloquée n'entend pas l'annulation : on ferme la connexion à sa place. */
    private suspend fun <T> avecAnnulation(
        connexion: HttpURLConnection,
        action: suspend () -> T,
    ): T =
        coroutineScope {
            val garde =
                launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        connexion.disconnect()
                    }
                }
            try {
                action()
            } finally {
                garde.cancel()
            }
        }

    private fun ouvrir(adresse: String): HttpURLConnection {
        val url = URL(adresse)
        // Revérifié à chaque redirection : jamais de fichier local ni d'archive.
        if (url.protocol !in setOf("http", "https") || url.host.isEmpty()) throw MalformedURLException()
        val connexion = url.openConnection() as HttpURLConnection
        connexion.instanceFollowRedirects = false
        connexion.connectTimeout = delais.connexionMs
        connexion.readTimeout = delais.silenceMs
        connexion.useCaches = false
        connexion.setRequestProperty("User-Agent", "Zapea/${BuildConfig.VERSION_NAME}")
        // Demandé nous-mêmes : la longueur annoncée reste alors comparable aux octets reçus.
        connexion.setRequestProperty("Accept-Encoding", "gzip")
        return connexion
    }

    /** Adresse suivante s'il y a une redirection, nul si le contenu est là. */
    private fun suite(connexion: HttpURLConnection): String? {
        val code = connexion.responseCode
        if (code in REDIRECTIONS) {
            val vers = connexion.getHeaderField("Location") ?: throw EchecLecture(CauseEchec.SERVEUR)
            return URL(connexion.url, vers).toString()
        }
        when (code) {
            in 200..299 -> Unit
            401, 403 -> throw EchecLecture(CauseEchec.REFUSE)
            404, 410 -> throw EchecLecture(CauseEchec.INTROUVABLE)
            else -> {
                noter("Réponse $code du serveur", null)
                throw EchecLecture(CauseEchec.SERVEUR)
            }
        }
        if (connexion.contentLengthLong > limite) throw EchecLecture(CauseEchec.TROP_GROS)
        return null
    }

    private suspend fun flux(connexion: HttpURLConnection): InputStream {
        val brut = protege { FluxReseau(connexion.inputStream, connexion.contentLengthLong) }
        return protege { ouvrirFlux(brut, limite) }
    }

    /** Traduit toute panne, y compris les erreurs d'exécution que certains Android laissent sortir. */
    private suspend fun <T> protege(action: () -> T): T =
        try {
            action()
        } catch (e: IOException) {
            throw traduire(e)
        } catch (e: RuntimeException) {
            throw traduire(e)
        }

    private suspend fun traduire(erreur: Exception): Exception {
        currentCoroutineContext().ensureActive()
        if (erreur is EchecLecture) return erreur
        noter("Téléchargement interrompu", erreur)
        return EchecLecture(causeReseau(erreur))
    }

    private inner class FluxReseau(
        flux: InputStream,
        private val annonce: Long,
    ) : FilterInputStream(flux) {
        private var recus = 0L

        override fun read(): Int {
            val un = ByteArray(1)
            return if (read(un, 0, 1) < 0) -1 else un[0].toInt() and 0xff
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            val lus =
                try {
                    super.read(b, off, len)
                } catch (e: IOException) {
                    throw interrompu(e)
                } catch (e: RuntimeException) {
                    throw interrompu(e)
                }
            if (lus < 0 && recus < annonce) throw EchecLecture(CauseEchec.COUPEE)
            recus += maxOf(lus, 0)
            return lus
        }

        private fun interrompu(erreur: Exception): EchecLecture {
            noter("Téléchargement coupé", erreur)
            return EchecLecture(if (certificatRefuse(erreur)) CauseEchec.CERTIFICAT else CauseEchec.COUPEE)
        }
    }
}

private class Resultat<T>(
    val valeur: T,
)

private fun causeReseau(erreur: Exception): CauseEchec =
    when {
        certificatRefuse(erreur) -> CauseEchec.CERTIFICAT
        erreur is MalformedURLException || erreur is IllegalArgumentException -> CauseEchec.ADRESSE_INVALIDE
        erreur is UnknownHostException -> CauseEchec.INTROUVABLE
        else -> CauseEchec.SANS_REPONSE
    }
