package app.zapea.tv.essai

import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.zapea.coeur.essai.nomCodec
import app.zapea.coeur.lecture.TypePiste
import app.zapea.coeur.lecture.Usage
import app.zapea.tv.R
import app.zapea.tv.ecrans.Bouton
import app.zapea.tv.ecrans.Effet
import app.zapea.tv.ecrans.EnArrierePlan
import app.zapea.tv.ecrans.Fond
import app.zapea.tv.ecrans.Services
import app.zapea.tv.ecrans.Texte
import app.zapea.tv.lecture.LecteurMedia3
import app.zapea.tv.listes.Occupation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val CHAINES = 8
private const val OUVERTURES = 10
private const val LIMITE_MS = 3_000L
private const val PAUSE_MS = 200L
private const val JAMAIS_MS = 99_999L

/** Quelques chaînes prises au hasard, une par une. Seuls leurs formats s'affichent : ni nom, ni adresse. */
@Composable
fun EcranEssaiChaines(
    services: Services,
    quitter: () -> Unit,
) {
    val donnees = services.donnees
    // Un compte n'admet souvent qu'une connexion : un guide en route ferait refuser les chaînes essayées.
    DisposableEffect(Unit) {
        services.guides.lecture(Occupation.REFUSEE)
        onDispose { services.guides.lecture(Occupation.LIBRE) }
    }
    var tirage by remember { mutableIntStateOf(0) }
    val resultats = remember(tirage) { mutableStateListOf<ResultatChaine>() }
    var fini by remember(tirage) { mutableStateOf(false) }
    var occupe by remember(tirage) { mutableStateOf(false) }
    val essayer: suspend (LecteurMedia3, SurfaceView) -> Unit = { lecteur, surface ->
        val couper: suspend () -> Unit = {
            lecteur.fermer()
            lecteur.attendreCoupure()
        }
        for (chaine in donnees.auHasard(CHAINES)) {
            val liste = donnees.listeDe(chaine) ?: continue
            services.gardien.tenir(liste, Usage.LECTURE, couper, { occupe = it == Usage.ENREGISTREMENT }) {
                val adresse = donnees.adresse(chaine)?.substringBefore('|')
                if (adresse != null) essayerChaines(listOf(adresse), lecteur, surface) { resultats += it }
            }
        }
        fini = true
    }
    Suite(R.string.essai_chaines, services.noter, quitter, tirage, essayer) {
        resultats.forEachIndexed { i, resultat ->
            val texte = stringResource(R.string.essai_chaine, i + 1, resultat.enClair())
            Texte(texte, Modifier.testTag("resultat"), taille = 16)
        }
        if (occupe) Texte(stringResource(R.string.arret_enregistrement), Modifier.testTag("occupe"))
        val aucune = fini && resultats.isEmpty() && !occupe
        if (aucune) Texte(stringResource(R.string.essai_aucune), Modifier.testTag("aucune"))
        if (fini) Bouton(stringResource(R.string.essai_autres), Modifier.testTag("autres")) { tirage++ }
    }
}

@Composable
private fun ResultatChaine.enClair(): String {
    val formats =
        pistes.filter { it.type != TypePiste.TEXTE }.map {
            val codec = nomCodec(it.codec)
            if (it.hauteur > 0) stringResource(R.string.essai_format_image, codec, it.largeur, it.hauteur) else codec
        }
    val delai = imageMs?.let { stringResource(R.string.essai_delai, it.toInt()) }
    return (formats + listOfNotNull(delai, jugement.enClair())).joinToString()
}

/** Dix changements de chaîne mesurés, attente comprise : la preuve à photographier sur la box. */
@Composable
fun EcranEssaiZapping(
    noter: (String, Throwable?) -> Unit,
    quitter: () -> Unit,
) {
    val contexte = LocalContext.current
    val serveurs = remember { ServeursEssai(contexte) }
    DisposableEffect(Unit) { onDispose { serveurs.close() } }
    val durees = remember { mutableStateListOf<Long>() }
    val essayer: suspend (LecteurMedia3, SurfaceView) -> Unit = { lecteur, surface ->
        repeat(OUVERTURES) { i ->
            delay(PAUSE_MS)
            val essai = if (i % 2 == 0) Essai.H264 else Essai.AAC
            val constat = observer(lecteur, surface, serveurs.adresses(essai).single(), essai.attendu) { true }
            durees += PAUSE_MS + (constat.imageMs ?: JAMAIS_MS)
        }
    }
    Suite(R.string.essai_zapping, noter, quitter, Unit, essayer) {
        durees.forEachIndexed { i, duree ->
            Texte(stringResource(R.string.essai_chaine, i + 1, "$duree ms"), taille = 14)
        }
        if (durees.size == OUVERTURES) {
            val rapides = durees.count { it <= LIMITE_MS }
            val bilan = stringResource(R.string.essai_zapping_bilan, rapides, OUVERTURES)
            Texte(bilan, Modifier.testTag("bilan"), taille = 24)
        }
    }
}

/** Vidéo derrière, résultats devant. */
@Composable
private fun Suite(
    titre: Int,
    noter: (String, Throwable?) -> Unit,
    quitter: () -> Unit,
    cle: Any,
    essayer: suspend (LecteurMedia3, SurfaceView) -> Unit,
    contenu: @Composable () -> Unit,
) {
    val contexte = LocalContext.current
    val surface = remember { SurfaceView(contexte) }
    val lecteur = remember { LecteurMedia3(contexte, noter) }
    BackHandler(onBack = quitter)
    DisposableEffect(Unit) { onDispose { lecteur.fermer() } }
    EnArrierePlan(quitter)
    // Le moteur vidéo n'accepte que le fil principal.
    Effet(cle) { withContext(Dispatchers.Main) { essayer(lecteur, surface) } }
    Box(Modifier.fillMaxSize().background(Fond)) {
        AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier.background(Fond).padding(horizontal = 48.dp, vertical = 27.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Texte(stringResource(titre), taille = 24)
            contenu()
        }
    }
}
