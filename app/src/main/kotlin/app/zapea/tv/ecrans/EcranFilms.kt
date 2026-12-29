package app.zapea.tv.ecrans

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.R
import app.zapea.tv.donnees.Titre
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Une catégorie seulement traversée n'est pas demandée au fournisseur. */
private const val REPOS_CATEGORIE_MS = 400L
private const val SANS_LISTE = "aucune-liste"

/** Rang de la teinte du halo : films et séries se distinguent d'un coup d'œil. */
private const val HALO_DES_FILMS = 5
private const val HALO_DES_SERIES = 6

/** À côté des onglets, avec « Réessayer » : au-delà, il passerait à la ligne. */
private val LARGEUR_DU_MESSAGE = 260.dp

private val GardeFilms =
    listSaver<PlaceFilms?, Any?>(
        save = { place -> place?.let { listOf(it.sorte.name, it.categorie, it.rang) }.orEmpty() },
        restore = {
            if (it.isEmpty()) null else PlaceFilms(Sorte.valueOf(it[0] as String), it[1] as Long, it[2] as Int)
        },
    )

/**
 * Films et séries : catégories, affiches et fiches. Rien n'y est demandé au fournisseur sans être ouvert. [sorte] :
 * onglet ouvert d'abord ; [aller] apprend aussi quand il change. [vise] : titre choisi sur l'accueil ou trouvé par la
 * recherche ; il s'ouvre, et le quitter y ramène.
 */
@Composable
internal fun EcranFilms(
    services: Services,
    menu: EtatMenu,
    sorte: Sorte,
    vise: Vise?,
    aller: (Principal) -> Unit,
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val donnees = services.donnees
    val films = donnees.films
    val portee = rememberPortee()
    var place by rememberSaveable(stateSaver = GardeFilms) { mutableStateOf(null) }
    // Au retour d'Android, l'onglet gardé avec la place l'emporte.
    val etat =
        remember {
            EtatFilms(films, place, donnees.favoris).also { if (place == null) it.changerSorte(sorte) }
        }
    val porte = remember { PorteFilms(films) }
    val enLecture = porte.mode == ModeFilms.LECTURE
    var enRoute by remember { mutableStateOf(true) }
    var relance by remember { mutableIntStateOf(0) }
    var relancee by remember { mutableIntStateOf(0) }
    var cause by remember { mutableStateOf<CauseEchec?>(null) }
    var sansRien by remember { mutableStateOf(false) }
    var protection by remember { mutableStateOf<Int?>(null) }
    var aRevoir by remember { mutableStateOf(false) }
    // Rien n'est montré avant de savoir si le titre demandé s'ouvre.
    var arrive by remember { mutableStateOf(vise == null) }
    // Vrai si quitter une fiche ramène à la grille, et non à l'écran d'où l'on vient.
    var chezSoi by remember { mutableStateOf(vise == null) }
    val cherche = !arrive || porte.enRecherche
    // Appui long encore maintenu : il a ouvert les actions, il ne doit pas en choisir une.
    var avaler by remember { mutableStateOf(false) }
    val listes = listes(services)?.filter { it.active }
    val enLigne by services.enLigne.observer()
    val marquages by donnees.marquages.observer()
    val changements by films.changements.observer()
    val favoris by donnees.favoris.changements.observer()
    val enCours by services.films.enCours.observer()
    val lues = etat.categorie?.let { enCours[it.id] }
    val identifiants = listes?.map { it.id }

    DisposableEffect(Unit) { onDispose { services.films.arreter() } }
    Effet(Unit) {
        if (vise == null) return@Effet
        chezSoi = !porte.ouvrir(vise) { recharger(vise, services) }
        arrive = true
    }
    val revenir: () -> Unit = {
        if (porte.enRecherche) services.films.arreter()
        if (chezSoi) porte.revenir() else retour()
    }
    val presence =
        rememberPresence {
            // Une saisie, ou ce que le code a ouvert, ne reste pas sans surveillance ; une connexion non plus.
            avaler = false
            if (porte.accord == null) porte.quitterLaVideo()
            if (porte.mode != ModeFilms.FICHE || porte.accord != null) revenir()
            services.films.arreter()
        }
    // Rien pendant un film, ni pour un titre choisi ailleurs : la grille ne se voit pas, et beaucoup de comptes
    // n'acceptent qu'une connexion.
    val libre = chezSoi && !enLecture && !cherche
    Effet(identifiants, relance, enLigne, presence.retours, libre) {
        if (identifiants == null || !presence.devant || !libre) return@Effet
        enRoute = true
        try {
            services.films.rafraichir(forcer = relance != relancee)
            relancee = relance
        } finally {
            enRoute = false
        }
    }
    Effet(etat.sorte, identifiants, changements, marquages, favoris, lues == null, enRoute) {
        etat.rafraichir()
        cause = films.cause(etat.sorte)
        sansRien = Sorte.entries.all { films.montrees(it).isEmpty() }
        aRevoir = donnees.verrousARevoir()
    }
    Effet(etat.sorte, etat.categorie?.liste, etat.categorie?.favoris, changements, marquages) {
        val liste = etat.categorie?.liste
        protection =
            when {
                liste == null || etat.categorie?.favoris == true || !services.parental.existe() -> null
                etat.sorte == Sorte.SERIE -> R.string.protection_series
                films.marqueDesAdultes(liste) -> R.string.protection_films_signales
                else -> R.string.protection_films
            }
    }
    val surGrille = porte.mode == ModeFilms.GRILLE
    Effet(etat.categorie?.id, enLigne, surGrille && libre, presence.retours) {
        val choisie = etat.categorie
        if (choisie == null || !surGrille || !libre) return@Effet
        delay(REPOS_CATEGORIE_MS)
        if (presence.devant) services.films.ouvrir(choisie.id)
    }
    Effet(lues) { if (lues != null) etat.suivre() }
    Effet(etat.place) { etat.place?.let { place = it } }

    val visee = porte.visee?.let { voulue -> etat.categories?.firstOrNull { it.id == voulue.id } }
    // Retirée par le fournisseur pendant la saisie : le code ne doit pas servir à une autre.
    Effet(porte.visee, visee == null) { if (porte.visee != null && visee == null) porte.revenir() }
    val ouvrirUn: (Titre) -> Unit = { voulu ->
        portee.launch {
            // Un favori a pu quitter le catalogue, ou y changer de nom.
            val vise = voulu.vise().takeIf { etat.categorie?.favoris == true }
            val ouvert = if (vise == null) porte.ouvrir(voulu) else porte.ouvrir(vise) { recharger(vise, services) }
            if (!ouvert) etat.rafraichir()
        }
    }
    BackHandler(enabled = !surGrille || porte.enRecherche, onBack = revenir)
    Box(
        Modifier.fillMaxSize().testTag("ecran-films").onPreviewKeyEvent { evenement ->
            val avalee = avaler && evenement.nativeKeyEvent.keyCode in VALIDER
            if (avalee && evenement.type == KeyEventType.KeyUp) avaler = false
            avalee
        },
        contentAlignment = Alignment.Center,
    ) {
        val titre = porte.titre
        val demande = porte.demande
        when {
            cherche -> Recharge(porte.enRecherche)
            enLecture && demande != null -> key(demande) { EcranProjection(demande, porte, services, revenir) }
            porte.mode == ModeFilms.FICHE && titre != null ->
                // Une fiche par titre : ce qui a été lu pour l'un ne paraît jamais sous le nom d'un autre.
                key(titre.liste, titre.trace) { FicheTitre(titre, porte, presence.retours, services, revenir) }
            porte.mode == ModeFilms.CODE && titre != null ->
                Panneau {
                    DemanderCode(services.parental, revenir) { donne ->
                        portee.launch {
                            porte.autoriser(titre, donne)
                            if (porte.absent) chezSoi = true
                        }
                    }
                }
            porte.mode == ModeFilms.ACTIONS && titre != null -> {
                val voirLaFiche: () -> Unit = {
                    porte.revenir()
                    ouvrirUn(titre)
                }
                PanneauTitre(titre, services, voirLaFiche, porte::revenir)
            }
            porte.mode == ModeFilms.ACTIONS ->
                visee?.let { PanneauCategorie(it, protection, services, porte::revenir) }
            listes != null ->
                Accueil(
                    etat = etat,
                    services = services,
                    menu = menu,
                    aller = aller,
                    plusieursListes = listes.size > 1,
                    message = messageDe(etat, lues, enRoute, cause, sansRien, listes.isEmpty()),
                    avis =
                        listOfNotNull(
                            R.string.film_absent.takeIf { porte.absent },
                            R.string.verrous_a_revoir.takeIf { aRevoir },
                            protection,
                        ),
                    enLigne = enLigne,
                    reessayer = { deCategorie ->
                        val choisie = etat.categorie
                        if (deCategorie && choisie != null) {
                            services.films.ouvrir(choisie.id, forcer = true)
                        } else {
                            relance++
                        }
                    },
                    actions =
                        ActionsFilms(
                            charger = { services.films.ouvrir(it.id) },
                            ouvrir = ouvrirUn,
                            options = { categorie, clavier ->
                                avaler = clavier
                                porte.agir(categorie)
                            },
                            optionsDuTitre = { voulu, clavier ->
                                avaler = clavier && !voulu.verrouille
                                porte.agir(voulu)
                            },
                        ),
                    ajouter = { ouvrir(Route(Ecran.AJOUTER)) },
                    fermer = retour,
                )
        }
    }
}

/** Le catalogue ne garde plus ce titre : sa catégorie est redemandée. Nul si elle ne l'a plus. */
private suspend fun recharger(
    vise: Vise,
    services: Services,
): Titre? {
    val films = services.donnees.films
    // Juste après une restauration, le compte n'a encore aucune catégorie.
    if (services.categoriesDe(vise).isEmpty()) services.films.rafraichir()
    for (categorie in services.categoriesDe(vise)) {
        services.films.ouvrir(categorie, forcer = true).join()
        films.titre(vise.liste, vise.trace)?.let { return it }
    }
    return null
}

private suspend fun Services.categoriesDe(vise: Vise): List<Long> =
    when (vise) {
        is Vise.Reprise -> donnees.positions.categories(vise.commence)
        is Vise.Fiche ->
            (listOfNotNull(vise.categorie) + donnees.favoris.categories(vise.liste, vise.trace)).distinct()
    }

/** Le temps de cette demande ; rien si elle est immédiate, pour ne pas faire un éclair avant la suite. */
@Composable
private fun Recharge(demandee: Boolean) {
    val visible by rememberLu(false, demandee) {
        if (!demandee) return@rememberLu
        delay(REPOS_CATEGORIE_MS)
        value = true
    }
    Halo(LesCouleurs.teintes[HALO_DES_FILMS])
    if (visible) Texte(stringResource(R.string.film_recharge), Modifier.testTag("film-recharge"), taille = 20)
}

/** Derrière une autre application, un écran ne se redessine plus : [devant] se lit donc sans attendre un dessin. */
@Stable
private class Presence {
    var devant = true

    /** Change à chaque retour, pour reprendre ce qui a été arrêté. */
    var retours by mutableIntStateOf(0)
}

/** [partir] est appelé dès qu'une autre application passe devant. */
@Composable
private fun rememberPresence(partir: () -> Unit): Presence {
    val activite = LocalActivity.current as? LifecycleOwner
    val suite by rememberUpdatedState(partir)
    val presence = remember { Presence() }
    DisposableEffect(activite) {
        val suivi =
            LifecycleEventObserver { _, evenement ->
                if (evenement == Lifecycle.Event.ON_START && !presence.devant) {
                    presence.devant = true
                    presence.retours++
                }
                if (evenement == Lifecycle.Event.ON_STOP) {
                    presence.devant = false
                    suite()
                }
            }
        activite?.lifecycle?.addObserver(suivi)
        onDispose { activite?.lifecycle?.removeObserver(suivi) }
    }
    return presence
}

/** Ce que l'écran dit de lui-même. [nom] sert aux essais. */
private class MessageFilms(
    val nom: String,
    val texte: Int,
    val nombre: Int? = null,
    /** Nul : rien à réessayer. Vrai : la catégorie seule ; faux : la liste des catégories. */
    val reessayer: Boolean? = null,
    val cause: CauseEchec? = null,
)

/** Le plus utile d'abord. Nul : tout va bien. */
private fun messageDe(
    etat: EtatFilms,
    lues: Int?,
    enRoute: Boolean,
    cause: CauseEchec?,
    sansRien: Boolean,
    sansListe: Boolean,
): MessageFilms? {
    val categories = etat.categories
    val categorie = etat.categorie
    val echec = categorie?.echec
    return when {
        sansListe -> MessageFilms(SANS_LISTE, R.string.aucune_liste)
        categories == null -> null
        categorie == null ->
            when {
                enRoute -> MessageFilms("films-attente", R.string.chargement)
                cause != null -> MessageFilms("films-erreur", texteEchecFilms(cause), reessayer = false)
                sansRien -> MessageFilms("films-vide", R.string.films_vide)
                etat.sorte == Sorte.FILM -> MessageFilms("sorte-vide", R.string.films_aucun)
                else -> MessageFilms("sorte-vide", R.string.series_aucune)
            }
        lues != null -> MessageFilms("films-lus", R.string.films_lus, nombre = lues)
        categorie.titres > 0 && !categorie.complete ->
            MessageFilms("films-incomplet", R.string.films_incomplet, reessayer = true, cause = echec)
        categorie.titres == 0 && (echec == CauseEchec.VIDE || (echec == null && categorie.importee != null)) ->
            MessageFilms("categorie-vide", R.string.categorie_vide)
        echec != null -> MessageFilms("films-erreur", texteEchecFilms(echec), reessayer = true)
        cause != null -> MessageFilms("films-erreur", texteEchecFilms(cause), reessayer = false)
        categorie.titres == 0 -> MessageFilms("films-attente", R.string.chargement)
        else -> null
    }
}

/** Les textes des listes parlent de fichier et d'adresse : ici, il s'agit du catalogue du fournisseur. */
@StringRes
internal fun texteEchecFilms(raison: CauseEchec): Int =
    when (raison) {
        CauseEchec.VIDE -> R.string.films_rien_recu
        CauseEchec.PAS_UNE_LISTE -> R.string.films_illisible
        CauseEchec.INTROUVABLE -> R.string.films_introuvable
        CauseEchec.TROP_GROS -> R.string.films_trop
        else -> texteEchec(raison)
    }

@Composable
private fun Accueil(
    etat: EtatFilms,
    services: Services,
    menu: EtatMenu,
    aller: (Principal) -> Unit,
    plusieursListes: Boolean,
    message: MessageFilms?,
    avis: List<Int>,
    enLigne: Boolean,
    reessayer: (Boolean) -> Unit,
    actions: ActionsFilms,
    ajouter: () -> Unit,
    fermer: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val selection = rememberSelection("fermer")
    val avecGrille = etat.categorie != null
    val sansListe = message?.nom == SANS_LISTE
    var demandes by remember { mutableIntStateOf(0) }
    Effet(avecGrille, sansListe, demandes) {
        withFrameNanos { }
        when {
            avecGrille -> focus.requestFocus()
            sansListe -> selection.viser("ajouter")
            else -> selection.viser("fermer")
        }
    }
    val montrer: (Principal) -> Unit = {
        etat.changerSorte(if (it == Principal.FILMS) Sorte.FILM else Sorte.SERIE)
        demandes++
        aller(it)
    }
    AvecMenu(
        ici = if (etat.sorte == Sorte.FILM) Principal.FILMS else Principal.SERIES,
        services = services,
        menu = menu,
        aller = { if (it in FILMS_ET_SERIES) montrer(it) else aller(it) },
        versContenu = { if (avecGrille) focus.demander() else selection.demander() },
    ) {
        val enFilms = etat.sorte == Sorte.FILM
        Halo(LesCouleurs.teintes[if (enFilms) HALO_DES_FILMS else HALO_DES_SERIES])
        Column(
            modifier = Modifier.fillMaxSize().padding(LesMesures.bordsDePage),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val nomDeFermer = stringResource(R.string.fermer)
            LigneDuHaut(services.horloge, enLigne, selection.de("fermer"), nomDeFermer, fermer) {
                Onglet(stringResource(R.string.films), enFilms, selection.de("sorte-films")) {
                    montrer(Principal.FILMS)
                }
                Onglet(stringResource(R.string.series), !enFilms, selection.de("sorte-series")) {
                    montrer(Principal.SERIES)
                }
                if (avecGrille && message != null) {
                    // Ici et non au-dessus des affiches : elles descendraient, puis remonteraient à chaque chargement.
                    val place = Modifier.widthIn(max = LARGEUR_DU_MESSAGE).testTag(message.nom)
                    Texte(message.enClair(), place, taille = 15, lignes = 2, gras = true)
                    if (message.reessayer != null) {
                        Reessayer(selection, 16) {
                            demandes++
                            reessayer(message.reessayer)
                        }
                    }
                }
            }
            avis.forEach { Avis(it) }
            if (avecGrille) {
                // Les fonds des catégories s'alignent sur celui de l'onglet ouvert.
                val onglet = selection.demandeur(if (enFilms) "sorte-films" else "sorte-series")
                val reste =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = LesMesures.contour)
                        .focusProperties { up = onglet }
                GrilleFilms(etat, plusieursListes, services.affiches, focus, actions, reste)
            } else if (message != null) {
                SansGrille(message, selection, ajouter) {
                    demandes++
                    reessayer(message.reessayer == true)
                }
            }
        }
    }
}

/** Rien à parcourir : ce que l'écran a à dire se lit en grand, comme sur l'accueil, avec quoi faire. */
@Composable
private fun ColumnScope.SansGrille(
    message: MessageFilms,
    selection: Selection,
    ajouter: () -> Unit,
    reessayer: () -> Unit,
) {
    Spacer(Modifier.weight(1f))
    val place = Modifier.widthIn(max = LesMesures.texte).padding(start = LesMesures.contour).testTag(message.nom)
    Texte(message.enClair(), place, taille = 28, lignes = 4, gras = true, interligne = 1.2f)
    Spacer(Modifier.height(6.dp))
    when {
        message.nom == SANS_LISTE ->
            Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter"), principal = true, action = ajouter)
        message.reessayer != null -> Reessayer(selection, 18, reessayer)
    }
    Spacer(Modifier.weight(1.4f))
}

/** Le bouton va disparaître : la sélection doit partir avant lui. */
@Composable
private fun Reessayer(
    selection: Selection,
    taille: Int,
    action: () -> Unit,
) = Bouton(stringResource(R.string.reessayer), selection.de("films-reessayer"), taille, action = action)

/** Ce que le code ne protège pas, un verrou à revoir, un titre parti : à savoir, sans prendre la place des affiches. */
@Composable
private fun Avis(
    @StringRes texte: Int,
) {
    val nom =
        when (texte) {
            R.string.film_absent -> "film-absent"
            R.string.verrous_a_revoir -> "verrous-a-revoir"
            else -> "protection"
        }
    val place = Modifier.padding(start = LesMesures.contour).testTag(nom)
    Texte(stringResource(texte), place, taille = 14, lignes = 2, couleur = LesCouleurs.texteDoux)
}

@Composable
private fun MessageFilms.enClair(): String {
    val principal = if (nombre == null) stringResource(texte) else stringResource(texte, nombre)
    if (cause == null) return principal
    return stringResource(R.string.etat_echec_cause, principal, stringResource(texteEchecFilms(cause)))
}
