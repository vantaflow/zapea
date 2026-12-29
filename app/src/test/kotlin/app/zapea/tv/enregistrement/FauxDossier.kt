package app.zapea.tv.enregistrement

import app.zapea.coeur.enregistrement.PAQUET
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Dossier en mémoire, dont les fichiers survivent à leur fermeture comme de vrais fichiers. */
class FauxDossier : Dossier {
    private val fichiers: MutableMap<String, Fichier> = Collections.synchronizedMap(LinkedHashMap())

    /** Octets que le support peut contenir. */
    @Volatile
    var capacite = Long.MAX_VALUE

    /** Clé arrachée : plus rien ne s'écrit ni ne se lit. */
    @Volatile
    var retire = false

    /** Clé présente, mais abîmée. */
    @Volatile
    var abime = false
    val garanties = AtomicInteger()
    val fermees = AtomicInteger()

    override val repere = "faux"

    val noms: List<String> get() = synchronized(fichiers) { fichiers.keys.toList() }
    val tailles: List<Int> get() = synchronized(fichiers) { fichiers.values.map { it.taille } }

    /** Tout ce qui est écrit, parties bout à bout. */
    fun contenu(): ByteArray =
        synchronized(fichiers) { fichiers.values.fold(ByteArray(0)) { tout, fichier -> tout + fichier.contenu() } }

    /** Comme après une coupure de courant : la fin du dernier fichier manque. */
    fun tronquer(octets: Int) =
        synchronized(fichiers) {
            fichiers.values.last().taille -= octets
        }

    override fun present(): Boolean = !retire

    override fun placeLibre(): Long = if (retire) 0 else capacite - tailles.sum()

    override fun creer(nom: String): Partie {
        controler()
        if (nom in fichiers) throw IOException("déjà là")
        return Ouverte(Fichier().also { fichiers[nom] = it })
    }

    override fun rouvrir(nom: String): Partie? {
        controler()
        return fichiers[nom]?.let { Ouverte(it) }
    }

    override fun effacer(nom: String) {
        fichiers -= nom
    }

    private fun controler() {
        if (retire || abime) throw IOException("support en panne")
    }

    /** [octets] a de l'avance : agrandi à chaque envoi, il ralentirait les essais. */
    private class Fichier {
        @Volatile
        var octets = ByteArray(1_000)

        @Volatile
        var taille = 0

        fun ajouter(
            source: ByteArray,
            debut: Int,
            longueur: Int,
        ) {
            if (octets.size < taille + longueur) octets = octets.copyOf(2 * (taille + longueur))
            source.copyInto(octets, taille, debut, debut + longueur)
            taille += longueur
        }

        fun contenu(): ByteArray = octets.copyOf(taille)
    }

    private inner class Ouverte(
        private val fichier: Fichier,
    ) : Partie {
        @Volatile
        private var fermee = false

        override val taille: Long get() = fichier.taille.toLong()

        override fun ecrire(
            octets: ByteArray,
            debut: Int,
            longueur: Int,
        ) {
            verifier()
            if (placeLibre() < longueur) throw IOException("plein")
            fichier.ajouter(octets, debut, longueur)
        }

        override fun lire(
            position: Long,
            tampon: ByteArray,
            debut: Int,
            longueur: Int,
        ): Int {
            verifier()
            val nombre = minOf(longueur, fichier.taille - position.toInt())
            if (nombre > 0) fichier.octets.copyInto(tampon, debut, position.toInt(), position.toInt() + nombre)
            return maxOf(nombre, 0)
        }

        override fun garantir() {
            verifier()
            garanties.incrementAndGet()
        }

        override fun placeLibre(): Long = this@FauxDossier.placeLibre()

        override fun close() {
            if (!fermee) fermees.incrementAndGet()
            fermee = true
        }

        private fun verifier() {
            controler()
            if (fermee) throw IOException("fermée")
        }
    }
}

/** Paquets au contenu quelconque, mais toujours le même pour une [graine]. */
fun fluxTs(
    paquets: Int,
    graine: Int = 1,
    brouille: Boolean = false,
): ByteArray {
    val octets = Random(graine).nextBytes(paquets * PAQUET)
    for (debut in octets.indices step PAQUET) {
        octets[debut] = 0x47
        octets[debut + 3] = if (brouille) 0x90.toByte() else 0x10
    }
    return octets
}
