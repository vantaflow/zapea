package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.coeur.lecture.Fenetre
import app.zapea.coeur.lecture.dureeEcrite
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.FicheFilm
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Avancement
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.aRegarder
import app.zapea.tv.donnees.video
import app.zapea.tv.listes.BilanFiche
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val LIGNES_EPISODES = 6
private const val LIRE = "film-lire"

/** Une fiche déjà en route arrive en général avant ; au-delà, le film part sans elle. */
private const val ATTENTE_FICHE_MS = 3_000L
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

/** Écart gardé entre les boutons et l'affiche, puis nom d'un rond, au-dessus de lui. */
private val AVANT_L_AFFICHE = 10.dp
private val HAUTEUR_DU_NOM = 31.dp

/** Saisons à gauche, épisodes à droite, déjà rangés par le lecteur de fiches. */
@Stable
private class EtatSaisons(
    private val episodes: List<Episode>,
) {
    private val parSaison = episodes.groupBy { it.saison }
    val saisons = parSaison.keys.toList()
    var gauche by mutableStateOf(Fenetre(saisons.size, LIGNES_EPISODES))
        private set
    var droite by mutableStateOf(Fenetre(choisis().size, LIGNES_EPISODES))
        private set
    var dansEpisodes by mutableStateOf(false)
        private set

    /** Où en est chaque épisode ; vide tant que ce n'est pas lu. */
    private var avancements by mutableStateOf(emptyMap<Episode, Avancement>())
    private var place = false

    val choisi: Episode? get() = choisis().getOrNull(droite.choisie)

    fun choisis(): List<Episode> = parSaison[saisons.getOrNull(gauche.choisie)].orEmpty()

    fun avancement(episode: Episode): Avancement? = avancements[episode]

    /**
     * [lus] : dans l'ordre des épisodes. La première fois, se place sur [dernier], celui que l'on vient de quitter,
     * sinon sur celui à regarder ; ensuite, la personne a peut-être déjà choisi.
     */
    fun situer(
        lus: List<Avancement?>,
        dernier: Episode?,
    ) {
        avancements = episodes.zip(lus).mapNotNull { (episode, lu) -> lu?.let { episode to it } }.toMap()
        if (place) return
        place = true
        val voulu = dernier ?: episodes.getOrNull(aRegarder(lus)) ?: return
        gauche = gauche.viser(saisons.indexOf(voulu.saison))
        droite = Fenetre(choisis().size, LIGNES_EPISODES).viser(choisis().indexOf(voulu))
        // Rien de commencé : la série se parcourt d'abord par ses saisons.
        dansEpisodes = dernier != null || avancements.isNotEmpty()
    }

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
    porte: PorteFilms,
    retours: Int,
    services: Services,
    fermer: () -> Unit,
) {
    val accord = porte.accord
    val films = services.donnees.films
    val positions = services.donnees.positions
    val portee = rememberPortee()
    val devant = rememberDevant()
    val enLigne by services.enLigne.observer()
    val marquages by services.donnees.marquages.observer()
    val changements by films.changements.observer()
    val gardees by positions.changements.observer()
    var relance by remember { mutableIntStateOf(0) }
    val selection = rememberSelection(if (titre.serie) "fermer" else LIRE)
    Effet(titre.liste, titre.trace, marquages, relance, enLigne, retours) {
        // Une fiche déjà lue reste, même si le réseau part.
        val lue = porte.bilan
        val actuel = films.actuel(titre)
        if (accord == null && actuel?.verrouille != false) return@Effet fermer()
        if (lue is BilanFiche.Film || lue is BilanFiche.Serie) return@Effet
        porte.bilan = null
        porte.bilan = services.films.fiche(titre, accord)
    }
    Effet(changements) {
        // Une mise à jour a pu le verrouiller. S'il manque un instant pendant qu'elle s'écrit, la fiche reste.
        if (accord == null && films.actuel(titre)?.verrouille == true) fermer()
    }
    val lue = porte.bilan
    val episodes = (lue as? BilanFiche.Serie)?.fiche?.episodes.orEmpty()
    val saisons = remember(lue) { episodes.takeIf { it.isNotEmpty() }?.let { EtatSaisons(it) } }
    var avancee by remember { mutableStateOf<Avancee?>(null) }
    Effet(gardees, saisons) {
        if (titre.serie) {
            val dernier = porte.derniere?.let { video -> episodes.firstOrNull { titre.video(it).designe(video) } }
            saisons?.situer(positions.avancements(titre, episodes), dernier)
            avancee = Avancee(null)
        } else {
            avancee = Avancee(positions.avancement(titre.video()))
        }
    }
    val favoris = services.donnees.favoris
    val poses by favoris.changements.observer()
    val favori by rememberLu<Boolean?>(null, titre.liste, titre.trace, poses) { value = favoris.est(titre) }
    // Les boutons attendent de savoir s'il faut reprendre : ils ne changent pas de nom sous le doigt.
    val pret = avancee != null && favori != null
    Effet(pret) { if (pret && saisons == null) selection.viser(if (titre.serie) "fermer" else LIRE) }
    val lancer: (Episode?, Avancement?) -> Unit = { episode, avancement ->
        portee.launch {
            // Sa durée démasque un message envoyé à la place du film ; mais un fournisseur lent ne doit pas l'empêcher.
            withTimeoutOrNull(ATTENTE_FICHE_MS) { snapshotFlow { porte.bilan }.first { it != null } }
            // Un second appui pendant cette attente, ou une autre application passée devant : rien ne s'ouvre.
            if (porte.mode != ModeFilms.FICHE || !devant()) return@launch
            porte.lire(titre.demande(accord, porte.bilan, avancement, episode))
        }
    }
    val mesures = LesMesures
    val serie = titre.serie
    BoxWithConstraints(Modifier.fillMaxSize().testTag("ecran-fiche")) {
        val affiche: @Composable (Modifier) -> Unit = { AfficheEnGrand(titre, accord, services, it) }
        // Les ondes partent de l'affiche, comme elles partent du logo sur l'accueil.
        val centreX = if (serie) SERIE_X else FILM_X
        val centreY = if (serie) SERIE_Y else FILM_Y
        FondVedette(titre.nom, image = false, bas = 1f, centreX = centreX, centreY = centreY)
        val hauteur = if (serie) HAUTEUR_SERIE else HAUTEUR_FILM
        val x = maxWidth * centreX - hauteur * PROPORTION / 2
        // Les boutons passent à la ligne avant l'affiche.
        val borne = x - (mesures.contenu - mesures.contour) - AVANT_L_AFFICHE
        if (mesures.large) {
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
                val vu = stringResource(R.string.vu).takeIf { avancee?.film?.vu == true }
                val infos = listOfNotNull(titre.infos((lue as? BilanFiche.Film)?.fiche).ifEmpty { null }, vu)
                Presentation(titre, genre, infos.joinToString(" · "), compacte = serie)
            }
            Spacer(Modifier.height(if (serie) 8.dp else 16.dp))
            Box(if (mesures.large) Modifier.widthIn(max = borne) else Modifier) {
                Boutons {
                    if (!pret) return@Boutons
                    val episode = saisons?.choisi
                    if (!titre.serie) {
                        PourLire(null, avancee?.film, selection) { lancer(null, it) }
                    } else if (episode != null) {
                        PourLire(episode, saisons.avancement(episode), selection) { lancer(episode, it) }
                    }
                    val aime = favori == true
                    val texte = stringResource(if (aime) R.string.favori_retirer else R.string.favori_ajouter)
                    RondNomme(Icone.FAVORI, texte, selection.de("film-favori"), plein = aime) {
                        portee.launch { if (aime) favoris.retirer(titre) else favoris.poser(titre) }
                    }
                    RondNomme(Icone.FERMER, stringResource(R.string.fermer), selection.de("fermer"), action = fermer)
                    if (lue is BilanFiche.Echec) {
                        Bouton(stringResource(R.string.reessayer), selection.de("fiche-reessayer")) {
                            relance++
                            selection.viser("fermer")
                        }
                    }
                    if (!enLigne) HorsLigne()
                }
            }
            Spacer(Modifier.height(if (serie) 8.dp else 14.dp))
            Apport(lue, saisons) { episode -> lancer(episode, saisons?.avancement(episode)) }
        }
    }
}

/**
 * Rond dont le nom paraît au-dessus quand il est choisi, comme dans le bandeau, sans rien déplacer. En toutes lettres,
 * ces boutons passeraient sous l'affiche.
 */
@Composable
private fun RondNomme(
    icone: Icone,
    nom: String,
    modifier: Modifier,
    plein: Boolean = false,
    action: () -> Unit,
) {
    val mesures = LesMesures
    var choisi by remember { mutableStateOf(false) }
    Box(Modifier.size(mesures.rond + mesures.contour * 2), contentAlignment = Alignment.TopCenter) {
        val suivi = modifier.onFocusChanged { choisi = it.isFocused }
        BoutonRond(icone, nom, suivi, surImage = true, plein = plein, action = action)
        if (choisi) {
            Pastille(Modifier.wrapContentWidth(unbounded = true).offset(y = -HAUTEUR_DU_NOM), LesCouleurs.panneau) {
                // Le lecteur d'écran a déjà lu ce nom sur le bouton.
                val muet = Modifier.testTag("rond-nom").semantics { hideFromAccessibility() }
                Texte(nom, muet, taille = 14, lignes = 1)
            }
        }
    }
}

/** Ce que la télé sait du film ; nul s'il n'a jamais été commencé, ou pour une série, dont chaque épisode a le sien. */
private class Avancee(
    val film: Avancement?,
)

/**
 * Regarder, ou reprendre là où l'on s'était arrêté, avec de quoi repartir du début. [episode] : celui choisi dans la
 * liste, nul pour un film. [lancer] reçoit l'endroit d'où partir, nul pour le début.
 */
@Composable
private fun PourLire(
    episode: Episode?,
    avancement: Avancement?,
    selection: Selection,
    lancer: (Avancement?) -> Unit,
) {
    val reprise = avancement?.takeIf { it.aReprendre }
    val ou = reprise?.let { endroit(it.positionMs) }
    val texte =
        when {
            ou == null && episode == null -> stringResource(R.string.regarder)
            ou == null -> stringResource(R.string.regarder_episode, episode!!.numero)
            episode == null -> stringResource(R.string.reprendre_a, ou)
            else -> stringResource(R.string.reprendre_episode, episode.numero, ou)
        }
    // Celui d'un épisode dit plus de choses : un peu plus petit, tout tient encore sur une ligne.
    val taille = if (episode == null) 18 else 17
    Bouton(texte, selection.de(LIRE), taille, principal = true) { lancer(avancement) }
    if (reprise != null) {
        Bouton(stringResource(R.string.depuis_le_debut), selection.de("film-debut"), taille) { lancer(null) }
    }
}

/** « 42 min », ou à la seconde près si le film vient de commencer. */
@Composable
private fun endroit(ms: Long): String = if (ms < MINUTE_MS) dureeEcrite(ms) else duree(ms)

/** Ce que la fiche apporte, sous les boutons : son arrivée ne les déplace pas. */
@Composable
private fun ColumnScope.Apport(
    lue: BilanFiche?,
    saisons: EtatSaisons?,
    lancer: (Episode) -> Unit,
) {
    when (lue) {
        null, BilanFiche.Verrouillee ->
            TexteDePage(stringResource(R.string.chargement), Modifier.testTag("fiche-attente"))
        is BilanFiche.Echec ->
            MessageDePage(stringResource(texteEchecFilms(lue.raison)), Modifier.testTag("fiche-erreur"))
        is BilanFiche.Film -> Resume(lue.fiche.resume, LIGNES_RESUME)
        is BilanFiche.Serie ->
            if (saisons == null) {
                Resume(lue.fiche.resume, LIGNES_RESUME)
                MessageDePage(stringResource(R.string.serie_sans_episode), Modifier.testTag("sans-episode"))
            } else {
                Resume(lue.fiche.resume, 2)
                val contour = LesMesures.contour
                val place = Modifier.weight(1f).widthIn(max = LARGEUR_DES_SAISONS)
                GrilleSaisons(saisons, place.padding(start = contour, top = 10.dp), lancer)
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
    lancer: (Episode) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val saison = nomSaison(etat.saisons[etat.gauche.choisie])
    val choisi = etat.choisi?.takeIf { etat.dansEpisodes }
    val vu = stringResource(R.string.vu).takeIf { choisi != null && etat.avancement(choisi)?.vu == true }
    val annonce = listOfNotNull(choisi?.enClair(), vu, saison).joinToString()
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
                    val touche = evenement.nativeKeyEvent.keyCode
                    val appui = evenement.type == KeyEventType.KeyDown
                    if (touche in VALIDER) {
                        // Au relâchement : la même touche ne doit pas agir aussi pendant la vidéo.
                        if (!appui && !etat.changerDeColonne(true)) etat.choisi?.let(lancer)
                        true
                    } else {
                        appui && etat.traiter(touche)
                    }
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
        val choisir: (Int) -> Unit = {
            etat.viserEpisode(it)
            etat.choisi?.let(lancer)
        }
        ColonneChoix(etat.droite, etat.dansEpisodes, droite, "episode", choisir, null) { i, encre, choisie ->
            etat.choisis().getOrNull(i)?.let {
                UneLigne(it.enClair(), encre, choisie)
                val surAccent = choisie && etat.dansEpisodes
                etat.avancement(it)?.let { lu -> OuEnEst(lu, encre, surAccent) }
            }
        }
    }
}

private fun EtatSaisons.traiter(touche: Int): Boolean =
    when (touche) {
        KeyEvent.KEYCODE_DPAD_UP -> deplacer(-1)
        KeyEvent.KEYCODE_DPAD_DOWN -> deplacer(1)
        KeyEvent.KEYCODE_DPAD_RIGHT -> changerDeColonne(true)
        KeyEvent.KEYCODE_DPAD_LEFT -> changerDeColonne(false)
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> deplacer(-LIGNES_EPISODES)
        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> deplacer(LIGNES_EPISODES)
        else -> false
    }

@Composable
private fun RowScope.UneLigne(
    texte: String,
    encre: Color,
    choisie: Boolean,
) {
    val place = Modifier.weight(1f).padding(horizontal = 13.dp)
    Texte(texte, place, taille = 17, lignes = 1, couleur = encre, gras = choisie)
}

/** Vu, avec un mot et un signe ; commencé, avec la part déjà regardée. Rien pour ce qui n'a pas été ouvert. */
@Composable
private fun RowScope.OuEnEst(
    lu: Avancement,
    encre: Color,
    surAccent: Boolean,
) {
    val place = Modifier.align(Alignment.CenterVertically).padding(end = 13.dp)
    if (lu.aReprendre && lu.dureeMs > 0) {
        val couleurs = LesCouleurs
        val couleur = if (surAccent) couleurs.surAccent else couleurs.accent
        val piste = if (surAccent) couleurs.surAccent.copy(alpha = 0.25f) else couleurs.piste
        Barre(lu.positionMs.toFloat() / lu.dureeMs, place.width(60.dp), 4.dp, couleur, piste)
    } else if (lu.vu) {
        Row(place, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Dessin(Icone.VU, encre, cote = 16.dp)
            Texte(stringResource(R.string.vu), taille = 14, lignes = 1, couleur = encre)
        }
    }
}

@Composable
private fun nomSaison(numero: Int): String =
    if (numero == 0) stringResource(R.string.saison_speciale) else stringResource(R.string.saison, numero)

@Composable
private fun Episode.enClair(): String =
    if (nom.isEmpty()) stringResource(R.string.episode, numero) else stringResource(R.string.episode_titre, numero, nom)
