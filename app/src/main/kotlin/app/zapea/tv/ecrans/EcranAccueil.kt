package app.zapea.tv.ecrans

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.lecture.depuisLeDebut
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Commence
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.Vision
import app.zapea.tv.listes.Affiches
import app.zapea.tv.listes.Logos
import kotlinx.coroutines.delay

private const val MINUTE_MS = 60_000L

/** Pendant un défilement rapide, aucune image n'est demandée. */
private const val REPOS_IMAGE_MS = 150L

/** Tailles du titre : sur une ligne s'il y tient, sinon plus petit, sur deux. */
private const val TITRE = 42
private const val TITRE_LONG = 32
private const val TITRE_PETIT_ECRAN = 28
private val GRANDE_TUILE = 124.dp

/** Titre d'une rangée, écarts et contours compris ; sert à placer le fondu du fond. */
private val TITRE_DE_RANGEE = 30.dp
private val ENTRE_RANGEES = 12.dp

/** Éléments de l'accueil où la sélection peut être. */
private const val REGARDER = "regarder"
private const val DEPUIS_DEBUT = "depuis-debut"
private const val AJOUTER = "ajouter"
private const val VOS_LISTES = "vos-listes"
private const val CHAINES = "accueil-chaines"
private const val FILMS = "accueil-films"

/** Ce que l'on fait depuis l'accueil. */
internal class ActionsAccueil(
    val regarder: (Regard) -> Unit,
    val depuisLeDebut: (Regard, Programme) -> Unit,
    /** Vrai si la touche OK est encore maintenue. */
    val options: (Cible, clavier: Boolean) -> Unit,
    val film: (Vise) -> Unit,
    val ouvrir: (Ecran) -> Unit,
    val aller: (Principal) -> Unit,
)

/**
 * Premier écran : la dernière chaîne en grand, les chaînes en ce moment, les films commencés. [vision] : la chaîne
 * ouverte, dont l'image se voit derrière ; l'accueil n'en ouvre jamais. [retrouver] : où mettre la sélection d'abord.
 */
@Composable
internal fun EcranAccueil(
    etat: EtatAccueil,
    services: Services,
    menu: EtatMenu,
    vision: Vision?,
    enLigne: Boolean,
    retrouver: Retrouver?,
    actions: ActionsAccueil,
) {
    val maintenant = rememberMaintenant(services.horloge)
    val vedette = etat.vedette
    val passe = etat.fiche?.actuel?.takeIf { vision?.regard?.revue == null }
    val aRevoir = passe?.programme?.takeIf { vedette?.chaine?.peutReprendre(it, maintenant) == true }
    val premier =
        when {
            vedette != null -> REGARDER
            etat.listes == 0 -> AJOUTER
            else -> VOS_LISTES
        }
    val presents =
        listOfNotNull(
            premier,
            DEPUIS_DEBUT.takeIf { aRevoir != null },
            CHAINES.takeIf { etat.chaines.isNotEmpty() },
            FILMS.takeIf { etat.nombreDeFilms > 0 },
        )
    val selection = rememberSelection(premier)
    Effet(Unit) {
        // Après la sélection de départ, qui se place à la première image.
        withFrameNanos { }
        when (retrouver) {
            null -> selection.viser(premier)
            Retrouver.LaChaine -> selection.viser(CHAINES.takeIf { it in presents } ?: premier)
            is Retrouver.UnFilm -> selection.viser(if (etat.viserFilm(retrouver.vise)) FILMS else premier)
            is Retrouver.DansLeMenu -> menu.viser(retrouver.ecran)
        }
    }
    // Une rangée ou un bouton vient de partir avec la sélection.
    Effet(presents) { if (selection.courant !in presents && !menu.dedans) selection.viser(premier) }

    val image = (vision?.etat as? EtatLecture.Image)?.ratio ?: 0f
    val mesures = LesMesures
    AvecMenu(
        ici = Principal.ACCUEIL,
        services = services,
        menu = menu,
        aller = actions.aller,
        versContenu = { selection.demander() },
        fond = Modifier.testTag("accueil"),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Borné : sur un écran très bas, les rangées prendraient toute la hauteur.
            val bas = (1f - (hauteurDesRangees(etat, mesures) + mesures.haut) / maxHeight).coerceIn(0.1f, 1f)
            val nom = if (vedette == null) stringResource(R.string.nom_application) else vedette.chaine.nom
            FondVedette(nom, image > 0f, bas)
            if (vedette != null && image == 0f && mesures.large) {
                val logo = rememberLogo(vedette.chaine, services.logos, grand = true)
                val x = maxWidth * CENTRE_X - GRANDE_TUILE / 2
                val y = maxHeight * bas * CENTRE_Y - GRANDE_TUILE / 2
                Tuile(nom, logo, GRANDE_TUILE, Modifier.offset(x, y))
            }
            // Les éléments à choisir commencent tous au même endroit, contour compris : « Gauche » mène au menu.
            val bord = mesures.contenu - mesures.contour
            Column(Modifier.fillMaxSize().padding(start = bord, top = mesures.haut, bottom = mesures.haut)) {
                Column(
                    modifier = Modifier.weight(1f).widthIn(max = mesures.texte + mesures.contour),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (vedette == null) {
                        SansChaine(etat, enLigne, selection, actions)
                    } else {
                        EnGrand(vedette, vision, etat, enLigne, services.logos, mesures)
                        BoutonsVedette(vedette, passe?.programme, aRevoir, maintenant, selection, actions)
                    }
                }
                val haut = selection.demandeur(premier)
                val sorties = Modifier.focusProperties { left = menu.demandeur(Principal.ACCUEIL) }
                if (etat.chaines.isNotEmpty()) {
                    TitreDeRangee(R.string.vos_chaines)
                    val place = selection.de(CHAINES).then(sorties).focusProperties { up = haut }
                    RangeeDeChaines(etat, services.logos, maintenant, actions, place)
                }
                if (etat.nombreDeFilms > 0) {
                    val titre = if (etat.favoris.isEmpty()) R.string.reprendre_film else R.string.vos_films
                    TitreDeRangee(titre, Modifier.padding(top = ENTRE_RANGEES).testTag("titre-films"))
                    val dessus = if (etat.chaines.isEmpty()) haut else selection.demandeur(CHAINES)
                    val place = selection.de(FILMS).then(sorties).focusProperties { up = dessus }
                    RangeeDeFilms(etat, services.affiches, actions, place)
                }
            }
            Heure(maintenant, image > 0f, mesures)
        }
    }
}

private fun hauteurDesRangees(
    etat: EtatAccueil,
    mesures: Mesures,
): Dp {
    val contours = mesures.contour * 2
    val chaines = if (etat.chaines.isEmpty()) 0.dp else TITRE_DE_RANGEE + mesures.hauteurChaine + contours
    val films = if (etat.nombreDeFilms == 0) 0.dp else TITRE_DE_RANGEE + mesures.hauteurFilm + contours + ENTRE_RANGEES
    return chaines + films
}

@Composable
internal fun BoxScope.Heure(
    maintenant: Long,
    surImage: Boolean,
    mesures: Mesures,
) {
    // Les marges de la pastille débordent : c'est l'heure qui s'aligne sur le bord.
    val place = Modifier.align(Alignment.TopEnd).padding(top = mesures.haut - 6.dp, end = mesures.marge - 14.dp)
    Horloge(maintenant, surImage, place)
}

/** Vrai s'il faut proposer « Depuis le début » pour ce [programme], qui passe encore. */
internal fun Chaine.peutReprendre(
    programme: Programme,
    maintenant: Long,
) = !verrouillee && depuisLeDebut(relecture, relectureJours, programme.debut, maintenant)

/** Tuile, nom et état, puis le programme en grand et son résumé. Sans programme connu, le nom prend sa place. */
@Composable
private fun EnGrand(
    vedette: Regard,
    vision: Vision?,
    etat: EtatAccueil,
    enLigne: Boolean,
    logos: Logos,
    mesures: Mesures,
) {
    val chaine = vedette.chaine
    val nom = chaine.nomLisible()
    val revue = vision?.regard?.revue
    val passe = etat.fiche?.actuel?.takeIf { revue == null }
    val titre = if (revue != null) revue.titre else passe?.programme?.titre
    Column(Modifier.padding(start = mesures.contour)) {
        Row(horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Tuile(chaine.nom, rememberLogo(chaine, logos), 36.dp)
            if (titre != null) {
                Texte(nom, Modifier.testTag("vedette-nom").widthIn(max = 170.dp), 16, lignes = 1, gras = true)
            }
            when {
                !enLigne ->
                    Texte(
                        stringResource(R.string.hors_ligne),
                        Modifier.testTag("hors-ligne"),
                        taille = 16,
                        couleur = LesCouleurs.texteDoux,
                    )
                revue != null -> Etat(R.string.revoir_marque)
                !chaine.verrouillee -> Etat(R.string.en_direct)
            }
        }
        val deux = GrandTitre(titre ?: nom, mesures)
        val resume = passe?.resume
        if (resume != null) {
            // Sans rangée de films, la place rendue sert à en lire plus.
            val lignes = (if (deux) 1 else 2) + if (etat.nombreDeFilms == 0) 2 else 0
            Texte(
                resume,
                Modifier.padding(top = 8.dp).testTag("vedette-resume"),
                taille = 16,
                lignes = lignes,
                couleur = LesCouleurs.texteDoux,
                interligne = 1.35f,
            )
        }
    }
}

@Composable
private fun Etat(texte: Int) {
    val accent = LesCouleurs.accent
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(FormeRonde).background(accent))
        Texte(stringResource(texte), Modifier.testTag("vedette-etat"), taille = 16, couleur = accent, gras = true)
    }
}

/** Rend vrai s'il a fallu deux lignes. */
@Composable
private fun GrandTitre(
    texte: String,
    mesures: Mesures,
): Boolean {
    val mesureur = rememberTextMeasurer()
    val style = TextStyle(fontSize = enSp(TITRE), fontWeight = FontWeight.Bold)
    val largeur = with(LocalDensity.current) { mesures.texte.toPx() }
    val tient =
        remember(texte, style, largeur) {
            val lu = mesureur.measure(texte, style, softWrap = false, maxLines = 1)
            lu.size.width <= largeur
        }
    val taille =
        when {
            !mesures.large -> TITRE_PETIT_ECRAN
            tient -> TITRE
            else -> TITRE_LONG
        }
    val deux = taille != TITRE
    Texte(
        texte,
        Modifier.padding(top = 9.dp).testTag("vedette-titre"),
        taille = taille,
        lignes = if (deux) 2 else 1,
        gras = true,
        interligne = 1.1f,
    )
    return deux
}

@Composable
private fun BoutonsVedette(
    vedette: Regard,
    programme: Programme?,
    aRevoir: Programme?,
    maintenant: Long,
    selection: Selection,
    actions: ActionsAccueil,
) {
    Box(Modifier.padding(top = 12.dp)) {
        Boutons {
            Bouton(stringResource(R.string.regarder), selection.de(REGARDER), taille = 17, principal = true) {
                actions.regarder(vedette)
            }
            if (aRevoir != null) {
                Bouton(stringResource(R.string.depuis_le_debut), selection.de(DEPUIS_DEBUT), taille = 17) {
                    actions.depuisLeDebut(vedette, aRevoir)
                }
            }
            if (programme != null) {
                val texte = reste(programme.fin - maintenant)
                Texte(texte, Modifier.testTag("vedette-reste"), taille = 15, couleur = LesCouleurs.texteDoux)
            }
        }
    }
}

/** Court, pour tenir à côté des boutons. Une minute entamée compte encore. */
@Composable
private fun reste(ms: Long): String {
    val minutes = maxOf(1, (ms + MINUTE_MS - 1) / MINUTE_MS).toInt()
    if (minutes < 60) return stringResource(R.string.reste_minutes, minutes)
    return stringResource(R.string.reste_heures, minutes / 60, minutes % 60)
}

/** Aucune liste, listes désactivées, ou aucune chaîne à montrer : dit quoi faire, avec un bouton. */
@Composable
private fun SansChaine(
    etat: EtatAccueil,
    enLigne: Boolean,
    selection: Selection,
    actions: ActionsAccueil,
) {
    val (nom, titre) =
        when {
            etat.listes == 0 -> "aucune-liste" to R.string.aucune_liste
            etat.montrees == 0 -> "listes-desactivees" to R.string.listes_desactivees
            else -> "aucune-chaine" to R.string.aucune_chaine
        }
    val suite =
        when {
            etat.listes == 0 -> R.string.accueil_sans_liste
            etat.montrees == 0 -> null
            else -> R.string.accueil_sans_chaine
        }
    Column(Modifier.padding(start = LesMesures.contour, bottom = 16.dp)) {
        Texte(stringResource(titre), Modifier.testTag(nom), taille = 32, lignes = 2, gras = true, interligne = 1.1f)
        if (suite != null) {
            val doux = LesCouleurs.texteDoux
            Texte(stringResource(suite), Modifier.padding(top = 8.dp), couleur = doux, interligne = 1.35f)
        }
        if (!enLigne) {
            val place = Modifier.padding(top = 8.dp).testTag("hors-ligne")
            Texte(stringResource(R.string.hors_ligne), place, couleur = LesCouleurs.texteDoux)
        }
    }
    if (etat.listes == 0) {
        Bouton(stringResource(R.string.ajouter_liste), selection.de(AJOUTER), principal = true) {
            actions.ouvrir(Ecran.AJOUTER)
        }
    } else {
        Bouton(stringResource(R.string.vos_listes), selection.de(VOS_LISTES), principal = true) {
            actions.ouvrir(Ecran.LISTES)
        }
    }
}

@Composable
private fun TitreDeRangee(
    texte: Int,
    modifier: Modifier = Modifier,
) {
    val place = modifier.padding(start = LesMesures.contour, bottom = 5.dp)
    Texte(stringResource(texte), place, taille = 18, lignes = 1, gras = true)
}

@Composable
private fun RangeeDeChaines(
    etat: EtatAccueil,
    logos: Logos,
    maintenant: Long,
    actions: ActionsAccueil,
    modifier: Modifier,
) {
    val mesures = LesMesures
    val choisie = etat.chaine
    val nom = choisie?.regard?.chaine?.nomLisible()
    val titre = choisie?.enCours?.titre
    RangeeCartes(
        nom = "carte-chaine",
        fenetre = etat.placeChaines,
        annonce = listOfNotNull(nom, titre).joinToString(),
        largeur = mesures.largeurChaine,
        hauteur = mesures.hauteurChaine,
        deplacer = etat::deplacerChaines,
        valider = { etat.chaine?.let { actions.regarder(it.regard) } },
        viser = etat::viserChaine,
        options = { clavier -> etat.chaine?.let { actions.options(Cible.UneChaine(it.regard.chaine), clavier) } },
        modifier = modifier,
    ) { rang -> etat.chaines.getOrNull(rang)?.let { UneChaine(it, logos, maintenant) } }
}

/** Sans programme connu, le nom prend sa place, et rien n'indique un avancement. */
@Composable
private fun UneChaine(
    carte: CarteChaine,
    logos: Logos,
    maintenant: Long,
) {
    val couleurs = LesCouleurs
    val chaine = carte.regard.chaine
    val nom = chaine.nomLisible()
    val programme = carte.enCours
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(couleurs.carte(chaine.nom))
                .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Tuile(chaine.nom, rememberLogo(chaine, logos), 29.dp)
            Column {
                if (programme != null) Texte(nom, taille = 12, lignes = 1, couleur = couleurs.texteDoux)
                val lignes = if (programme == null) 2 else 1
                Texte(programme?.titre ?: nom, taille = 14, lignes = lignes, gras = true)
            }
        }
        if (programme != null) {
            Barre(programme.part(maintenant))
        }
    }
}

@Composable
private fun RangeeDeFilms(
    etat: EtatAccueil,
    affiches: Affiches,
    actions: ActionsAccueil,
    modifier: Modifier,
) {
    val mesures = LesMesures
    RangeeCartes(
        nom = "carte-film",
        fenetre = etat.placeFilms,
        annonce = etat.film?.nomLisible() ?: etat.favori?.enClair().orEmpty(),
        largeur = mesures.largeurFilm,
        hauteur = mesures.hauteurFilm,
        deplacer = etat::deplacerFilms,
        valider = { etat.titreChoisi?.let(actions.film) },
        viser = { rang -> etat.viserFilm(rang) },
        options = null,
        modifier = modifier,
    ) { rang ->
        val film = etat.films.getOrNull(rang)
        val favori = etat.favoris.getOrNull(rang - etat.films.size)
        if (film != null) {
            val part = if (film.duree > 0) film.position.toFloat() / film.duree else null
            UnTitre(film.nom, film.nomLisible(), rememberAffiche(film, affiches), film.verrouille, part)
        } else if (favori != null) {
            val image = rememberAffiche(favori, null, affiches)
            UnTitre(favori.nom, favori.enClair(), image, favori.verrouille, part = null, favori = true)
        }
    }
}

@Composable
private fun Commence.nomLisible(): String =
    if (verrouille && nom.isEmpty()) stringResource(R.string.titre_verrouille) else nom

/**
 * Haut de l'affiche, et titre en bas ; sans affiche, le titre sur sa teinte. Verrouillé : un cadenas, rien de plus.
 * [teinte] : le nom d'où la tirer, vide s'il est caché. [part] : ce qui est déjà vu. Un [favori] a un cœur, là où il ne
 * gêne pas le titre.
 */
@Composable
private fun UnTitre(
    teinte: String,
    nom: String,
    affiche: ImageBitmap?,
    verrouille: Boolean,
    part: Float?,
    favori: Boolean = false,
) {
    val couleurs = LesCouleurs
    val haut = couleurs.teinte(teinte)
    Box(
        Modifier.fillMaxSize().drawWithCache {
            // Comme une affiche au crépuscule : la teinte en haut, le fond en bas.
            val fond = Brush.verticalGradient(listOf(haut, couleurs.carte(teinte)))
            onDrawBehind { drawRect(fond) }
        },
    ) {
        val marges = Modifier.padding(horizontal = 10.dp)
        if (affiche == null) {
            Column(marges.padding(top = 9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Texte(nom, taille = 15, lignes = 3, gras = true, interligne = 1.12f)
                if (verrouille) Dessin(Icone.CADENAS, couleurs.texteDoux, cote = 18.dp)
            }
            if (favori && !verrouille) {
                val place = marges.align(Alignment.BottomStart).padding(bottom = 10.dp)
                Dessin(Icone.FAVORI, couleurs.accent, place, cote = 14.dp, plein = true)
            }
        } else {
            Image(
                affiche,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().testTag("carte-affiche"),
                alignment = Alignment.TopCenter,
                contentScale = ContentScale.Crop,
            )
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val voile = Brush.verticalGradient(*SOUS_LE_TITRE.couleurs(couleurs.fond))
                    onDrawBehind { drawRect(voile) }
                },
            )
            val place = marges.align(Alignment.BottomStart).padding(bottom = 16.dp)
            Texte(nom, place, taille = 13, lignes = 1, gras = true)
            if (favori) {
                val coin = Modifier.align(Alignment.TopEnd).padding(7.dp)
                val rond = coin.clip(FormeRonde).background(couleurs.pastille).padding(5.dp)
                Dessin(Icone.FAVORI, couleurs.accent, rond, cote = 12.dp, plein = true)
            }
        }
        if (part != null && !verrouille) Barre(part, marges.align(Alignment.BottomCenter).padding(bottom = 9.dp))
    }
}

/** Nul tant qu'il n'est pas là. Une autre chaîne, ou un verrou posé, l'enlève aussitôt. */
@Composable
internal fun rememberLogo(
    chaine: Chaine,
    logos: Logos,
    grand: Boolean = false,
): ImageBitmap? {
    var image by remember(chaine.id, chaine.verrouillee) { mutableStateOf<ImageBitmap?>(null) }
    Effet(chaine.id, chaine.verrouillee) {
        delay(REPOS_IMAGE_MS)
        image = logos.charger(chaine, grand)?.asImageBitmap()
    }
    return image
}

/** Même règle que [rememberLogo], pour l'affiche gardée avec un film commencé. */
@Composable
private fun rememberAffiche(
    film: Commence,
    affiches: Affiches,
): ImageBitmap? {
    var image by remember(film.liste, film.cle, film.empreinte, film.verrouille) {
        mutableStateOf<ImageBitmap?>(null)
    }
    Effet(film.liste, film.cle, film.empreinte, film.verrouille) {
        delay(REPOS_IMAGE_MS)
        image = affiches.charger(film)?.asImageBitmap()
    }
    return image
}
