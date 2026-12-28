package app.zapea.tv.saisie

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.LIMITE_LISTE
import app.zapea.coeur.saisie.Demande
import app.zapea.coeur.saisie.Essai
import app.zapea.coeur.saisie.Fermeture
import app.zapea.coeur.saisie.Garde
import app.zapea.coeur.saisie.Refus
import app.zapea.coeur.saisie.VALIDITE_MS
import app.zapea.coeur.saisie.estLocale
import app.zapea.coeur.saisie.lireDemande
import app.zapea.coeur.saisie.lireFormulaire
import app.zapea.coeur.sauvegarde.SAUVEGARDE_MAX
import app.zapea.coeur.secrets.Acces
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

private const val CLIENTS_MAX = 4
private const val ATTENTE_MAX = 8
private const val FORMULAIRE_MAX = 16 * 1024L
private const val VIDAGE_MS = 1_000L
private const val MORCEAU = 32 * 1024
private const val OCTETS = "application/octet-stream"

/** À quoi sert la page ouverte : rien d'autre ne répond, même avec le bon code. */
enum class Usage(
    val voies: Set<String>,
) {
    LISTE(setOf("/code", "/liste", "/fichier")),
    RESTAURER(setOf("/code", "/restaurer")),
    SAUVEGARDER(setOf("/code", "/sauvegarde")),
}

class LimitesServeur(
    /** Première ligne, en-têtes et petit formulaire. */
    val demandeMs: Long = 10_000,
    val silenceMs: Int = 30_000,
    val fichierMs: Long = 600_000,
)

/** Liste reçue du téléphone. [flux] : contenu d'un fichier, lu directement depuis le réseau, jamais écrit ailleurs. */
class Envoi(
    val acces: Acces,
    val flux: InputStream? = null,
) {
    private val fin = CountDownLatch(1)
    private var reussi = false

    /** À appeler quand le fichier est traité : la réponse part alors vers le téléphone. */
    fun terminer(reussi: Boolean) {
        this.reussi = reussi
        fin.countDown()
    }

    internal fun attendre(delaiMs: Long): Boolean = fin.await(delaiMs, TimeUnit.MILLISECONDS) && reussi

    override fun toString(): String = "Envoi($acces)"
}

/** Sauvegarde attendue par le téléphone : ce qui est écrit dans [sortie] part aussitôt, sans fichier sur la télé. */
class Remise internal constructor(
    private val morceaux: SortieMorceaux,
) {
    private val fin = CountDownLatch(1)

    @Volatile
    private var reussi = false
    val sortie: OutputStream get() = morceaux

    /** Sans succès, la connexion est coupée avant la fin : le téléphone le sait. Seul le premier appel compte. */
    fun terminer(reussi: Boolean) {
        if (fin.count == 0L) return
        try {
            if (reussi) morceaux.finir()
            this.reussi = reussi
        } finally {
            fin.countDown()
        }
    }

    internal fun attendre(delaiMs: Long): Boolean = fin.await(delaiMs, TimeUnit.MILLISECONDS) && reussi
}

sealed interface EtatServeur {
    data object Attente : EtatServeur

    class Recu(
        val envoi: Envoi,
    ) : EtatServeur

    class Remet(
        val remise: Remise,
    ) : EtatServeur

    data class Ferme(
        val raison: Fermeture,
    ) : EtatServeur
}

/**
 * Page de saisie pour le téléphone, sur une seule adresse du réseau de la maison.
 * Un seul envoi, cinq codes faux au plus, dix minutes. Aucune réponse ne reprend ce qui a été reçu.
 */
class ServeurTelephone(
    adresse: InetAddress,
    code: String,
    horloge: () -> Long,
    private val page: PageTelephone,
    private val limites: LimitesServeur = LimitesServeur(),
    private val usage: Usage = Usage.LISTE,
) : Closeable {
    private val garde = Garde(code, horloge)
    private val ecoute = ServerSocket(0, CLIENTS_MAX, adresse)
    private val clients =
        ThreadPoolExecutor(CLIENTS_MAX, CLIENTS_MAX, 0, TimeUnit.SECONDS, ArrayBlockingQueue(ATTENTE_MAX))
    private val ouverts = ConcurrentHashMap.newKeySet<Socket>()
    private val minuterie = Timer(true)
    private val courant = MutableStateFlow<EtatServeur>(EtatServeur.Attente)
    private val hote = "${adresse.hostAddress}:${ecoute.localPort}"

    val etat: StateFlow<EtatServeur> = courant
    val url = "http://$hote/"
    val urlAvecCode = "$url#$code"

    init {
        minuterie.schedule(VALIDITE_MS) { finir(Fermeture.EXPIRE) }
        thread(isDaemon = true, name = "saisie-telephone") {
            try {
                while (true) accueillir(ecoute.accept())
            } catch (_: IOException) {
                // Fermeture demandée.
            }
        }
    }

    override fun close() {
        finir(Fermeture.QUITTE)
        clients.shutdownNow()
        minuterie.cancel()
        ouverts.forEach { it.close() }
    }

    /** Plus aucun nouveau téléphone ; un fichier déjà commencé continue. */
    private fun finir(raison: Fermeture) {
        garde.fermer(raison)
        ecoute.close()
        val fermeture = garde.fermeture() ?: raison
        if (fermeture != Fermeture.UTILISE) {
            courant.update { if (it == EtatServeur.Attente) EtatServeur.Ferme(fermeture) else it }
        }
    }

    private fun accueillir(client: Socket) {
        ouverts += client
        try {
            clients.execute { servir(client) }
        } catch (_: RejectedExecutionException) {
            ouverts -= client
            client.close()
        }
    }

    private fun servir(client: Socket) {
        try {
            client.use { Echange(it).repondre() }
        } catch (_: IOException) {
            // Téléphone parti, ou trop lent.
        } catch (_: InterruptedException) {
            // Fermeture demandée pendant l'attente de l'import.
        } catch (_: IllegalStateException) {
            // Minuterie arrêtée : le serveur se ferme.
        } finally {
            ouverts -= client
        }
    }

    private inner class Echange(
        private val client: Socket,
    ) {
        private val trop = AtomicBoolean(false)
        private var limite: TimerTask? = null
        private val entree = BufferedInputStream(client.getInputStream())
        private val sortie = client.getOutputStream()

        fun repondre() {
            limiter(limites.demandeMs)
            try {
                client.soTimeout = limites.silenceMs
                if (!estLocale(client.inetAddress) && !client.inetAddress.isLoopbackAddress) throw Refus(403)
                traiter(lireDemande(entree))
            } catch (e: Refus) {
                refuser(e.etat)
            } catch (_: SocketTimeoutException) {
                refuser(408)
            } finally {
                // Sinon, chaque connexion resterait en mémoire jusqu'à son échéance.
                limite?.cancel()
                minuterie.purge()
            }
        }

        /** Durée totale, et pas seulement entre deux octets : un client goutte à goutte est coupé. */
        private fun limiter(dureeMs: Long) {
            limite?.cancel()
            limite =
                minuterie.schedule(dureeMs) {
                    trop.set(true)
                    client.close()
                }
        }

        private fun traiter(demande: Demande) {
            if (!demande.vientDe(hote)) throw Refus(403)
            val contenu = page.lire(demande.chemin, demande.enTete("accept-language"), usage)
            when {
                contenu != null -> {
                    if (demande.methode != "GET") throw Refus(405)
                    sortie.reponse(200, contenu.type, contenu.octets)
                }
                demande.chemin !in usage.voies -> throw Refus(404)
                demande.methode != "POST" -> throw Refus(405)
                demande.chemin == "/code" -> verifierCode(demande)
                demande.chemin == "/liste" -> recevoirListe(demande)
                demande.chemin == "/sauvegarde" -> remettre(demande)
                else -> recevoirFichier(demande)
            }
        }

        /** Avant un gros envoi : le téléphone sait tout de suite si le code est faux. */
        private fun verifierCode(demande: Demande) {
            if (demande.longueur() != 0L) throw Refus(413)
            exigerCode(demande, consommer = false)
            sortie.reponse(200)
        }

        private fun recevoirListe(demande: Demande) {
            exigerType(demande, "application/x-www-form-urlencoded")
            val longueur = demande.longueur()
            if (longueur > FORMULAIRE_MAX) throw Refus(413)
            exigerCode(demande, consommer = false)
            val corps = FluxExact(entree, longueur).readBytes()
            val acces = lireFormulaire(String(corps, Charsets.ISO_8859_1)) ?: throw Refus(422)
            exigerCode(demande, consommer = true)
            // La réponse d'abord : l'écran suivant ferme le serveur.
            try {
                sortie.reponse(200)
                client.shutdownOutput()
            } finally {
                // Le code est usé : la liste compte, même si le téléphone est déjà parti.
                livrer(EtatServeur.Recu(Envoi(acces)))
            }
        }

        private fun recevoirFichier(demande: Demande) {
            exigerType(demande, OCTETS)
            val longueur = demande.longueur()
            if (longueur == 0L) throw Refus(422)
            val limite = if (usage == Usage.RESTAURER) SAUVEGARDE_MAX else LIMITE_LISTE
            if (longueur > limite) throw Refus(413)
            exigerCode(demande, consommer = true)
            limiter(limites.fichierMs)
            val envoi = Envoi(Acces.Fichier, FluxExact(entree, longueur))
            livrer(EtatServeur.Recu(envoi))
            sortie.reponse(if (envoi.attendre(limites.fichierMs)) 200 else 422)
        }

        /** Sa taille n'est pas connue d'avance : la sauvegarde part par morceaux, à mesure qu'elle est écrite. */
        private fun remettre(demande: Demande) {
            if (demande.longueur() != 0L) throw Refus(413)
            exigerCode(demande, consommer = true)
            limiter(limites.fichierMs)
            val morceaux = SortieMorceaux(sortie)
            val remise = Remise(morceaux)
            livrer(EtatServeur.Remet(remise))
            if (!remise.attendre(limites.fichierMs) && !morceaux.commencee) sortie.reponse(422)
        }

        private fun livrer(etat: EtatServeur) {
            courant.value = etat
            ecoute.close()
        }

        private fun exigerType(
            demande: Demande,
            type: String,
        ) {
            if (demande.enTete("content-type")?.substringBefore(';')?.trim() != type) throw Refus(415)
        }

        private fun exigerCode(
            demande: Demande,
            consommer: Boolean,
        ) {
            when (garde.essayer(demande.enTete("x-code"), consommer)) {
                Essai.BON -> return
                Essai.FERME -> throw Refus(410)
                Essai.FAUX -> {
                    // À la cinquième erreur, le port se ferme avant même la réponse.
                    garde.fermeture()?.let(::finir)
                    throw Refus(403)
                }
            }
        }

        private fun refuser(etat: Int) {
            if (trop.get()) return
            sortie.reponse(etat)
            client.shutdownOutput()
            vider()
        }

        /** Lit un peu du reste : sans cela, certains téléphones perdent la réponse. */
        private fun vider() {
            limiter(VIDAGE_MS)
            val tampon = ByteArray(8 * 1024)
            while (entree.read(tampon) >= 0) Unit
        }
    }
}

/** Exactement [reste] octets. Le fermer ne coupe pas la connexion : il faut encore répondre. */
private class FluxExact(
    private val flux: InputStream,
    private var reste: Long,
) : InputStream() {
    override fun read(): Int {
        val un = ByteArray(1)
        return if (read(un, 0, 1) < 0) -1 else un[0].toInt() and 0xff
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (reste == 0L) return -1
        val lus = flux.read(b, off, minOf(len.toLong(), reste).toInt())
        if (lus < 0) throw EchecLecture(CauseEchec.COUPEE)
        reste -= lus
        return lus
    }
}

/** Réponse par morceaux. Le dernier, vide, ne part qu'avec [finir] : sans lui, le téléphone refuse le tout. */
internal class SortieMorceaux(
    private val flux: OutputStream,
) : OutputStream() {
    private val tampon = ByteArray(MORCEAU)
    private var taille = 0

    @Volatile
    var commencee = false
        private set

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        var fait = 0
        while (fait < len) {
            val morceau = minOf(MORCEAU - taille, len - fait)
            b.copyInto(tampon, taille, off + fait, off + fait + morceau)
            taille += morceau
            fait += morceau
            if (taille == MORCEAU) envoyer()
        }
    }

    fun finir() {
        envoyer()
        flux.write("0\r\n\r\n".toByteArray())
        flux.flush()
    }

    private fun envoyer() {
        if (!commencee) flux.write(enTetes(200, OCTETS, "Transfer-Encoding: chunked"))
        commencee = true
        if (taille == 0) return
        flux.write("${taille.toString(16)}\r\n".toByteArray())
        flux.write(tampon, 0, taille)
        flux.write("\r\n".toByteArray())
        taille = 0
    }
}

private const val REGLES_PAGE =
    "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; " +
        "form-action 'none'; base-uri 'none'; frame-ancestors 'none'"

private fun OutputStream.reponse(
    etat: Int,
    type: String = "text/plain; charset=utf-8",
    corps: ByteArray = ByteArray(0),
) {
    write(enTetes(etat, type, "Content-Length: ${corps.size}") + corps)
    flush()
}

private fun enTetes(
    etat: Int,
    type: String,
    longueur: String,
): ByteArray {
    val lignes =
        listOf(
            "HTTP/1.1 $etat ${if (etat == 200) "OK" else "Refus"}",
            "Content-Type: $type",
            longueur,
            "Connection: close",
            "Cache-Control: no-store",
            "X-Content-Type-Options: nosniff",
            "X-Frame-Options: DENY",
            "Referrer-Policy: same-origin",
            "Content-Security-Policy: $REGLES_PAGE",
        )
    return lignes.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray()
}
