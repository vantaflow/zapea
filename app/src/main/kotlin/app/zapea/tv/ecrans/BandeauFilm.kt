package app.zapea.tv.ecrans

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zapea.coeur.lecture.CauseArret
import app.zapea.coeur.lecture.dureeEcrite
import app.zapea.coeur.lecture.pasFilm
import app.zapea.tv.R
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Seance
import kotlinx.coroutines.delay

private const val RAFRAICHIR_MS = 500L

/** Même place que pour une chaîne : le message finit là, les boutons commencent dessous. */
private const val FIN_DU_MESSAGE = 0.6f
private val HAUTEUR_AFFICHE = 150.dp

/** Temps laissé pour annuler l'épisode suivant. */
internal const val SUITE_S = 10

/** Épisodes qui peuvent partir seuls à la suite. */
private const val SEULS_MAX = 3

/** Actions pendant un film ou un épisode. */
internal class CommandesFilm(
    val position: () -> Long,
    val pause: () -> Unit,
    val sauter: (Long) -> Unit,
    val allerA: (Long) -> Unit,
    val sonEtImage: () -> Unit,
    /** Retour à la liste des épisodes ; nul pour un film. */
    val episodes: (() -> Unit)?,
    /** Nul pour un film, ou s'il n'y a pas de suite connue. */
    val suivant: (() -> Unit)?,
)

/**
 * Le bandeau des chaînes, avec la barre de temps du film. [selection] nulle : il ne fait qu'informer. [gestes] : change
 * à chaque touche, pour que l'endroit visé se voie tout de suite.
 */
@Composable
internal fun BoxScope.BandeauFilm(
    seance: Seance,
    textes: TexteBandeau,
    affiche: ImageBitmap?,
    commandes: CommandesFilm,
    selection: Selection?,
    gestes: Int,
) {
    val position by rememberLu(commandes.position(), gestes, seance.enPause) {
        while (true) {
            value = commandes.position()
            delay(RAFRAICHIR_MS)
        }
    }
    // Un serveur sans sauts n'a pas ces boutons : ils ne feraient rien.
    val sauts = seance.avancer != false
    val pas = pasFilm(0)
    val actions =
        listOfNotNull(
            ActionRonde("film-reculer", Icone.RECULER, R.string.reculer) { commandes.sauter(-pas) }.takeIf { sauts },
            if (seance.enPause) {
                ActionRonde("film-pause", Icone.LECTURE, R.string.reprendre, action = commandes.pause)
            } else {
                ActionRonde("film-pause", Icone.PAUSE, R.string.pause, action = commandes.pause)
            },
            ActionRonde("film-avancer", Icone.AVANCER, R.string.avancer) { commandes.sauter(pas) }.takeIf { sauts },
            ActionRonde("reglages", Icone.SON, R.string.son_et_image, action = commandes.sonEtImage),
            commandes.episodes?.let { ActionRonde("film-episodes", Icone.LISTE, R.string.episodes, action = it) },
            commandes.suivant?.let { ActionRonde("film-suivant", Icone.SUIVANT, R.string.suite, action = it) },
        )
    val tuile: @Composable (Dp) -> Unit = { cote ->
        if (affiche == null) {
            Tuile(seance.nom, null, cote)
        } else {
            val place = Modifier.size(cote * PROPORTION, cote).clip(FormeTuile)
            Image(affiche, null, place, contentScale = ContentScale.Crop)
        }
    }
    CadreBandeau("bandeau-film", tuile, textes, actions, selection, souris = false, plus = null) {
        Texte(dureeEcrite(position), Modifier.testTag("film-position"), taille = 14, lignes = 1)
        val duree = seance.dureeMs
        if (duree > 0) {
            val aller: (Float) -> Unit = { part -> commandes.allerA((duree * part).toLong()) }
            BarreDeTemps(position.toFloat() / duree, Modifier.weight(1f), aller.takeIf { sauts })
            Texte(dureeEcrite(duree), Modifier.testTag("film-duree"), taille = 14, lignes = 1)
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (!sauts) Texte(stringResource(R.string.sans_sauts), taille = 14, lignes = 1, couleur = LesCouleurs.texteDoux)
        if (seance.enPause) {
            val accent = LesCouleurs.accent
            val place = Modifier.testTag("film-en-pause")
            Texte(stringResource(R.string.en_pause), place, taille = 14, lignes = 1, couleur = accent, gras = true)
        }
    }
}

/**
 * Couvre l'image tant qu'il n'y en a pas, ou plus : la dernière ne reste pas après une panne, une fin ou un verrou.
 * [nom] vide : titre verrouillé, rien n'en est dit. [muet] : un panneau est posé au milieu, seul le fond reste.
 * [cote] : panneau posé à côté du texte, ou dessous sur un petit écran, mais jamais dessus.
 */
@Composable
internal fun VoileFilm(
    nom: String,
    dessous: String?,
    affiche: ImageBitmap?,
    messages: List<String>,
    muet: Boolean,
    cote: (@Composable () -> Unit)? = null,
) {
    val couleurs = LesCouleurs
    val mesures = LesMesures
    val teinte = couleurs.teinte(nom)
    Box(Modifier.fillMaxSize().testTag("voile-film")) {
        Spacer(
            Modifier.fillMaxSize().calque().drawWithCache {
                val centre = Offset(size.width / 2, size.height * 0.4f)
                val lueur = listOf(teinte.copy(alpha = LUEUR), teinte.copy(alpha = 0f))
                val halo = Brush.radialGradient(lueur, centre, size.maxDimension * 0.45f)
                onDrawBehind {
                    drawRect(couleurs.fond)
                    drawRect(halo)
                }
            },
        )
        val texte: @Composable (Modifier) -> Unit = { place ->
            if (!muet && nom.isNotEmpty()) TexteDuVoile(nom, dessous, affiche, messages, place)
        }
        val bords = Modifier.fillMaxSize().padding(start = mesures.marge, end = mesures.marge, bottom = mesures.haut)
        when {
            cote == null -> texte(Modifier.fillMaxWidth().fillMaxHeight(FIN_DU_MESSAGE).padding(horizontal = 48.dp))
            mesures.large ->
                Row(bords, Arrangement.spacedBy(24.dp), Alignment.Bottom) {
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        texte(Modifier.fillMaxWidth().fillMaxHeight(FIN_DU_MESSAGE))
                    }
                    cote()
                }
            else ->
                Column(bords, horizontalAlignment = Alignment.End) {
                    Box(Modifier.weight(1f).padding(bottom = 24.dp)) { texte(Modifier.fillMaxSize()) }
                    cote()
                }
        }
    }
}

@Composable
private fun TexteDuVoile(
    nom: String,
    dessous: String?,
    affiche: ImageBitmap?,
    messages: List<String>,
    modifier: Modifier,
) = Column(modifier, Arrangement.Bottom, Alignment.CenterHorizontally) {
    val couleurs = LesCouleurs
    val centre = TextAlign.Center
    // Les textes d'abord : c'est l'affiche qui rapetisse si la place manque.
    val place = Modifier.weight(1f, fill = false).heightIn(max = HAUTEUR_AFFICHE)
    val cadre = place.aspectRatio(PROPORTION, matchHeightConstraintsFirst = true).clip(Forme)
    Affiche(nom, affiche, teinte = nom, verrouillee = false, modifier = cadre, taille = 13)
    val titre = Modifier.padding(top = 16.dp).testTag("film-voile-nom")
    Texte(nom, titre, taille = 28, lignes = 2, gras = true, alignement = centre)
    if (dessous != null) {
        val sien = Modifier.padding(top = 4.dp).testTag("film-voile-ici")
        Texte(dessous, sien, taille = 16, lignes = 2, alignement = centre, couleur = couleurs.texteDoux)
    }
    Column(
        modifier =
            Modifier
                .padding(top = 8.dp)
                .testTag("message-film")
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { messages.forEach { Texte(it, couleur = couleurs.texteDoux, alignement = centre) } }
}

/** Pourquoi il n'y a pas d'image, dit pour un film et non pour une chaîne. Nul : rien à dire. */
@Composable
internal fun messageFilm(seance: Seance): String? {
    val etat = seance.etat
    if (etat is EtatLecture.Image || etat == EtatLecture.Verrou || seance.finie) return null
    val cause = (etat as? EtatLecture.Echec)?.cause
    return when {
        // La vidéo avait commencé, mais ce serveur ne sait pas la reprendre où elle en était.
        cause == CauseArret.MUETTE && seance.avancer == false -> stringResource(R.string.film_coupe)
        cause == CauseArret.MUETTE -> stringResource(R.string.film_muet)
        cause == CauseArret.REFUS -> stringResource(R.string.film_refus)
        cause == CauseArret.ABSENTE -> stringResource(R.string.film_parti)
        else -> messageLecture(etat)
    }
}

/** Sous le message d'une panne. [debut] nul : il n'y a pas de place gardée, « Réessayer » part déjà du début. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoutonsDePanne(
    reessayer: () -> Unit,
    debut: (() -> Unit)?,
    fermer: () -> Unit,
) {
    val selection = rememberSelection("film-reessayer")
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.weight(FIN_DU_MESSAGE))
        FlowRow(
            modifier = Modifier.weight(1f - FIN_DU_MESSAGE).fillMaxWidth().padding(top = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val encore = stringResource(R.string.reessayer)
            Bouton(encore, selection.de("film-reessayer"), principal = true, action = reessayer)
            if (debut != null) {
                Bouton(stringResource(R.string.depuis_le_debut), selection.de("film-debut"), action = debut)
            }
            Bouton(stringResource(R.string.fermer), selection.de("fermer"), action = fermer)
        }
    }
}

/** Façon de proposer l'épisode suivant. */
internal enum class Suite {
    /** Il part sans qu'on y touche, au bout de dix secondes. */
    SEULE,

    /** Il attend : un fichier trop court ou piégé enchaînerait sans fin. */
    PROPOSEE,

    /** Il attend aussi : trois sont déjà partis de suite, sans personne peut-être devant l'écran. */
    TOUJOURS_LA,
}

/** Compte les épisodes partis seuls à la suite (DC-27). */
internal class Enchainement {
    private var seuls = 0

    /** Une touche ou la souris : il y a quelqu'un. */
    fun geste() {
        seuls = 0
    }

    fun parti() {
        seuls++
    }

    /** [enchainer] : le moteur a vu assez de cet épisode pour croire à sa fin. */
    fun suite(enchainer: Boolean): Suite =
        when {
            !enchainer -> Suite.PROPOSEE
            seuls < SEULS_MAX -> Suite.SEULE
            else -> Suite.TOUJOURS_LA
        }
}

/** Fin d'un épisode. [partir] : le compte à rebours est fini ; [lancer] : la personne l'a demandé. */
@Composable
internal fun EncartSuite(
    nom: String,
    suite: Suite,
    partir: () -> Unit,
    lancer: () -> Unit,
    annuler: () -> Unit,
) {
    val selection = rememberSelection("suite-lancer")
    var reste by remember { mutableIntStateOf(SUITE_S) }
    val auBout by rememberUpdatedState(partir)
    Effet(suite) {
        if (suite != Suite.SEULE) return@Effet
        while (reste > 0) {
            delay(1_000)
            reste--
        }
        auBout()
    }
    Panneau(Modifier.width(340.dp).testTag("suite")) {
        val titre =
            when (suite) {
                Suite.SEULE -> stringResource(R.string.suite_dans, reste)
                Suite.PROPOSEE -> stringResource(R.string.suite)
                Suite.TOUJOURS_LA -> stringResource(R.string.toujours_la)
            }
        TitreDePanneau(titre, Modifier.testTag("suite-titre"))
        NoteDePanneau(nom, Modifier.testTag("suite-nom"), lignes = 2)
        val large = Modifier.fillMaxWidth()
        val oui = stringResource(R.string.lancer)
        val non = stringResource(if (suite == Suite.TOUJOURS_LA) R.string.suite_arreter else R.string.annuler)
        Bouton(oui, selection.de("suite-lancer").then(large), principal = true, action = lancer)
        Bouton(non, selection.de("suite-annuler").then(large), action = annuler)
    }
}
