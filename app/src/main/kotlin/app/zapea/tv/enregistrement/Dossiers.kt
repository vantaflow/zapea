package app.zapea.tv.enregistrement

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import app.zapea.coeur.enregistrement.estNomDePartie
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

private const val SOUS_DOSSIER = "enregistrements"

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

/** Dossiers de l'application, sur chaque mémoire présente. Android les efface avec elle. */
fun dossiersApp(contexte: Context): List<DossierApp> =
    contexte.getExternalFilesDirs(null).filterNotNull().map { DossierApp(File(it, SOUS_DOSSIER)) }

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

class DossierApp(
    private val racine: File,
) : Dossier {
    override val repere: String get() = racine.path

    override fun present(): Boolean = Environment.getExternalStorageState(racine) == Environment.MEDIA_MOUNTED

    /** Android crée le dossier qui contient celui-ci. Plus haut, ce serait déjà un autre support. */
    override fun placeLibre(): Long = (racine.takeIf { it.isDirectory } ?: racine.parentFile)?.usableSpace ?: 0

    override fun creer(nom: String): Partie {
        val fichier = fichier(nom)
        racine.mkdirs()
        File(racine, SANS_GALERIE).createNewFile()
        if (!fichier.createNewFile()) throw IOException("fichier déjà présent")
        return PartieFichier(ParcelFileDescriptor.open(fichier, ParcelFileDescriptor.MODE_READ_WRITE))
    }

    override fun rouvrir(nom: String): Partie? {
        val fichier = fichier(nom)
        if (!fichier.isFile) return null
        return PartieFichier(ParcelFileDescriptor.open(fichier, ParcelFileDescriptor.MODE_READ_ONLY))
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
    private val fichier: ParcelFileDescriptor,
) : Partie {
    /** Partagé par tous les usages, seul pour fermer : un numéro de fichier fermé peut resservir ailleurs. */
    private val usage = ReentrantReadWriteLock()
    private var fermee = false

    @Volatile
    override var taille = fichier.statSize
        private set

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
            fermee = true
            fichier.close()
        }

    private fun <T> avec(action: (FileDescriptor) -> T): T =
        usage.read {
            if (fermee) throw IOException("fichier fermé")
            try {
                action(fichier.fileDescriptor)
            } catch (e: ErrnoException) {
                throw IOException(e)
            }
        }
}
