package app.zapea.tv.ecrans

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val NOM_MAX = 100

/** Toute erreur du fournisseur de fichiers devient une erreur de lecture ordinaire. */
internal fun ouvrirFichier(
    contexte: Context,
    adresse: Uri,
): InputStream =
    try {
        contexte.contentResolver.openInputStream(adresse) ?: throw IOException()
    } catch (e: RuntimeException) {
        throw IOException(e)
    }

/** « wt » : l'ancien contenu est coupé, sinon sa fin resterait derrière une sauvegarde plus courte. */
internal fun ouvrirSortie(
    contexte: Context,
    adresse: Uri,
): OutputStream =
    try {
        contexte.contentResolver.openOutputStream(adresse, "wt") ?: throw IOException()
    } catch (e: RuntimeException) {
        throw IOException(e)
    }

/** Nom à montrer ; à défaut, la fin de l'adresse. */
internal fun nomFichier(
    contexte: Context,
    adresse: Uri,
): String {
    val lu =
        try {
            val colonnes = arrayOf(OpenableColumns.DISPLAY_NAME)
            contexte.contentResolver.query(adresse, colonnes, null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (_: RuntimeException) {
            null
        }
    return (lu ?: adresse.lastPathSegment.orEmpty()).ifBlank { "?" }.take(NOM_MAX)
}

/** Vrai aussi si l'appareil ne le dit pas : le sélecteur vient alors d'en créer un neuf. */
internal fun estVide(
    contexte: Context,
    adresse: Uri,
): Boolean =
    try {
        ouvrirFichier(contexte, adresse).use { it.read() < 0 }
    } catch (_: IOException) {
        true
    }

/** Un fichier incomplet ne doit pas être pris un jour pour une sauvegarde. Sans garantie : l'appareil décide. */
internal fun effacerFichier(
    contexte: Context,
    adresse: Uri,
) {
    try {
        DocumentsContract.deleteDocument(contexte.contentResolver, adresse)
    } catch (_: RuntimeException) {
        Unit
    } catch (_: IOException) {
        Unit
    }
}
