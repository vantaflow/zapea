package app.zapea.tv.listes

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

private val PANNES_RESEAU = setOf(CauseEchec.SANS_REPONSE, CauseEchec.COUPEE, CauseEchec.INTROUVABLE)

/** Cause à montrer pour une erreur d'import, de liste comme de guide. Une annulation, elle, remonte. */
internal suspend fun causeDe(
    erreur: Exception,
    enLigne: () -> Boolean,
): CauseEchec {
    // Une annulation est aussi une IllegalStateException.
    currentCoroutineContext().ensureActive()
    return when {
        erreur !is EchecLecture -> if (erreur is IOException) CauseEchec.COUPEE else CauseEchec.ENREGISTREMENT
        erreur.raison in PANNES_RESEAU && !enLigne() -> CauseEchec.HORS_LIGNE
        else -> erreur.raison
    }
}
