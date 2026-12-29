package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/** Temps qu'un bandeau reste à l'écran sans être touché. */
internal const val BANDEAU_MS = 5_000L

internal val VALIDER =
    setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
private val LECTURE_PAUSE =
    setOf(
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_SPACE,
    )

/** Ce que font les touches d'un programme revu ou d'un film. [pas] : longueur d'un saut, selon les répétitions. */
internal class GestesLecture(
    val pas: (Int) -> Long,
    val sauter: (Long) -> Unit,
    val pause: () -> Unit,
    val ouvrir: () -> Unit,
) {
    /** Bandeau fermé : OK met en pause, gauche et droite reculent et avancent, haut et bas ouvrent le bandeau. */
    fun traiter(
        touche: Int,
        appui: Boolean,
        repetitions: Int,
    ): Boolean {
        val sens =
            when (touche) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> 1
                else -> 0
            }
        val basculer = touche in VALIDER || touche in LECTURE_PAUSE
        val bandeau = touche == KeyEvent.KEYCODE_DPAD_UP || touche == KeyEvent.KEYCODE_DPAD_DOWN
        when {
            sens != 0 -> if (appui) sauter(sens * pas(repetitions))
            basculer -> if (!appui) pause()
            // Au relâchement : la même touche ne doit pas agir aussi dans le bandeau.
            bandeau -> if (!appui) ouvrir()
        }
        return sens != 0 || basculer || bandeau
    }
}

/** Vrai pour OK maintenu : une seule fois, à la première répétition. */
internal fun estLong(
    touche: Int,
    appui: Boolean,
    repetitions: Int,
): Boolean = touche in VALIDER && appui && repetitions == 1

/** Bandeau d'information : cinq secondes pour chaque nouvelle vidéo, et non à chaque retour sur elle. */
@Stable
internal class Annonce {
    var visible by mutableStateOf(false)
        private set
    private var derniere: Any? = null

    /** S'arrête avec l'écran : le bandeau ne reste pas derrière un autre. */
    suspend fun montrer(quoi: Any) {
        if (quoi == derniere) return
        derniere = quoi
        visible = true
        try {
            delay(BANDEAU_MS)
        } finally {
            // Une vidéo choisie entre-temps a déjà rallumé le bandeau pour elle.
            if (derniere == quoi) visible = false
        }
    }
}

/**
 * Appelle [action] quand la souris ou un doigt bouge ou appuie, sans rien prendre aux éléments dessous. Un écran qui
 * change renvoie la place d'une souris immobile : ce n'est pas un geste.
 */
internal fun Modifier.surGesteDeSouris(action: () -> Unit): Modifier =
    pointerInput(action) {
        awaitPointerEventScope {
            var place: Offset? = null
            while (true) {
                val evenement = awaitPointerEvent(PointerEventPass.Initial)
                val ici = evenement.changes.first().position
                val bouge = place != null && ici != place
                if (bouge || evenement.type == PointerEventType.Press) action()
                place = ici
            }
        }
    }
