package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.coeur.lecture.Fenetre
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.FicheFilm
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Titre
import app.zapea.tv.listes.BilanFiche

private const val LIGNES_EPISODES = 6
private const val MINUTE_MS = 60_000L
private const val LIGNES_RESUME = 12

/** Au-delà, un titre passe sur deux lignes, plus petit. */
private const val TITRE_COURT = 22

/** Les textes s'arrêtent avant l'affiche, là où le fond est encore sombre. */
internal val LARGEUR_DE_FICHE = 473.dp
private val LARGEUR_DES_SAISONS = 590.dp

/** Affiche d'un film : au milieu de la hauteur, et le haut des textes à la hauteur du sien. */
private const val FILM_X = 0.8f
private const val FILM_Y = 0.5f
private val HAUTEUR_FILM = 363.dp
private val HAUT_DU_FILM = 61.dp

/** Celle d'une série, plus petite et plus haut : ses épisodes ont besoin de la place. */
private const val SERIE_X = 0.845f
private const val SERIE_Y = 0.4f
private val HAUTEUR_SERIE = 300.dp
private val HAUTEUR_PETIT_ECRAN = 150.dp

/** Saisons à gauche, épisodes à droite, déjà rangés par le lecteur de fiches. */
@Stable
private class EtatSaisons(
    episodes: List<Episode>,
) {
    private val parSaison = episodes.groupBy { it.saison }
    val saisons = parSaison.keys.toList()
    var gauche by mutableStateOf(Fenetre(saisons.size, LIGNES_EPISODES))
        private set
    var droite by mutableStateOf(Fenetre(choisis().size, LIGNES_EPISODES))
        private set
    var dansEpisodes by mutableStateOf(false)
        private set

    fun choisis(): List<Episode> = parSaison[saisons.getOrNull(gauche.choisie)].orEmpty()

    fun viserSaison(index: Int) {
        dansEpisodes = false
        if (index == gauche.choisie) return
        gauche = gauche.viser(index)
        droite = Fenetre(choisis().size, LIGNES_EPISODES)
    }

    fun viserEpisode(index: Int) {
        dansEpisodes = true
        droite = droite.viser(index)
    }

    /** Faux quand le bord est atteint. */
    fun deplacer(ecart: Int): Boolean {
        if (dansEpisodes) {
            val avant = droite
            droite = avant.deplacer(ecart)
            return droite != avant
        }
        val avant = gauche.choisie
        viserSaison(gauche.deplacer(ecart).choisie)
        return gauche.choisie != avant
    }

    fun changerDeColonne(episodes: Boolean): Boolean {
        val possible = dansEpisodes != episodes
        dansEpisodes = episodes
        return possible
    }
}

/**
 * Fiche d'un film ou d'une série. [accord] : ce titre est verrouillé, et le code vient d'être donné pour lui seul.
 * [retours] : change au retour d'une autre application, qui a pu arrêter la lecture de la fiche.
 */
@Composable
internal fun FicheTitre(
    titre: Titre,
    accord: Accord?,
    retours: Int,
    services: Services,
    fermer: () -> Unit,
) {
    val films = services.donnees.films
    val enLigne by services.enLigne.observer()
    val marquages by services.donnees.marquages.observer()
    var bilan by remember { mutableStateOf<BilanFiche?>(null) }
    var relance by remember { mutableIntStateOf(0) }
    val selection = rememberSelection("fermer")
    Effet(titre.liste, titre.trace, marquages, relance, enLigne, retours) {
        // Une fiche déjà lue reste, même si le réseau part.
        val lue = bilan
        val actuel = films.actuel(titre)
        if (accord == null && actuel?.verrouille != false) return@Effet fermer()
        if (lue is BilanFiche.Film || lue is BilanFiche.Serie) return@Effet
        bilan = null
        bilan = services.films.fiche(titre, accord)
    }
    val lue = bilan
    val mesures = LesMesures
    val serie = titre.serie
    BoxWithConstraints(Modifier.fillMaxSize().testTag("ecran-fiche")) {
        val affiche: @Composable (Modifier) -> Unit = { AfficheEnGrand(titre, accord, services, it) }
        // Les ondes partent de l'affiche, comme elles partent du logo sur l'accueil.
        val centreX = if (serie) SERIE_X else FILM_X
        val centreY = if (serie) SERIE_Y else FILM_Y
        FondVedette(titre.nom, image = false, bas = 1f, centreX = centreX, centreY = centreY)
        if (mesures.large) {
            val hauteur = if (serie) HAUTEUR_SERIE else HAUTEUR_FILM
            val x = maxWidth * centreX - hauteur * PROPORTION / 2
            affiche(Modifier.offset(x, maxHeight * centreY - hauteur / 2).height(hauteur))
            Heure(rememberMaintenant(services.horloge), surImage = false, mesures)
        }
        Column(
            Modifier
                .fillMaxHeight()
                .padding(mesures.bordsDePage)
                .padding(top = if (mesures.large && !serie) HAUT_DU_FILM else 0.dp),
        ) {
            val genre = (lue as? BilanFiche.Film)?.fiche?.genre ?: (lue as? BilanFiche.Serie)?.fiche?.genre
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!mesures.large) affiche(Modifier.height(HAUTEUR_PETIT_ECRAN))
                Presentation(titre, genre, titre.infos((lue as? BilanFiche.Film)?.fiche), compacte = serie)
            }
            Spacer(Modifier.height(if (serie) 8.dp else 16.dp))
            Boutons {
                // S-28 : « Regarder » ou « Reprendre à… » vient ici, en bouton principal, avant « Fermer ».
                Bouton(stringResource(R.string.fermer), selection.de("fermer"), action = fermer)
                if (lue is BilanFiche.Echec) {
                    Bouton(stringResource(R.string.reessayer), selection.de("fiche-reessayer")) {
                        relance++
                        selection.viser("fermer")
                    }
                }
                if (!enLigne) HorsLigne()
            }
            Spacer(Modifier.height(if (serie) 8.dp else 14.dp))
            Suite(lue)
        }
    }
}

/** Ce que la fiche apporte, sous les boutons : son arrivée ne les déplace pas. */
@Composable
private fun ColumnScope.Suite(lue: BilanFiche?) {
    when (lue) {
        null, BilanFiche.Verrouillee ->
            TexteDePage(stringResource(R.string.chargement), Modifier.testTag("fiche-attente"))
        is BilanFiche.Echec ->
            MessageDePage(stringResource(texteEchecFilms(lue.raison)), Modifier.testTag("fiche-erreur"))
        is BilanFiche.Film -> Resume(lue.fiche.resume, LIGNES_RESUME)
        is BilanFiche.Serie ->
            if (lue.fiche.episodes.isEmpty()) {
                Resume(lue.fiche.resume, LIGNES_RESUME)
                MessageDePage(stringResource(R.string.serie_sans_episode), Modifier.testTag("sans-episode"))
            } else {
                Resume(lue.fiche.resume, 2)
                val saisons = remember(lue) { EtatSaisons(lue.fiche.episodes) }
                val contour = LesMesures.contour
                val place = Modifier.weight(1f).widthIn(max = LARGEUR_DES_SAISONS)
                GrilleSaisons(saisons, place.padding(start = contour, top = 10.dp))
            }
    }
}

/** Sorte et genre en corail, titre, puis ce que l'on sait déjà. La première ligne a sa place dès le début. */
@Composable
private fun Presentation(
    titre: Titre,
    genre: String?,
    infos: String,
    compacte: Boolean,
) {
    val sorte = stringResource(if (titre.serie) R.string.une_serie else R.string.un_film)
    val large = LesMesures.large
    Column(Modifier.widthIn(max = LARGEUR_DE_FICHE).padding(start = LesMesures.contour)) {
        val dessus = if (genre == null) sorte else stringResource(R.string.avec_point, sorte, genre)
        val accent = LesCouleurs.accent
        Texte(dessus, Modifier.testTag("film-genre"), taille = 16, lignes = 1, couleur = accent, gras = true)
        val nom = titre.enClair()
        val taille =
            when {
                !large -> 24
                compacte || nom.length > TITRE_COURT -> 32
                else -> 42
            }
        val place = Modifier.padding(top = 6.dp).testTag("film-nom")
        Texte(nom, place, taille, lignes = 2, gras = true, interligne = 1.1f)
        // Sa place est gardée : ce que le fournisseur ajoute ne doit pas déplacer les boutons.
        val dessous = Modifier.padding(top = 8.dp).heightIn(min = 19.dp).testTag("film-infos")
        Texte(infos, dessous, taille = 16, lignes = 1, couleur = LesCouleurs.texteDoux)
    }
}

@Composable
private fun AfficheEnGrand(
    titre: Titre,
    accord: Accord?,
    services: Services,
    modifier: Modifier,
) = Affiche(
    nom = titre.enClair(),
    image = rememberAffiche(titre, accord, services.affiches, grande = true),
    teinte = titre.nom,
    verrouillee = false,
    modifier = modifier.aspectRatio(PROPORTION, matchHeightConstraintsFirst = true).clip(FormePanneau),
    taille = if (LesMesures.large) 24 else 15,
)

@Composable
private fun ColumnScope.Resume(
    texte: String?,
    lignes: Int,
) {
    if (texte == null) return
    // Jamais plus haut que la place qui reste : la fin est alors coupée par des points de suspension.
    val place = Modifier.weight(1f, fill = false).widthIn(max = LARGEUR_DE_FICHE).padding(start = LesMesures.contour)
    val couleur = LesCouleurs.texteDoux
    Texte(texte, place.testTag("film-resume"), taille = 16, lignes = lignes, couleur = couleur, interligne = 1.4f)
}

/** Année, durée et note : seulement ce que le fournisseur donne. */
@Composable
private fun Titre.infos(fiche: FicheFilm?): String {
    val notee = fiche?.note ?: note
    val duree = fiche?.dureeMs?.takeIf { it >= MINUTE_MS }
    return listOfNotNull(
        fiche?.annee ?: annee,
        duree?.let { duree(it) },
        notee?.let { stringResource(R.string.film_note, it) },
    ).joinToString(" · ")
}

/** Une heure et demie, ou quarante minutes. */
@Composable
internal fun duree(ms: Long): String {
    val minutes = (ms / MINUTE_MS).toInt()
    if (minutes < 60) return stringResource(R.string.duree_minutes, minutes)
    return stringResource(R.string.duree_heures, minutes / 60, minutes % 60)
}

/** Comme la grille des titres : un seul élément reçoit les flèches, et seul le visible existe. */
@Composable
private fun GrilleSaisons(
    etat: EtatSaisons,
    modifier: Modifier,
) {
    val focus = remember { FocusRequester() }
    val saison = nomSaison(etat.saisons[etat.gauche.choisie])
    val choisi = etat.choisis().getOrNull(etat.droite.choisie)
    val episode = if (etat.dansEpisodes) choisi?.enClair() else null
    val annonce = if (episode == null) saison else stringResource(R.string.chaine_annonce, episode, saison)
    Effet(etat) {
        withFrameNanos { }
        focus.requestFocus()
    }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("saisons")
                .semantics { contentDescription = annonce }
                .onKeyEvent { evenement ->
                    val touche = evenement.nativeKeyEvent
                    evenement.type == KeyEventType.KeyDown && etat.traiter(touche.keyCode)
                }.focusRequester(focus)
                .focusProperties { canFocus = true }
                .focusable()
                .defilement { etat.deplacer(it) },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val gauche = Modifier.weight(1f)
        ColonneChoix(etat.gauche, !etat.dansEpisodes, gauche, "saison", etat::viserSaison, null) { i, encre, choisie ->
            UneLigne(nomSaison(etat.saisons[i]), encre, choisie)
        }
        val droite = Modifier.weight(2.6f)
        ColonneChoix(etat.droite, etat.dansEpisodes, droite, "episode", etat::viserEpisode, null) { i, encre, choisie ->
            etat.choisis().getOrNull(i)?.let { UneLigne(it.enClair(), encre, choisie) }
        }
    }
}

private fun EtatSaisons.traiter(touche: Int): Boolean =
    when (touche) {
        KeyEvent.KEYCODE_DPAD_UP -> deplacer(-1)
        KeyEvent.KEYCODE_DPAD_DOWN -> deplacer(1)
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> changerDeColonne(true)
        KeyEvent.KEYCODE_DPAD_LEFT -> changerDeColonne(false)
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> deplacer(-LIGNES_EPISODES)
        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> deplacer(LIGNES_EPISODES)
        else -> false
    }

@Composable
private fun UneLigne(
    texte: String,
    encre: Color,
    choisie: Boolean,
) = Texte(texte, Modifier.padding(horizontal = 13.dp), taille = 17, lignes = 1, couleur = encre, gras = choisie)

@Composable
private fun nomSaison(numero: Int): String =
    if (numero == 0) stringResource(R.string.saison_speciale) else stringResource(R.string.saison, numero)

@Composable
private fun Episode.enClair(): String =
    if (nom.isEmpty()) stringResource(R.string.episode, numero) else stringResource(R.string.episode_titre, numero, nom)
