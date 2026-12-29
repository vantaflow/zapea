package app.zapea.coeur.enregistrement

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Assez pour que l'image commence vite, sans repartir trop loin en arrière. */
private const val MORCEAUX_AU_DEPART = 3

/** Un serveur peut être un peu en retard sur un autre. Au-delà, ses numéros sont vraiment repartis de plus bas. */
private const val RECULS_MAX = 3

private const val BLOC = 16
private const val LECTURE = 16 * 1024

/**
 * Morceau à prendre. [couture] : il ne continue pas ce qui est déjà écrit. [dejaPris] : octets en clair déjà écrits
 * avant une coupure, à sauter.
 */
class Prise(
    val numero: Long,
    val morceau: MorceauHls,
    val couture: Boolean,
    val dejaPris: Long,
)

/**
 * Dit quels morceaux prendre dans chaque liste reçue, sans en répéter ni en sauter un seul sans le dire. Garde sa place
 * d'une connexion à l'autre : après une coupure, le même morceau reprend où il en était.
 */
class SuiviHls {
    private var liste: ListeMorceaux? = null

    /** Numéro du prochain morceau, nul avant la première liste. */
    private var attendu: Long? = null
    private var trou = true
    private var dejaPris = 0L
    private var reculs = 0

    fun recevoir(nouvelle: ListeMorceaux) {
        liste = nouvelle
        if (nouvelle.morceaux.isEmpty()) return
        val voulu = attendu
        when {
            voulu == null -> repartir(depart(nouvelle))
            // Trop de retard : le plus ancien proposé.
            voulu < nouvelle.premier -> repartir(nouvelle.premier)
            voulu <= nouvelle.suivant -> reculs = 0
            voulu - nouvelle.suivant > nouvelle.morceaux.size || ++reculs == RECULS_MAX -> repartir(depart(nouvelle))
        }
    }

    /** Nul quand la liste reçue n'a plus rien à prendre. */
    fun prochaine(): Prise? {
        val liste = liste ?: return null
        while (true) {
            val numero = attendu ?: return null
            if (numero !in liste.premier until liste.suivant) return null
            val morceau = liste.morceaux[(numero - liste.premier).toInt()]
            if (!morceau.absent) return Prise(numero, morceau, dejaPris == 0L && (trou || morceau.rupture), dejaPris)
            absente()
        }
    }

    /** Octets en clair du morceau en cours, tout juste écrits. */
    fun prendre(octets: Int) {
        dejaPris += octets
        trou = false
    }

    /** Morceau en cours pris en entier. */
    fun finie() {
        attendu = attendu?.plus(1)
        dejaPris = 0
    }

    /** Morceau en cours impossible à avoir. */
    fun absente() {
        finie()
        trou = true
    }

    private fun repartir(numero: Long) {
        attendu = numero
        trou = true
        dejaPris = 0
        reculs = 0
    }

    /** Une liste déjà finie est un programme entier : il se prend depuis le début. */
    private fun depart(liste: ListeMorceaux): Long =
        if (liste.finie) liste.premier else maxOf(liste.premier, liste.suivant - MORCEAUX_AU_DEPART)
}

/** Vecteur d'un morceau dont la liste n'en annonce pas. */
fun vecteurDe(numero: Long): ByteArray = ByteBuffer.allocate(BLOC).putLong(BLOC - Long.SIZE_BYTES, numero).array()

/**
 * Déchiffre un morceau AES-128 à mesure qu'il arrive. Le remplissage final est retiré ici : certains serveurs
 * l'oublient, et le moteur de chiffrement refuserait alors les derniers octets.
 */
class FluxDechiffre(
    private val chiffre: InputStream,
    cle: ByteArray,
    vecteur: ByteArray,
) : InputStream() {
    private val moteur = Cipher.getInstance("AES/CBC/NoPadding")
    private val lus = ByteArray(LECTURE)
    private var clair = ByteArray(0)
    private var position = 0
    private var recus = 0L
    private var termine = false

    init {
        moteur.init(Cipher.DECRYPT_MODE, SecretKeySpec(cle, "AES"), IvParameterSpec(vecteur))
    }

    override fun read(): Int {
        val un = ByteArray(1)
        return if (read(un, 0, 1) < 0) -1 else un[0].toInt() and 0xff
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (len == 0) return 0
        while (true) {
            // Le dernier bloc attend : lui seul peut contenir du remplissage.
            val pret = clair.size - position - if (termine) 0 else BLOC
            if (pret > 0) {
                val nombre = minOf(len, pret)
                clair.copyInto(b, off, position, position + nombre)
                position += nombre
                return nombre
            }
            if (termine) return -1
            avancer()
        }
    }

    override fun close() = chiffre.close()

    private fun avancer() {
        val reste = clair.copyOfRange(position, clair.size)
        val nombre = chiffre.read(lus, 0, lus.size)
        position = 0
        if (nombre >= 0) {
            recus += nombre
            clair = reste + (moteur.update(lus, 0, nombre) ?: ByteArray(0))
            return
        }
        // Un nombre incomplet de blocs : la réponse a été coupée.
        if (recus % BLOC != 0L) throw EOFException()
        clair = sansRemplissage(reste + (moteur.doFinal() ?: ByteArray(0)))
        termine = true
    }

    private fun sansRemplissage(fin: ByteArray): ByteArray {
        val nombre = fin.lastOrNull()?.toInt() ?: return fin
        val valable = nombre in 1..minOf(BLOC, fin.size) && fin.takeLast(nombre).all { it.toInt() == nombre }
        return if (valable) fin.copyOf(fin.size - nombre) else fin
    }
}
