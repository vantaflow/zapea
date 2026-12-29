package app.zapea.tv.enregistrement

import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.PAQUET
import app.zapea.coeur.enregistrement.PARTIE_MAX
import app.zapea.coeur.enregistrement.PLACE_GARDEE
import app.zapea.coeur.enregistrement.nomPartie
import app.zapea.tv.lecture.VideoEcrite
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Octets écrits entre deux contrôles de la place libre. */
private const val CONTROLE = 8_000_000L

/** Le plus qu'une coupure de courant puisse faire perdre. */
private const val GARANTIE_MS = 10_000L

/** Retard sur le direct : de quoi remplir l'avance du lecteur. */
private const val RETARD_MS = 4_000L
private const val ENTRE_REPERES_MS = 200L

/** Bien plus que n'en font des coupures ou des publicités : au-delà, le flux n'est fait que de ruptures. */
private const val COUTURES_MAX = 20_000

/** L'enregistrement ne peut pas continuer. Ce qui est déjà écrit reste lisible. */
class ArretEcriture(
    val raison: CauseFin,
    erreur: Throwable? = null,
) : Exception(erreur)

/** Où en est l'écriture, à garder en base. */
data class EtatEcriture(
    val parties: Int = 0,
    val octets: Long = 0,
    val coutures: List<Long> = emptyList(),
)

/** Parties mises bout à bout. Une seule tâche en ajoute, d'autres peuvent lire en même temps. */
private class Parties {
    private class Rangee(
        val partie: Partie,
        val debut: Long,
    )

    @Volatile
    private var rangees = emptyList<Rangee>()

    val nombre: Int get() = rangees.size
    val derniere: Partie? get() = rangees.lastOrNull()?.partie

    fun ajouter(
        partie: Partie,
        debut: Long,
    ) {
        rangees = rangees + Rangee(partie, debut)
    }

    /** L'appelant sait que ces octets sont écrits. Peut en rendre moins, à la fin d'une partie. */
    fun lire(
        position: Long,
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int {
        val rangees = rangees
        val rang = rangees.indexOfLast { it.debut <= position }
        val fin = rangees.getOrNull(rang + 1)?.debut ?: Long.MAX_VALUE
        val rangee = rangees[rang]
        val nombre = minOf(longueur.toLong(), fin - position).toInt()
        val lus = rangee.partie.lire(position - rangee.debut, tampon, debut, nombre)
        if (lus <= 0) throw IOException("fichier plus court que prévu")
        return lus
    }

    fun fermer() = rangees.forEach { it.partie.close() }
}

/** Première couture après [depart], les coutures étant dans l'ordre. */
private fun List<Long>.apres(depart: Long): Long? {
    val rang = binarySearch(depart)
    return getOrNull(if (rang >= 0) rang + 1 else -rang - 1)
}

/**
 * Écrit des paquets entiers dans des parties de [partieMax] octets au plus, et les donne à lire aussitôt. Une seule
 * tâche écrit. [nom] vient de `nomEnregistrement`. Tout ce qui empêche d'écrire devient un [ArretEcriture].
 */
class Ecriture(
    private val dossier: Dossier,
    private val nom: String,
    private val partieMax: Long = PARTIE_MAX,
    private val placeGardee: Long = PLACE_GARDEE,
    private val horloge: () -> Long,
) : VideoEcrite,
    Closeable {
    private class Repere(
        val heure: Long,
        val position: Long,
    )

    private val parties = Parties()

    /** Protège tout ce qui suit, jusqu'à la ligne vide. */
    private val verrou = ReentrantLock()
    private val change = verrou.newCondition()
    private val coutures = mutableListOf<Long>()
    private val reperes = ArrayDeque<Repere>()
    private var total = 0L
    private var finie = false

    private var aCoudre = false
    private var depuisControle = 0L
    private var garantieA = 0L

    init {
        require(partieMax >= PAQUET && partieMax % PAQUET == 0L)
    }

    fun etat(): EtatEcriture = verrou.withLock { EtatEcriture(parties.nombre, total, coutures.toList()) }

    /** [longueur] : un nombre entier de paquets. */
    fun ecrire(
        octets: ByteArray,
        debut: Int,
        longueur: Int,
    ) = essayer {
        var fait = 0
        while (fait < longueur) {
            val partie = partieLibre()
            val nombre = minOf((longueur - fait).toLong(), partieMax - partie.taille).toInt()
            partie.ecrire(octets, debut + fait, nombre)
            publier(nombre)
            fait += nombre
            depuisControle += nombre
            if (depuisControle >= CONTROLE) controlerPlace(partie)
            val heure = horloge()
            if (heure - garantieA >= GARANTIE_MS) {
                partie.garantir()
                garantieA = heure
            }
        }
    }

    /** Ce qui s'écrira ensuite ne continue pas ce qui précède. Sans suite, il n'y a pas de couture. */
    fun coudre() {
        aCoudre = true
    }

    /** Plus rien ne sera écrit. Dit aux lecteurs avant tout le reste, qui peut échouer. */
    fun finir() {
        terminer()
        essayer { parties.derniere?.garantir() }
    }

    /** Ferme aussi ce que les lecteurs lisent encore. */
    override fun close() {
        terminer()
        parties.fermer()
    }

    override fun lire(
        depart: Long,
        position: Long,
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int {
        if (longueur == 0) return 0
        val lisibles = attendre(depart, position)
        if (lisibles <= 0) return -1
        return parties.lire(position, tampon, debut, minOf(longueur.toLong(), lisibles).toInt())
    }

    override fun direct(): Long =
        verrou.withLock { maxOf(reperes.firstOrNull()?.position ?: 0, coutures.lastOrNull() ?: 0) }

    override fun suiteDe(depart: Long): Long? = verrou.withLock { coutures.apres(depart) }

    /** Octets à lire d'un trait depuis [position]. Zéro : fin, ou couture. */
    private fun attendre(
        depart: Long,
        position: Long,
    ): Long =
        try {
            verrou.withLock {
                while (position >= total && !finie) change.await()
                (coutures.apres(depart) ?: total) - position
            }
        } catch (_: InterruptedException) {
            throw InterruptedIOException()
        }

    /** La partie en cours, ou une nouvelle si elle est pleine. */
    private fun partieLibre(): Partie {
        if (verrou.withLock { finie }) throw IOException("écriture finie")
        val derniere = parties.derniere
        if (derniere != null && derniere.taille < partieMax) return derniere
        derniere?.garantir()
        val nouvelle = dossier.creer(nomPartie(nom, parties.nombre + 1))
        // Avant tout contrôle : elle sera fermée avec les autres, même refusée.
        verrou.withLock { parties.ajouter(nouvelle, total) }
        controlerPlace(nouvelle)
        return nouvelle
    }

    private fun controlerPlace(partie: Partie) {
        depuisControle = 0
        if (partie.placeLibre() < placeGardee) throw ArretEcriture(CauseFin.PLACE)
    }

    private fun publier(nombre: Int) =
        verrou.withLock {
            if (aCoudre && total > 0) {
                if (coutures.size == COUTURES_MAX) throw ArretEcriture(CauseFin.FORMAT)
                coutures += total
            }
            aCoudre = false
            noterHeure(horloge())
            total += nombre
            change.signalAll()
        }

    /** Garde l'endroit écrit [RETARD_MS] avant la dernière écriture, et ce qu'il faut pour connaître les suivants. */
    private fun noterHeure(heure: Long) {
        val dernier = reperes.lastOrNull()
        if (dernier == null || heure - dernier.heure >= ENTRE_REPERES_MS) reperes.addLast(Repere(heure, total))
        while (reperes.size > 1 && reperes[1].heure <= heure - RETARD_MS) reperes.removeFirst()
    }

    private fun terminer() =
        verrou.withLock {
            finie = true
            change.signalAll()
        }

    private fun essayer(action: () -> Unit) {
        try {
            action()
        } catch (e: IOException) {
            throw ArretEcriture(raison(), e)
        }
    }

    private fun raison(): CauseFin =
        when {
            !dossier.present() -> CauseFin.SUPPORT
            placeEpuisee() -> CauseFin.PLACE
            else -> CauseFin.ECRITURE
        }

    private fun placeEpuisee(): Boolean =
        try {
            parties.derniere?.let { it.placeLibre() < placeGardee } == true
        } catch (_: IOException) {
            false
        }
}

/**
 * Relit un enregistrement terminé, même arrêté net : la taille des fichiers fait foi, et un dernier paquet incomplet
 * est ignoré. [nombre] et [coutures] viennent de la base. Une partie qui manque arrête la lecture juste avant elle.
 */
class Relue(
    dossier: Dossier,
    nom: String,
    nombre: Int,
    coutures: List<Long>,
) : VideoEcrite,
    Closeable {
    private val parties = Parties()
    private val total: Long
    private val coutures: List<Long>

    init {
        var fin = 0L
        try {
            for (rang in 1..nombre) {
                val partie = dossier.rouvrir(nomPartie(nom, rang)) ?: break
                parties.ajouter(partie, fin)
                fin += partie.taille / PAQUET * PAQUET
            }
        } catch (e: IOException) {
            parties.fermer()
            throw e
        }
        total = fin
        this.coutures = coutures.filter { it in 1 until fin }.sorted()
    }

    /** Octets lisibles. Zéro : il n'y a rien à regarder. */
    val octets: Long get() = total

    /** Parties trouvées, qui peuvent être moins nombreuses que prévu. */
    val trouvees: Int get() = parties.nombre

    override fun lire(
        depart: Long,
        position: Long,
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int {
        if (longueur == 0) return 0
        val lisibles = (coutures.apres(depart) ?: total) - position
        if (lisibles <= 0) return -1
        return parties.lire(position, tampon, debut, minOf(longueur.toLong(), lisibles).toInt())
    }

    /** Plus de direct : le début. */
    override fun direct(): Long = 0

    override fun suiteDe(depart: Long): Long? = coutures.apres(depart)

    override fun close() = parties.fermer()
}
