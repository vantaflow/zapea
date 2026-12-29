package app.zapea.tv.ecrans

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.saisie.Fermeture
import app.zapea.coeur.saisie.codeQr
import app.zapea.coeur.secrets.Acces
import app.zapea.tv.R
import app.zapea.tv.listes.Bilan
import app.zapea.tv.saisie.EtatServeur
import app.zapea.tv.saisie.ServeurTelephone
import app.zapea.tv.saisie.Usage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress

private const val MARGE_QR = 4
private const val NOUVEAU = "nouveau-code"

/** Affiche l'adresse et le code, reçoit la liste du téléphone, puis l'ajoute sans autre geste. */
@Composable
fun EcranTelephone(
    services: Services,
    corriger: (Acces) -> Unit,
    retour: () -> Unit,
    fini: () -> Unit,
) {
    val selection = rememberSelection("retour")
    Page(stringResource(R.string.telephone_titre), selection, retour, large = true) {
        PageDuTelephone(services, Usage.LISTE, selection) { serveur, etat, nouveau ->
            if (etat is EtatServeur.Recu) Reception(serveur, etat, services, selection, corriger, nouveau, fini)
        }
    }
}

/**
 * Adresse, code et image à scanner. [reception] prend la suite dès que le téléphone a envoyé ou demandé
 * quelque chose ; son dernier paramètre recommence avec un nouveau code.
 */
@Composable
internal fun PageDuTelephone(
    services: Services,
    usage: Usage,
    selection: Selection,
    reception: @Composable (ServeurTelephone, EtatServeur, () -> Unit) -> Unit,
) {
    // Change à chaque nouveau code ; [rang] choisit parmi les adresses de l'appareil.
    var essai by remember { mutableIntStateOf(0) }
    var rang by remember { mutableIntStateOf(0) }
    val adresses by rememberLu<List<InetAddress>?>(null, essai) {
        value = withContext(Dispatchers.IO) { services.telephone.adresses() }
    }
    val nouveau: () -> Unit = { essai++ }
    EcranAllume()
    val trouvees = adresses
    if (trouvees != null) {
        val adresse = if (trouvees.isEmpty()) null else trouvees[rang % trouvees.size]
        val serveur = remember(essai, adresse) { adresse?.let { ouvrir(services, it, usage) } }
        DisposableEffect(serveur) { onDispose { serveur?.close() } }
        if (serveur == null) {
            MessageDePage(stringResource(R.string.telephone_sans_reseau), Modifier.testTag("message"))
            Bouton(stringResource(R.string.reessayer), selection.de(NOUVEAU), action = nouveau)
        } else {
            FermerEnArrierePlan(serveur)
            val autre: () -> Unit = {
                rang++
                nouveau()
            }
            val etat = serveur.etat.observer().value
            if (etat is EtatServeur.Recu || etat is EtatServeur.Remet) {
                reception(serveur, etat, nouveau)
            } else {
                Accueil(serveur, etat, selection, autre.takeIf { trouvees.size > 1 }, nouveau)
            }
        }
    }
}

/** Avant tout envoi : le code à scanner, ou pourquoi il ne sert plus. */
@Composable
private fun Accueil(
    serveur: ServeurTelephone,
    etat: EtatServeur,
    selection: Selection,
    autreAdresse: (() -> Unit)?,
    nouveau: () -> Unit,
) {
    if (etat is EtatServeur.Ferme) {
        val texte = if (etat.raison == Fermeture.CODES_FAUX) R.string.codes_faux else R.string.code_expire
        Effet(etat) { selection.viser(NOUVEAU) }
        MessageDePage(stringResource(texte), Modifier.testTag("message"))
        Bouton(stringResource(R.string.nouveau_code), selection.de(NOUVEAU), action = nouveau)
    } else {
        Invitation(serveur)
        if (autreAdresse != null) {
            Bouton(stringResource(R.string.autre_adresse), selection.de("autre-adresse"), action = autreAdresse)
        }
    }
}

private fun ouvrir(
    services: Services,
    adresse: InetAddress,
    usage: Usage,
): ServeurTelephone? =
    try {
        services.telephone.ouvrir(adresse, usage)
    } catch (_: IOException) {
        // Réseau perdu entre-temps.
        null
    }

@Composable
private fun Invitation(serveur: ServeurTelephone) {
    val textes: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TexteDePage(stringResource(R.string.telephone_scanner), taille = 18)
            val marge = Modifier.padding(horizontal = LesMesures.contour)
            Texte(serveur.url, marge.testTag("adresse-telephone"), taille = 24, lignes = 1, gras = true)
            val code = serveur.urlAvecCode.substringAfter('#')
            val lisible = "${code.take(3)} ${code.drop(3)}"
            val phrase = stringResource(R.string.telephone_code, lisible)
            val taille = if (LesMesures.large) 40 else 28
            val accent = LesCouleurs.accent
            Texte(phrase, marge.testTag("code-telephone"), taille, lignes = 1, couleur = accent, gras = true)
            TexteDePage(stringResource(R.string.telephone_reseau))
        }
    }
    if (LesMesures.large) {
        Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            textes(Modifier.weight(1f))
            ImageQr(serveur.urlAvecCode, 272.dp)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ImageQr(serveur.urlAvecCode, 222.dp)
            textes(Modifier)
        }
    }
}

/** Modules noirs sur fond blanc, de taille entière en pixels, avec la marge que demandent les lecteurs. */
@Composable
private fun ImageQr(
    texte: String,
    cote: Dp,
) {
    val modules = remember(texte) { codeQr(texte) }
    val description = stringResource(R.string.image_code)
    Canvas(
        Modifier
            .padding(LesMesures.contour)
            .size(cote)
            .clip(Forme)
            .background(Color.White)
            .testTag("qr")
            .semantics { contentDescription = description },
    ) {
        val module = (size.minDimension / (modules.size + 2 * MARGE_QR)).toInt().toFloat()
        val debut = ((size.minDimension - module * modules.size) / 2).toInt()
        modules.forEachIndexed { y, ligne ->
            ligne.forEachIndexed { x, noir ->
                if (noir) drawRect(Color.Black, Offset(debut + x * module, debut + y * module), Size(module, module))
            }
        }
    }
}

@Composable
private fun Reception(
    serveur: ServeurTelephone,
    recu: EtatServeur.Recu,
    services: Services,
    selection: Selection,
    corriger: (Acces) -> Unit,
    nouveau: () -> Unit,
    fini: () -> Unit,
) {
    val envoi = recu.envoi
    var chaines by remember(recu) { mutableIntStateOf(0) }
    var essai by remember(recu) { mutableIntStateOf(0) }
    var echec by remember(recu) { mutableStateOf<CauseEchec?>(null) }
    val numero = rememberLu(0) { value = services.donnees.listes().count { it.prete } + 1 }.value
    val nom = stringResource(R.string.nom_propose, numero)
    Effet(recu, essai, numero) {
        if (numero == 0) return@Effet
        echec = null
        var reussi = false
        try {
            val flux = envoi.flux
            // Appelé depuis le téléchargement : l'écran, lui, ne se touche que sur son propre fil.
            val avancement: (Int) -> Unit = { n -> launch { chaines = n } }
            val bilan = services.importateur.ajouter(nom, envoi.acces, flux?.let { { it } }, avancement)
            reussi = bilan is Bilan.Reussi
            if (bilan is Bilan.Echec) echec = bilan.raison
        } finally {
            envoi.terminer(reussi)
        }
        if (reussi) fini() else selection.viser(if (envoi.flux == null) "reessayer" else NOUVEAU)
    }
    val raison = echec
    if (raison == null) {
        MessageDePage(stringResource(R.string.lecture_en_cours, chaines), Modifier.testTag("message"))
        Bouton(stringResource(R.string.annuler), selection.de("annuler")) {
            // Le serveur d'abord : une lecture bloquée n'entend pas l'annulation.
            serveur.close()
            nouveau()
        }
        return
    }
    MessageDePage(stringResource(texteEchec(raison)), Modifier.testTag("message"))
    if (envoi.flux == null) {
        Bouton(stringResource(R.string.reessayer), selection.de("reessayer")) { essai++ }
        Bouton(stringResource(R.string.corriger), selection.de("corriger")) { corriger(envoi.acces) }
    }
    Bouton(stringResource(R.string.nouveau_code), selection.de(NOUVEAU)) { nouveau() }
}

/** La page ne reste pas ouverte derrière une autre application, sauf pendant qu'un fichier passe. */
@Composable
private fun FermerEnArrierePlan(serveur: ServeurTelephone) {
    val activite = LocalActivity.current as? LifecycleOwner ?: return
    DisposableEffect(serveur, activite) {
        val suivi =
            LifecycleEventObserver { _, evenement ->
                val occupe = serveur.etat.value.let { it is EtatServeur.Recu || it is EtatServeur.Remet }
                if (evenement == Lifecycle.Event.ON_STOP && !occupe) serveur.close()
            }
        activite.lifecycle.addObserver(suivi)
        onDispose { activite.lifecycle.removeObserver(suivi) }
    }
}

/** L'économiseur d'écran interromprait la saisie. */
@Composable
internal fun EcranAllume() {
    val fenetre = LocalActivity.current?.window
    DisposableEffect(fenetre) {
        fenetre?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { fenetre?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
