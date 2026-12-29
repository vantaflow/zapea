package app.zapea.tv.enregistrement

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import app.zapea.coeur.enregistrement.estNomDePartie
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

private const val SOUS_DOSSIER = "enregistrements"

/** Lue et écrite par l'application, par personne d'autre. Une clé en FAT32 n'en tient pas compte. */
private const val POUR_ELLE_SEULE = 0b110_000_000

/** Sa présence évite que la galerie d'Android montre les vidéos du dossier. */
private const val SANS_GALERIE = ".nomedia"

/** Fichier qui s'écrit à la suite et se relit par le même descripteur. Toute panne est une [IOException]. */
interface Partie : Closeable {
    val taille: Long

    fun ecrire(
        octets: ByteArray,
        debut: Int,
        longueur: Int,
    )

    /** Zéro à la fin de ce qui est écrit. */
    fun lire(
        position: Long,
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int

    /** Ne rend la main qu'une fois tout vraiment sur le support : une coupure de courant n'y change plus rien. */
    fun garantir()

    fun placeLibre(): Long
}

/** Endroit où écrire des enregistrements. */
interface Dossier {
    /** Gardé en base. Il sert à retrouver ce dossier parmi ceux qui sont présents, jamais à l'ouvrir. */
    val repere: String

    /** Faux si la clé est retirée. */
    fun present(): Boolean

    /** Sans rien créer. Zéro si ce dossier ne peut plus rien recevoir. */
    fun placeLibre(): Long

    /** [nom] ne doit pas déjà exister. */
    fun creer(nom: String): Partie

    /** Pour relire seulement. Nulle si elle n'existe pas. */
    fun rouvrir(nom: String): Partie?

    fun effacer(nom: String)
}

/** La mémoire de la box, puis chaque clé ou disque présent. Android efface ces dossiers avec l'application. */
fun dossiersApp(contexte: Context): List<DossierApp> =
    dossiers(
        prive = contexte.filesDir,
        externes = contexte.getExternalFilesDirs(null).filterNotNull(),
        retirable = Environment::isExternalStorageRemovable,
        emulee = Environment::isExternalStorageEmulated,
    )

/**
 * Sur la box, dans [prive] : ailleurs, un explorateur de fichiers lirait sans code une chaîne verrouillée (DC-26). La
 * mémoire partagée de la box est émulée, ou fixe, même quand Android l'a mise sur une carte : jamais proposée.
 */
internal fun dossiers(
    prive: File,
    externes: List<File>,
    retirable: (File) -> Boolean,
    emulee: (File) -> Boolean,
): List<DossierApp> {
    val cles =
        externes.filter {
            try {
                retirable(it) && !emulee(it)
            } catch (_: IllegalArgumentException) {
                // Parti juste avant la question.
                false
            }
        }
    val surLaBox = DossierApp(File(prive, SOUS_DOSSIER), surCle = false)
    return listOf(surLaBox) + cles.map { DossierApp(File(it, SOUS_DOSSIER)) }
}

/** Le support part, est parti, ou a été arraché. */
private val DEPARTS =
    listOf(
        Intent.ACTION_MEDIA_EJECT,
        Intent.ACTION_MEDIA_UNMOUNTED,
        Intent.ACTION_MEDIA_BAD_REMOVAL,
        Intent.ACTION_MEDIA_REMOVED,
    )

/**
 * Tant que l'application vit, donne à [partir] l'endroit où était monté chaque support qui s'en va. Android laisse
 * ensuite quelques secondes pour fermer les fichiers.
 */
fun ecouterSupports(
    contexte: Context,
    partir: (String) -> Unit,
) {
    val ecoute =
        object : BroadcastReceiver() {
            override fun onReceive(
                contexte: Context,
                intent: Intent,
            ) {
                intent.data?.path?.let(partir)
            }
        }
    val annonces = IntentFilter().apply { DEPARTS.forEach(::addAction) }
    annonces.addDataScheme("file")
    // Seul Android envoie ces annonces.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        contexte.registerReceiver(ecoute, annonces, Context.RECEIVER_NOT_EXPORTED)
    } else {
        contexte.registerReceiver(ecoute, annonces)
    }
}

/** [surCle] : sur un support qui peut partir. */
class DossierApp(
    private val racine: File,
    private val surCle: Boolean = true,
) : Dossier {
    override val repere: String get() = racine.path

    override fun present(): Boolean =
        !surCle || Environment.getExternalStorageState(racine) == Environment.MEDIA_MOUNTED

    /** Android crée le dossier qui contient celui-ci. Plus haut, ce serait déjà un autre support. */
    override fun placeLibre(): Long = (racine.takeIf { it.isDirectory } ?: racine.parentFile)?.usableSpace ?: 0

    override fun creer(nom: String): Partie {
        val fichier = fichier(nom)
        racine.mkdirs()
        File(racine, SANS_GALERIE).createNewFile()
        // Créé et gardé d'un seul geste : rouvert par son nom, il pourrait être devenu un lien vers un autre fichier.
        return ouvrir(fichier, OsConstants.O_RDWR or OsConstants.O_CREAT or OsConstants.O_EXCL)
    }

    override fun rouvrir(nom: String): Partie? {
        val fichier = fichier(nom)
        if (!fichier.isFile) return null
        return ouvrir(fichier, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW)
    }

    private fun ouvrir(
        fichier: File,
        mode: Int,
    ): Partie =
        try {
            PartieFichier(Os.open(fichier.path, mode, POUR_ELLE_SEULE))
        } catch (e: ErrnoException) {
            throw IOException(e)
        }

    override fun effacer(nom: String) {
        val fichier = fichier(nom)
        if (!fichier.delete() && fichier.exists()) throw IOException("fichier impossible à effacer")
    }

    /** Un nom vient de la base : il ne doit jamais mener ailleurs. */
    private fun fichier(nom: String): File {
        if (!estNomDePartie(nom)) throw IOException("nom refusé")
        return File(racine, nom)
    }
}

/** Pas de `FileChannel` : arrêter le fil du lecteur fermerait aussi le fichier de l'écriture. */
private class PartieFichier(
    private val fichier: FileDescriptor,
) : Partie {
    /** Partagé par tous les usages, seul pour fermer : un numéro de fichier fermé peut resservir ailleurs. */
    private val usage = ReentrantReadWriteLock()
    private var fermee = false

    @Volatile
    override var taille = 0L
        private set

    init {
        try {
            taille = Os.fstat(fichier).st_size
        } catch (e: ErrnoException) {
            // Resté ouvert, il ferait fermer l'application au départ de la clé.
            close()
            throw e
        }
    }

    override fun ecrire(
        octets: ByteArray,
        debut: Int,
        longueur: Int,
    ) = avec { descripteur ->
        var fait = 0
        while (fait < longueur) fait += Os.write(descripteur, octets, debut + fait, longueur - fait)
        taille += longueur
    }

    override fun lire(
        position: Long,
        tampon: ByteArray,
        debut: Int,
        longueur: Int,
    ): Int = avec { Os.pread(it, tampon, debut, longueur, position) }

    override fun garantir() = avec { Os.fsync(it) }

    override fun placeLibre(): Long = avec { Os.fstatvfs(it).run { f_bavail * f_frsize } }

    override fun close() =
        usage.write {
            if (fermee) return@write
            fermee = true
            try {
                Os.close(fichier)
            } catch (_: ErrnoException) {
                // Clé partie : il est fermé quand même, et les autres parties doivent l'être aussi.
            }
        }

    private fun <T> avec(action: (FileDescriptor) -> T): T =
        usage.read {
            if (fermee) throw IOException("fichier fermé")
            try {
                action(fichier)
            } catch (e: ErrnoException) {
                throw IOException(e)
            }
        }
}
