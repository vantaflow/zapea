package app.zapea.tv.essai

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import app.zapea.tv.R
import java.io.IOException

sealed interface ResultatFichier {
    data class Ouvert(
        val nom: String,
        val taille: Long,
    ) : ResultatFichier

    data class Cree(
        val nom: String,
    ) : ResultatFichier

    data object Annule : ResultatFichier

    data object SelecteurAbsent : ResultatFichier

    data class Erreur(
        val cause: String,
    ) : ResultatFichier
}

/** Texte à afficher, choisi ici et traduit à l'écran. */
class Message(
    @param:StringRes val texte: Int,
    val valeurs: List<Any> = emptyList(),
)

fun messageFichier(resultat: ResultatFichier): Message =
    when (resultat) {
        is ResultatFichier.Ouvert -> Message(R.string.fichier_ouvert, listOf(resultat.nom, resultat.taille))
        is ResultatFichier.Cree -> Message(R.string.fichier_cree, listOf(resultat.nom))
        ResultatFichier.Annule -> Message(R.string.fichier_annule)
        ResultatFichier.SelecteurAbsent -> Message(R.string.selecteur_absent)
        is ResultatFichier.Erreur -> Message(R.string.fichier_erreur, listOf(resultat.cause))
    }

fun messageCle(cles: List<String>): Message =
    if (cles.isEmpty()) Message(R.string.cle_absente) else Message(R.string.cle_presente, listOf(cles.joinToString()))

fun lireFichier(
    contexte: Context,
    adresse: Uri?,
): ResultatFichier =
    essayer(adresse) { uri ->
        val taille = contexte.contentResolver.openInputStream(uri)?.use { it.compter() }
        if (taille == null) ResultatFichier.Erreur("vide") else ResultatFichier.Ouvert(nom(contexte, uri), taille)
    }

fun ecrireFichier(
    contexte: Context,
    adresse: Uri?,
): ResultatFichier =
    essayer(adresse) { uri ->
        val flux = contexte.contentResolver.openOutputStream(uri)
        flux?.use { it.write("Essai Zapéa\n".toByteArray()) }
        if (flux == null) ResultatFichier.Erreur("vide") else ResultatFichier.Cree(nom(contexte, uri))
    }

fun clesUsb(contexte: Context): List<String> =
    contexte
        .getSystemService(StorageManager::class.java)
        .storageVolumes
        .filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
        .map { it.getDescription(contexte) }

private fun essayer(
    adresse: Uri?,
    action: (Uri) -> ResultatFichier,
): ResultatFichier {
    if (adresse == null) return ResultatFichier.Annule
    return try {
        action(adresse)
    } catch (e: IOException) {
        ResultatFichier.Erreur(e.javaClass.simpleName)
    } catch (e: SecurityException) {
        ResultatFichier.Erreur(e.javaClass.simpleName)
    }
}

private fun nom(
    contexte: Context,
    uri: Uri,
): String =
    contexte.contentResolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?: "?"

private fun java.io.InputStream.compter(): Long {
    val tampon = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val lus = read(tampon)
        if (lus < 0) return total
        total += lus
    }
}
