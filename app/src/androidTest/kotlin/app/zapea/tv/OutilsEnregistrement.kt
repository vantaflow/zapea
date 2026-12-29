package app.zapea.tv

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.enregistrement.PAQUET
import app.zapea.tv.enregistrement.Dossier
import app.zapea.tv.enregistrement.Partie
import app.zapea.tv.enregistrement.dossiersApp
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException

/** Paquet MPEG-TS vide : le lecteur l'ignore, l'enregistreur l'écrit. */
private val PAQUET_VIDE = byteArrayOf(0x47, 0x1F, -1, 0x10) + ByteArray(PAQUET - 4) { -1 }

/** Depuis Android 13, une application n'affiche rien sans cela. */
fun permettreLesAvis() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val outils = InstrumentationRegistry.getInstrumentation()
    val paquet = outils.targetContext.packageName
    outils.uiAutomation.grantRuntimePermission(paquet, Manifest.permission.POST_NOTIFICATIONS)
}

/** La vidéo d'essai de l'application : huit secondes, image et son. */
fun videoDEssai(contexte: Context): ByteArray = contexte.assets.open("essais/aac.ts").use { it.readBytes() }

/** Comme une vraie chaîne : après [octets], le flux continue sans jamais finir. [ferme] : le client est parti. */
class ChaineSansFin(
    octets: ByteArray,
    private val ferme: () -> Unit = {},
) : InputStream() {
    private val debut = octets.inputStream()

    override fun read(): Int = throw UnsupportedOperationException("lu par blocs seulement")

    override fun read(
        tampon: ByteArray,
        depart: Int,
        longueur: Int,
    ): Int {
        val lus = debut.read(tampon, depart, longueur)
        if (lus > 0) return lus
        try {
            Thread.sleep(5)
        } catch (_: InterruptedException) {
            throw InterruptedIOException()
        }
        val nombre = minOf(longueur, PAQUET_VIDE.size)
        PAQUET_VIDE.copyInto(tampon, depart, 0, nombre)
        return nombre
    }

    override fun close() = ferme()
}

/** Le vrai dossier, avec la place que l'on veut : un émulateur n'a pas toujours 700 Mo libres. */
class DossierLarge(
    contexte: Context,
    private val vrai: Dossier = dossiersApp(contexte).first(),
) : Dossier by vrai {
    @Volatile
    var libre = 10_000_000_000L

    @Volatile
    var parti = false

    override fun present(): Boolean = !parti && vrai.present()

    override fun placeLibre(): Long = libre

    override fun creer(nom: String): Partie {
        val partie = vrai.creer(nom)
        return object : Partie by partie {
            override fun placeLibre(): Long = libre
        }
    }

    /** Ses fichiers sont dans la vraie mémoire de l'appareil : rien ne doit y rester d'un essai. */
    fun nettoyer(noms: Collection<String>) {
        val presents = File(repere).list().orEmpty()
        presents.filter { fichier -> noms.any { it.isNotEmpty() && fichier.startsWith(it) } }.forEach(::effacer)
    }
}
