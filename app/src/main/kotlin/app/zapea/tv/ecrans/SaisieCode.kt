package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.zapea.coeur.parental.CHIFFRES_CODE
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Parental
import app.zapea.tv.donnees.Reponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SECONDE_MS = 1_000L

/** Demande le code parental. [bon] n'est appelé qu'après une bonne saisie. */
@Composable
internal fun DemanderCode(
    parental: Parental,
    annuler: () -> Unit,
    bon: (Accord) -> Unit,
) {
    val portee = rememberPortee()
    val devant = rememberDevant()
    var restantes by remember { mutableIntStateOf(0) }
    var attente by remember { mutableLongStateOf(0) }
    var aide by remember { mutableStateOf(false) }
    // Le temps vient toujours de l'appareil : l'écran ne fait que l'afficher.
    Effet(attente > 0) {
        attente = parental.attente()
        while (attente > 0) {
            delay(SECONDE_MS)
            attente = parental.attente()
        }
    }
    BackHandler { if (aide) aide = false else annuler() }
    if (aide) {
        AideCode { aide = false }
    } else {
        val secondes = ((attente + SECONDE_MS - 1) / SECONDE_MS).toInt()
        val message =
            when {
                attente > 0 -> stringResource(R.string.code_attente, secondes)
                restantes > 0 -> stringResource(R.string.code_faux, restantes)
                else -> null
            }
        PaveCode(
            titre = stringResource(R.string.code_demande),
            message = message,
            actif = attente == 0L,
            annuler = annuler,
            aide = { aide = true },
        ) { code ->
            portee.launch {
                when (val reponse = parental.essayer(code)) {
                    // Personne n'est peut-être plus devant l'écran.
                    is Reponse.Bon -> if (devant()) bon(reponse.accord)
                    is Reponse.Faux -> restantes = reponse.restantes
                    is Reponse.Attendre -> {
                        restantes = 0
                        attente = reponse.ms
                    }
                }
            }
        }
    }
}

/** Fait choisir un code, saisi deux fois. [accord] est nécessaire pour remplacer un code existant. */
@Composable
internal fun ChoisirCode(
    parental: Parental,
    accord: Accord?,
    annuler: () -> Unit,
    fini: (Accord) -> Unit,
) {
    val portee = rememberPortee()
    SaisirDeuxFois(annuler) { code -> portee.launch { parental.choisir(code, accord)?.let(fini) } }
}

/** [fini] ne reçoit le code qu'une fois confirmé. Rien n'est enregistré ici. */
@Composable
internal fun SaisirDeuxFois(
    annuler: () -> Unit,
    fini: (String) -> Unit,
) {
    var premier by remember { mutableStateOf<String?>(null) }
    var differents by remember { mutableStateOf(false) }
    BackHandler(onBack = annuler)
    PaveCode(
        titre = stringResource(if (premier == null) R.string.code_choisir else R.string.code_confirmer),
        message = if (differents) stringResource(R.string.codes_differents) else null,
        actif = true,
        annuler = annuler,
        aide = null,
    ) { code ->
        val attendu = premier
        differents = attendu != null && attendu != code
        premier = if (attendu == null) code else null
        if (attendu == code) fini(code)
    }
}

/** Le code n'est jamais montré, ni gardé hors de cet écran. Validé au dernier chiffre. */
@Composable
private fun PaveCode(
    titre: String,
    message: String?,
    actif: Boolean,
    annuler: () -> Unit,
    aide: (() -> Unit)?,
    valider: (String) -> Unit,
) {
    var saisi by remember { mutableStateOf("") }
    val selection = rememberSelection(if (actif) "code-1" else "code-annuler")
    Effet(actif) { selection.viser(if (actif) "code-1" else "code-annuler") }
    val ajouter: (Int) -> Unit = { chiffre ->
        saisi += chiffre
        if (saisi.length == CHIFFRES_CODE) {
            val complet = saisi
            saisi = ""
            valider(complet)
        }
    }
    val lu = stringResource(R.string.code_avancement, saisi.length, CHIFFRES_CODE)
    Column(
        modifier =
            Modifier.width(LARGEUR_PAVE).testTag("saisie-code").onPreviewKeyEvent { evenement ->
                val chiffre = chiffre(evenement.nativeKeyEvent.keyCode)
                val premierAppui = evenement.type == KeyEventType.KeyDown && evenement.nativeKeyEvent.repeatCount == 0
                if (chiffre != null && actif && premierAppui) ajouter(chiffre)
                chiffre != null
            },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        TitreDePanneau(titre)
        val points = "●".repeat(saisi.length) + "○".repeat(CHIFFRES_CODE - saisi.length)
        val place = Modifier.fillMaxWidth().testTag("code-points").semantics { contentDescription = lu }
        Texte(points, place, taille = 28, alignement = TextAlign.Center)
        if (message != null) NoteDePanneau(message, Modifier.testTag("code-message"))
        if (actif) {
            (1..9).chunked(3).forEach { ligne ->
                Row { ligne.forEach { c -> Touche("$c", "code-$c", selection) { ajouter(c) } } }
            }
            Row {
                Spacer(Modifier.weight(1f))
                Touche("0", "code-0", selection) { ajouter(0) }
                Spacer(Modifier.weight(1f))
            }
        }
        val centre = TextAlign.Center
        val sortie = selection.de("code-annuler").fillMaxWidth()
        Bouton(stringResource(R.string.annuler), sortie, alignement = centre, action = annuler)
        if (aide != null) {
            val oubli = selection.de("code-oublie").fillMaxWidth()
            Bouton(stringResource(R.string.code_oublie), oubli, alignement = centre, action = aide)
        }
    }
}

@Composable
private fun AideCode(fermer: () -> Unit) {
    val selection = rememberSelection("aide-fermer")
    Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        TitreDePanneau(stringResource(R.string.code_oublie))
        NoteDePanneau(stringResource(R.string.code_aide), Modifier.testTag("code-aide"))
        Bouton(stringResource(R.string.retour), selection.de("aide-fermer").fillMaxWidth(), action = fermer)
    }
}

internal fun chiffre(touche: Int): Int? =
    when (touche) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> touche - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> touche - KeyEvent.KEYCODE_NUMPAD_0
        else -> null
    }

/** Dit si l'application est devant : ce qui vient d'être demandé ne doit pas s'ouvrir derrière une autre. */
@Composable
internal fun rememberDevant(): () -> Boolean {
    val activite = LocalActivity.current as? LifecycleOwner
    return remember(activite) { { activite?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) != false } }
}

/** Appelle [action] quand l'application passe derrière une autre. */
@Composable
internal fun EnArrierePlan(action: () -> Unit) {
    val activite = LocalActivity.current as? LifecycleOwner
    DisposableEffect(activite) {
        val suivi = LifecycleEventObserver { _, evenement -> if (evenement == Lifecycle.Event.ON_STOP) action() }
        activite?.lifecycle?.addObserver(suivi)
        onDispose { activite?.lifecycle?.removeObserver(suivi) }
    }
}
