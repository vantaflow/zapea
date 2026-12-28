package app.zapea.tv.essai

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Timer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.schedule
import kotlin.concurrent.thread

private const val DELAI_MS = 5_000
private const val DUREE_MAX_MS = 60_000L
private const val LIGNE_MAX = 4_096
private const val LIGNES_MAX = 64
private const val CLIENTS_MAX = 4
private const val ATTENTE_MAX = 8

/**
 * Petit serveur des vidéos d'essai, dans l'application et pour elle seule : il n'écoute que sur la box.
 * `/essais/<nom>` rend un fichier, `/ailleurs/<nom>` redirige vers l'adresse donnée par [rediriger].
 */
class ServeurEssai(
    private val lire: (String) -> ByteArray?,
    private val rediriger: (String) -> String? = { null },
    tls: SSLContext? = null,
    /** Un client encore là après ce temps est coupé. */
    private val dureeMaxMs: Long = DUREE_MAX_MS,
    /** Réponse fabriquée pour une adresse complète, avant toute autre règle. */
    private val dynamique: (String) -> ReponseEssai? = { null },
) : Closeable {
    private val boucle = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))
    private val ecoute: ServerSocket =
        tls?.serverSocketFactory?.createServerSocket(0, CLIENTS_MAX, boucle) ?: ServerSocket(0, CLIENTS_MAX, boucle)
    private val clients =
        ThreadPoolExecutor(CLIENTS_MAX, CLIENTS_MAX, 0, TimeUnit.SECONDS, ArrayBlockingQueue(ATTENTE_MAX))
    private val ouverts = ConcurrentHashMap.newKeySet<Socket>()
    private val minuterie = Timer(true)
    private val recues = AtomicInteger()

    /** Morceaux demandés, dans l'ordre : ce que contient chaque en-tête « Range ». */
    val plages: MutableList<String> = CopyOnWriteArrayList()

    val port: Int get() = ecoute.localPort
    val adresseLocale: InetAddress get() = ecoute.inetAddress

    /** Demandes HTTP réellement reçues : zéro quand le certificat a été refusé. */
    val demandes: Int get() = recues.get()

    init {
        thread(isDaemon = true, name = "serveur-essai") {
            try {
                while (true) accueillir(ecoute.accept())
            } catch (_: IOException) {
                // Fermeture demandée.
            }
        }
    }

    override fun close() {
        ecoute.close()
        clients.shutdownNow()
        minuterie.cancel()
        ouverts.forEach { it.close() }
    }

    /** Un client trop lent est coupé, un client de trop est refusé : aucun ne peut occuper le serveur. */
    private fun accueillir(client: Socket) {
        ouverts += client
        try {
            clients.execute { servir(client) }
            minuterie.schedule(dureeMaxMs) { client.close() }
        } catch (_: RejectedExecutionException) {
            abandonner(client)
        } catch (_: IllegalStateException) {
            // Minuterie arrêtée : le serveur se ferme.
            abandonner(client)
        }
    }

    private fun abandonner(client: Socket) {
        ouverts -= client
        client.close()
    }

    private fun servir(client: Socket) {
        try {
            client.use {
                it.soTimeout = DELAI_MS
                repondre(BufferedInputStream(it.getInputStream()), it.getOutputStream())
            }
        } catch (_: IOException) {
            // Client parti, trop lent, ou certificat refusé par le lecteur.
        } finally {
            ouverts -= client
        }
    }

    private fun repondre(
        entree: InputStream,
        sortie: OutputStream,
    ) {
        val demande = entree.ligne()
        recues.incrementAndGet()
        val enTetes = generateSequence { entree.ligne() }.take(LIGNES_MAX).takeWhile { it.isNotEmpty() }.toList()
        enTetes.valeur("Range")?.let { plages += it }
        val mots = demande.split(' ')
        if (mots.size != 3 || mots[0] != "GET") return sortie.entete("400 Bad Request")
        dynamique(mots[1])?.let { return sortie.reponse(it) }
        val chemin = mots[1].substringBefore('?')
        val nom = chemin.substringAfterLast('/')
        val fichier = lire(nom)
        when {
            fichier == null -> sortie.entete("404 Not Found")
            chemin == "/essais/$nom" -> sortie.fichier(fichier, nom, enTetes.plage())
            chemin == "/ailleurs/$nom" -> sortie.entete("302 Found", "Location: ${rediriger(nom)}")
            else -> sortie.entete("404 Not Found")
        }
    }
}

/** [longueur] peut mentir, pour imiter une réponse coupée. */
class ReponseEssai(
    val etat: String = "200 OK",
    val corps: InputStream = ByteArray(0).inputStream(),
    val longueur: Long? = null,
    val vers: String? = null,
)

/** Certificat et clé d'essai, fabriqués à chaque construction, en DER. */
fun contexteTls(
    certificat: ByteArray,
    cle: ByteArray,
): SSLContext {
    val magasin = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
    val chaine = arrayOf(CertificateFactory.getInstance("X.509").generateCertificate(certificat.inputStream()))
    val privee = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(cle))
    magasin.setKeyEntry("essai", privee, CharArray(0), chaine)
    val cles = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
    cles.init(magasin, CharArray(0))
    return SSLContext.getInstance("TLS").apply { init(cles.keyManagers, null, null) }
}

private fun InputStream.ligne(): String {
    val texte = StringBuilder()
    while (true) {
        val c = read()
        if (c < 0) throw IOException("demande coupée")
        if (c == '\n'.code) return texte.removeSuffix("\r").toString()
        if (texte.length >= LIGNE_MAX) throw IOException("ligne trop longue")
        texte.append(c.toChar())
    }
}

private fun List<String>.valeur(nom: String): String? =
    firstOrNull { it.startsWith("$nom:", ignoreCase = true) }?.substringAfter(':')?.trim()

private fun List<String>.plage(): Pair<Int, Int?>? {
    val bornes = valeur("Range")?.let { Regex("bytes=(\\d{1,9})-(\\d{0,9})").matchEntire(it) } ?: return null
    return bornes.groupValues[1].toInt() to bornes.groupValues[2].toIntOrNull()
}

private fun OutputStream.entete(
    etat: String,
    vararg lignes: String,
) {
    val tout = listOf("HTTP/1.1 $etat", *lignes, "Connection: close")
    write(tout.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray())
}

private fun OutputStream.reponse(reponse: ReponseEssai) {
    val lignes = listOfNotNull(reponse.longueur?.let { "Content-Length: $it" }, reponse.vers?.let { "Location: $it" })
    entete(reponse.etat, *lignes.toTypedArray())
    reponse.corps.use { it.copyTo(this) }
}

private fun OutputStream.fichier(
    contenu: ByteArray,
    nom: String,
    plage: Pair<Int, Int?>?,
) {
    val debut = plage?.first ?: 0
    val fin = minOf(plage?.second ?: contenu.lastIndex, contenu.lastIndex)
    if (debut > fin) return entete("416 Range Not Satisfiable", "Content-Range: bytes */${contenu.size}")
    val type = if (nom.endsWith(".ts")) "video/mp2t" else "video/x-matroska"
    val communs = arrayOf("Content-Type: $type", "Content-Length: ${fin - debut + 1}", "Accept-Ranges: bytes")
    if (plage == null) {
        entete("200 OK", *communs)
    } else {
        entete("206 Partial Content", *communs, "Content-Range: bytes $debut-$fin/${contenu.size}")
    }
    write(contenu, debut, fin - debut + 1)
}
