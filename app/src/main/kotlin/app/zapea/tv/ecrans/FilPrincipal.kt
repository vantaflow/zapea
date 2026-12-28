package app.zapea.tv.ecrans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Un écran ne se touche que depuis le fil principal. Après une lecture de la base, la suite d'un travail reprend sur
 * le fil que lui donne Compose : dans l'application, c'est bien le principal ; sous l'outil d'essai, celui de la base.
 * Deux fils modifiaient alors le même écran, qui finissait par planter en se fermant. Ici, le retour est écrit.
 */

/** Travaux lancés par un bouton. S'arrêtent avec l'écran. */
@Composable
internal fun rememberPortee(): CoroutineScope {
    val portee = rememberCoroutineScope()
    return remember(portee) { CoroutineScope(portee.coroutineContext + Dispatchers.Main.immediate) }
}

/** Travail relancé quand une des [cles] change, et arrêté avec l'écran. */
@Composable
internal fun Effet(
    vararg cles: Any?,
    action: suspend CoroutineScope.() -> Unit,
) = LaunchedEffect(*cles) { withContext(Dispatchers.Main.immediate, action) }
