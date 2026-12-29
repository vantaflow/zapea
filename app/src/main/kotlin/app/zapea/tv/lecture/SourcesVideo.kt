package app.zapea.tv.lecture

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import app.zapea.coeur.listes.PROTOCOLES
import app.zapea.coeur.listes.REDIRECTIONS
import app.zapea.coeur.listes.REDIRECTIONS_MAX
import app.zapea.coeur.listes.redirectionPermise
import app.zapea.tv.BuildConfig
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private const val DELAI_MS = 8_000
private const val PARTIEL = 206
private const val SAUT_MAX = 8_000_000L

/** Dite à la place d'une taille inconnue. Personne ne la croit : elle dit seulement « ceci a une fin ». */
private const val TAILLE_SUPPOSEE = 1L shl 50

/**
 * Une par vidéo ouverte. La première adresse donne l'origine : une chaîne d'internet ne peut ensuite
 * envoyer la box vers la maison, ni par une redirection, ni par un morceau de vidéo. Pour un film, l'origine est
 * [origineListe] : venue d'internet, une liste ne peut pas non plus viser la maison directement (D-29).
 * [fichier] : film ou programme passé, où l'on voudra avancer.
 */
@OptIn(UnstableApi::class)
internal class SourcesVideo(
    adresse: String,
    private val resoudre: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    private val fichier: Boolean = false,
    origineListe: String? = null,
) : DataSource.Factory {
    private val origine by lazy { resoudre(URL(origineListe ?: adresse).host) }
    private val ouvertes = ConcurrentHashMap.newKeySet<HttpURLConnection>()

    @Volatile
    private var fermee = false

    /** Vrai si le serveur a répondu par une liste HLS, quelle que soit la fin de l'adresse demandée. */
    @Volatile
    var listeHls = false
        private set

    /**
     * Vrai si le serveur a renvoyé tout le fichier au lieu du morceau demandé, et que le relire pour avancer serait
     * trop long. Connu dès la première réponse, avant que le lecteur aille chercher la fin.
     */
    @Volatile
    var sansSauts = false
        private set

    /** Demander « tout, depuis le début » ne change rien à la réponse, mais dit si le serveur accepte les sauts. */
    val sonder: Boolean get() = fichier && !listeHls

    override fun createDataSource(): DataSource = SourceVideo(this)

    /**
     * Coupe tout de suite ce qui attend encore le serveur : le moteur vidéo le laisserait durer huit secondes,
     * et beaucoup de comptes n'admettent qu'une connexion. À appeler hors du fil principal.
     */
    fun fermer() {
        fermee = true
        ouvertes.forEach { it.disconnect() }
    }

    /**
     * Seule façon d'ouvrir une connexion : chaque redirection est contrôlée comme la première adresse. [plage] :
     * morceau demandé. [ouverte] reçoit chaque connexion dès sa création, donc même celle qui échoue ensuite : à
     * l'appelant de couper la dernière, puis de la faire [oublier].
     */
    fun connecter(
        adresse: String,
        entetes: Map<String, String> = emptyMap(),
        plage: String? = null,
        ouverte: (HttpURLConnection) -> Unit = {},
    ): HttpURLConnection {
        var url = URL(adresse)
        repeat(REDIRECTIONS_MAX + 1) {
            controler()
            verifier(url)
            val lien = url.openConnection() as HttpURLConnection
            ouverte(lien)
            suivre(lien)
            preparer(lien, entetes, plage)
            val code = lien.responseCode
            controler()
            if (code !in REDIRECTIONS) return lien
            val vers = lien.getHeaderField("Location") ?: throw IOException("redirection vide")
            lien.disconnect()
            oublier(lien)
            url = URL(url, vers)
        }
        throw IOException("trop de redirections")
    }

    private fun preparer(
        lien: HttpURLConnection,
        entetes: Map<String, String>,
        plage: String?,
    ) {
        lien.instanceFollowRedirects = false
        lien.connectTimeout = DELAI_MS
        lien.readTimeout = DELAI_MS
        lien.useCaches = false
        entetes.forEach { (nom, valeur) -> lien.setRequestProperty(nom, valeur) }
        // Sans cela, Android donnerait le modèle exact de la box.
        lien.setRequestProperty("User-Agent", "Zapea/${BuildConfig.VERSION_NAME}")
        lien.setRequestProperty("Accept-Encoding", "identity")
        if (plage != null) lien.setRequestProperty("Range", plage)
    }

    private fun suivre(connexion: HttpURLConnection) {
        ouvertes += connexion
        controler()
    }

    /** Fermée pendant qu'une connexion s'ouvrait : elle ne doit pas servir. */
    private fun controler() {
        if (fermee) throw InterruptedIOException()
    }

    fun oublier(connexion: HttpURLConnection) {
        ouvertes -= connexion
    }

    fun reconnaitre(connexion: HttpURLConnection) {
        val genre = connexion.contentType.orEmpty().lowercase()
        if ("mpegurl" in genre || connexion.url.path.endsWith(".m3u8", ignoreCase = true)) listeHls = true
    }

    /** Réponse entière, commencée au début. [annonce] : sa taille, négative si le serveur ne la dit pas. */
    fun juger(annonce: Long) {
        if (listeHls) return
        // Une chaîne sans taille annoncée est du direct : rien n'y change.
        if (annonce > SAUT_MAX || (annonce < 0 && fichier)) sansSauts = true
    }

    private fun verifier(url: URL) {
        // « \\ » est compris de deux façons selon les Android : le contrôle ne vaudrait rien.
        val douteuse = url.host.isEmpty() || '\\' in url.toString()
        if (url.protocol !in PROTOCOLES || douteuse) throw IOException("adresse refusée")
        if (!redirectionPermise(origine, resoudre(url.host))) throw IOException("adresse de la maison refusée")
    }
}

/** Lecture HTTP d'une vidéo : le lecteur fourni avec Media3 suit les redirections sans laisser les contrôler. */
@OptIn(UnstableApi::class)
private class SourceVideo(
    private val sources: SourcesVideo,
) : BaseDataSource(true) {
    private var connexion: HttpURLConnection? = null
    private var flux: InputStream? = null
    private var reste = C.LENGTH_UNSET.toLong()
    private var ouverte = false

    override fun open(demande: DataSpec): Long {
        transferInitializing(demande)
        val lien =
            sources.connecter(demande.uri.toString(), demande.httpRequestHeaders, plage(demande)) { connexion = it }
        val code = lien.responseCode
        if (code !in 200..299) {
            val vide = ByteArray(0)
            val entetes = lien.entetes()
            throw HttpDataSource.InvalidResponseCodeException(code, lien.responseMessage, null, entetes, demande, vide)
        }
        sources.reconnaitre(lien)
        val contenu = lien.inputStream
        flux = contenu
        // Un serveur qui ignore la position demandée renvoie tout depuis le début.
        val aSauter = if (code == PARTIEL) 0 else demande.position
        // Relire des gigaoctets pour les jeter n'aurait pas de fin : une nouvelle demande fera mieux.
        if (aSauter > SAUT_MAX) throw IOException("position ignorée par le serveur")
        sauter(contenu, aSauter)
        val annonce = lien.contentLengthLong
        val entiere = demande.length == C.LENGTH_UNSET.toLong()
        if (code != PARTIEL && entiere && demande.position == 0L) sources.juger(annonce)
        reste =
            when {
                !entiere -> demande.length
                annonce >= 0 -> maxOf(0, annonce - aSauter)
                else -> C.LENGTH_UNSET.toLong()
            }
        ouverte = true
        transferStarted(demande)
        return if (sources.sansSauts && entiere) tailleDite() else reste
    }

    /**
     * Serveur sans sauts. Une chaîne tait sa taille : le lecteur irait sinon chercher la durée à la fin du fichier, et
     * n'en reviendrait pas. Un film en dit toujours une, que [Extracteurs] lui cache : sans elle, il passerait pour du
     * direct, et sa reprise couperait la connexion pour en ouvrir une seconde.
     */
    private fun tailleDite(): Long =
        when {
            !sources.sonder -> C.LENGTH_UNSET.toLong()
            reste < 0 -> TAILLE_SUPPOSEE
            else -> reste
        }

    private fun plage(demande: DataSpec): String? {
        val longueur = demande.length
        val entiere = demande.position == 0L && longueur == C.LENGTH_UNSET.toLong()
        if (entiere && !sources.sonder) return null
        val fin = if (longueur == C.LENGTH_UNSET.toLong()) "" else "${demande.position + longueur - 1}"
        return "bytes=${demande.position}-$fin"
    }

    private fun sauter(
        contenu: InputStream,
        nombre: Long,
    ) {
        val tampon = ByteArray(8 * 1024)
        var manque = nombre
        while (manque > 0) {
            // Le lecteur demande l'arrêt ainsi ; sans cela, l'ancienne connexion durerait.
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            val lus = contenu.read(tampon, 0, minOf(manque, tampon.size.toLong()).toInt())
            if (lus < 0) throw EOFException()
            manque -= lus
        }
    }

    override fun read(
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int {
        if (longueur == 0) return 0
        if (reste == 0L) return C.RESULT_END_OF_INPUT
        val borne = if (reste < 0) longueur else minOf(longueur.toLong(), reste).toInt()
        val lus = flux?.read(tampon, debut, borne) ?: -1
        if (lus < 0) return C.RESULT_END_OF_INPUT
        if (reste > 0) reste -= lus
        bytesTransferred(lus)
        return lus
    }

    /** Adresse finale : les morceaux d'une liste HLS se calculent à partir d'elle. */
    override fun getUri(): Uri? = connexion?.let { Uri.parse(it.url.toString()) }

    override fun getResponseHeaders(): Map<String, List<String>> = connexion?.entetes().orEmpty()

    override fun close() {
        connexion?.let {
            it.disconnect()
            sources.oublier(it)
        }
        connexion = null
        flux = null
        if (ouverte) {
            ouverte = false
            transferEnded()
        }
    }
}

/** La ligne d'état y figure sans nom : elle n'est pas un en-tête. */
private fun HttpURLConnection.entetes(): Map<String, List<String>> {
    val recus: Map<String?, List<String>> = headerFields
    return recus.entries.mapNotNull { (nom, valeurs) -> nom?.let { it to valeurs } }.toMap()
}
