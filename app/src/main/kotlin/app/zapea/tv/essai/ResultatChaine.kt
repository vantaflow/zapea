package app.zapea.tv.essai

import android.view.SurfaceView
import app.zapea.coeur.essai.Jugement
import app.zapea.coeur.essai.juger
import app.zapea.coeur.lecture.Piste
import app.zapea.tv.lecture.Lecteur

/** Formats d'une chaîne et leur verdict. Volontairement sans nom ni adresse. */
data class ResultatChaine(
    val pistes: List<Piste>,
    val jugement: Jugement,
    val imageMs: Long? = null,
)

/** Essaie les chaînes une par une : beaucoup de comptes n'en permettent qu'une à la fois. */
suspend fun essayerChaines(
    adresses: List<String>,
    lecteur: Lecteur,
    surface: SurfaceView,
    suivi: (ResultatChaine) -> Unit = {},
): List<ResultatChaine> =
    adresses.map { adresse ->
        val constat = observer(lecteur, surface, adresse, emptySet()) { true }
        ResultatChaine(constat.pistes, juger(constat, emptySet(), null), constat.imageMs).also(suivi)
    }
