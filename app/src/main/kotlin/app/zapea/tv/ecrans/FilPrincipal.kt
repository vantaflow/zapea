package app.zapea.tv.ecrans

import android.database.SQLException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/*
 * Un écran ne se touche que depuis le fil principal. Après une lecture de la base, la suite d'un travail reprend sur
 * le fil que lui donne Compose : dans l'application, c'est bien le principal ; sous l'outil d'essai, celui de la base.
 * Deux fils modifiaient alors le même écran, qui finissait par planter en se fermant. Ici, le retour est écrit.
 */

/** À appeler quand la base refuse d'écrire : mémoire pleine, le plus souvent. */
internal val LocalPanne = staticCompositionLocalOf<(SQLException) -> Unit> { {} }

/**
 * Travaux lancés par un bouton. S'arrêtent avec l'écran. Une écriture refusée se dit, sans fermer l'application
 * ni arrêter les autres travaux : supprimer une liste doit rester possible quand la mémoire est pleine.
 */
@Composable
internal fun rememberPortee(panne: (SQLException) -> Unit = LocalPanne.current): CoroutineScope {
    val portee = rememberCoroutineScope()
    return remember(portee) {
        val secours =
            CoroutineExceptionHandler { _, erreur -> if (erreur is SQLException) panne(erreur) else throw erreur }
        val contexte = portee.coroutineContext
        CoroutineScope(contexte + SupervisorJob(contexte.job) + Dispatchers.Main.immediate + secours)
    }
}

/** Travail relancé quand une des [cles] change, et arrêté avec l'écran. */
@Composable
internal fun Effet(
    vararg cles: Any?,
    action: suspend CoroutineScope.() -> Unit,
) {
    val panne = LocalPanne.current
    LaunchedEffect(*cles) {
        withContext(Dispatchers.Main.immediate) {
            try {
                action()
            } catch (e: SQLException) {
                panne(e)
            }
        }
    }
}

/** Ce que l'application publie, lu par un écran : à la place de `collectAsState`. */
@Composable
internal fun <T> StateFlow<T>.observer(): State<T> = collectAsState(Dispatchers.Main.immediate)

/** Valeur qu'un travail calcule et donne par `value`, relancé quand une des [cles] change : pour `produceState`. */
@Composable
internal fun <T> rememberLu(
    depart: T,
    vararg cles: Any?,
    lire: suspend MutableState<T>.() -> Unit,
): State<T> {
    val lu = remember { mutableStateOf(depart) }
    LaunchedEffect(*cles) { withContext(Dispatchers.Main.immediate) { lu.lire() } }
    return lu
}
