package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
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
private const val LIGNES_RESUME = 6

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
    val enLigne by services.enLigne.collectAsState()
    val marquages by services.donnees.marquages.collectAsState()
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
    Row(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Fond)
                .padding(horizontal = 48.dp, vertical = 27.dp)
                .testTag("ecran-fiche"),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        AfficheEnGrand(titre, accord, services, Modifier.weight(1f))
        Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Texte(titre.enClair(), Modifier.testTag("film-nom"), taille = 28, lignes = 2)
            val lue = bilan
            val infos = titre.infos((lue as? BilanFiche.Film)?.fiche, (lue as? BilanFiche.Serie)?.fiche?.genre)
            if (infos.isNotEmpty()) Texte(infos, Modifier.testTag("film-infos"), lignes = 1)
            Boutons {
                Bouton(stringResource(R.string.fermer), selection.de("fermer"), action = fermer)
                if (lue is BilanFiche.Echec) {
                    Bouton(stringResource(R.string.reessayer), selection.de("fiche-reessayer")) {
                        relance++
                        selection.viser("fermer")
                    }
                }
                if (!enLigne) Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
            }
            when (lue) {
                null, BilanFiche.Verrouillee ->
                    Texte(stringResource(R.string.chargement), Modifier.testTag("fiche-attente"))
                is BilanFiche.Echec ->
                    Texte(stringResource(texteEchecFilms(lue.raison)), Modifier.testTag("fiche-erreur"))
                is BilanFiche.Film -> Resume(lue.fiche.resume, LIGNES_RESUME * 2)
                is BilanFiche.Serie -> {
                    Resume(lue.fiche.resume, 2)
                    if (lue.fiche.episodes.isEmpty()) {
                        Texte(stringResource(R.string.serie_sans_episode), Modifier.testTag("sans-episode"))
                    } else {
                        val saisons = remember(lue) { EtatSaisons(lue.fiche.episodes) }
                        GrilleSaisons(saisons, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AfficheEnGrand(
    titre: Titre,
    accord: Accord?,
    services: Services,
    modifier: Modifier,
) {
    val image = rememberAffiche(titre, accord, services.affiches)
    Box(modifier.fillMaxHeight().clip(Forme).background(FondBouton), contentAlignment = Alignment.Center) {
        if (image == null) {
            Texte(titre.enClair(), Modifier.padding(12.dp), taille = 20, lignes = 6)
        } else {
            Image(image, contentDescription = null, modifier = Modifier.fillMaxSize().testTag("affiche"))
        }
    }
}

@Composable
private fun Resume(
    texte: String?,
    lignes: Int,
) {
    if (texte != null) Texte(texte, Modifier.testTag("film-resume"), lignes = lignes)
}

/** Année, durée, note et genre : seulement ce que le fournisseur donne. */
@Composable
private fun Titre.infos(
    fiche: FicheFilm?,
    genreSerie: String?,
): String {
    val notee = fiche?.note ?: note
    val duree = fiche?.dureeMs?.takeIf { it >= MINUTE_MS }
    return listOfNotNull(
        fiche?.annee ?: annee,
        duree?.let { duree(it) },
        notee?.let { stringResource(R.string.film_note, it) },
        fiche?.genre ?: genreSerie,
    ).joinToString(" · ")
}

@Composable
private fun duree(ms: Long): String {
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
        ColonneChoix(etat.gauche, !etat.dansEpisodes, Modifier.weight(1f), "saison", etat::viserSaison, null) {
            Ligne(nomSaison(etat.saisons[it]))
        }
        ColonneChoix(etat.droite, etat.dansEpisodes, Modifier.weight(2f), "episode", etat::viserEpisode, null) {
            etat.choisis().getOrNull(it)?.let { episode -> Ligne(episode.enClair()) }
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
private fun Ligne(texte: String) = Texte(texte, Modifier.padding(horizontal = 8.dp), lignes = 1)

@Composable
private fun nomSaison(numero: Int): String =
    if (numero == 0) stringResource(R.string.saison_speciale) else stringResource(R.string.saison, numero)

@Composable
private fun Episode.enClair(): String =
    if (nom.isEmpty()) stringResource(R.string.episode, numero) else stringResource(R.string.episode_titre, numero, nom)
