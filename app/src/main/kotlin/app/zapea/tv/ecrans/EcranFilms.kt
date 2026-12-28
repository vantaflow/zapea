package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Titre
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Une catégorie seulement traversée n'est pas demandée au fournisseur. */
private const val REPOS_CATEGORIE_MS = 400L
private val VALIDER = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

private enum class ModeFilms { GRILLE, FICHE, CODE, ACTIONS }

private val GardeFilms =
    listSaver<PlaceFilms?, Any?>(
        save = { place -> place?.let { listOf(it.sorte.name, it.categorie, it.rang) }.orEmpty() },
        restore = {
            if (it.isEmpty()) null else PlaceFilms(Sorte.valueOf(it[0] as String), it[1] as Long, it[2] as Int)
        },
    )

/** Films et séries : catégories, affiches et fiches. Rien n'y est demandé au fournisseur sans être ouvert. */
@Composable
fun EcranFilms(
    services: Services,
    ouvrir: (Route) -> Unit,
    retour: () -> Unit,
) {
    val donnees = services.donnees
    val films = donnees.films
    val portee = rememberPortee()
    var place by rememberSaveable(stateSaver = GardeFilms) { mutableStateOf(null) }
    val etat = remember { EtatFilms(films, place) }
    var mode by remember { mutableStateOf(ModeFilms.GRILLE) }
    var ouvert by remember { mutableStateOf<Titre?>(null) }
    // Vaut pour un seul titre et ses épisodes. Oublié en quittant sa fiche.
    var accord by remember { mutableStateOf<Accord?>(null) }
    var enRoute by remember { mutableStateOf(true) }
    var relance by remember { mutableIntStateOf(0) }
    var cause by remember { mutableStateOf<CauseEchec?>(null) }
    var sansRien by remember { mutableStateOf(false) }
    var protection by remember { mutableStateOf<Int?>(null) }
    var aRevoir by remember { mutableStateOf(false) }
    // Appui long encore maintenu : il a ouvert les actions, il ne doit pas en choisir une.
    var avaler by remember { mutableStateOf(false) }
    val listes = listes(services)?.filter { it.active }
    val enLigne by services.enLigne.collectAsState()
    val marquages by donnees.marquages.collectAsState()
    val changements by films.changements.collectAsState()
    val enCours by services.films.enCours.collectAsState()
    val lues = etat.categorie?.let { enCours[it.id] }
    val identifiants = listes?.map { it.id }

    DisposableEffect(Unit) { onDispose { services.films.arreter() } }
    val revenir: () -> Unit = {
        mode = ModeFilms.GRILLE
        ouvert = null
        accord = null
    }
    EnArrierePlan {
        // Une saisie, ou ce que le code a ouvert, ne reste pas sans surveillance.
        avaler = false
        if (mode != ModeFilms.FICHE || accord != null) revenir()
    }
    Effet(identifiants, relance, enLigne) {
        if (identifiants == null) return@Effet
        enRoute = true
        try {
            services.films.rafraichir(forcer = relance > 0)
        } finally {
            enRoute = false
        }
    }
    Effet(etat.sorte, identifiants, changements, marquages, lues == null, enRoute) {
        etat.rafraichir()
        cause = films.cause(etat.sorte)
        sansRien = Sorte.entries.all { films.montrees(it).isEmpty() }
        aRevoir = donnees.verrousARevoir()
    }
    Effet(etat.sorte, etat.categorie?.liste, changements, marquages) {
        val liste = etat.categorie?.liste
        protection =
            when {
                liste == null || !services.parental.existe() -> null
                etat.sorte == Sorte.SERIE -> R.string.protection_series
                films.marqueDesAdultes(liste) -> null
                else -> R.string.protection_films
            }
    }
    Effet(etat.categorie?.id, enLigne, mode == ModeFilms.GRILLE) {
        val choisie = etat.categorie
        if (choisie == null || mode != ModeFilms.GRILLE) return@Effet
        delay(REPOS_CATEGORIE_MS)
        services.films.ouvrir(choisie.id)
    }
    Effet(lues) { if (lues != null) etat.suivre() }
    Effet(etat.place) { etat.place?.let { place = it } }

    val ouvrirTitre: (Titre) -> Unit = { titre ->
        portee.launch {
            // Relu maintenant : le verrou affiché peut dater.
            val actuel = films.actuel(titre)
            ouvert = actuel
            when {
                actuel == null -> etat.rafraichir()
                actuel.verrouille -> mode = ModeFilms.CODE
                else -> mode = ModeFilms.FICHE
            }
        }
    }
    BackHandler(enabled = mode != ModeFilms.GRILLE, onBack = revenir)
    Box(
        Modifier.fillMaxSize().testTag("ecran-films").onPreviewKeyEvent { evenement ->
            val avalee = avaler && evenement.nativeKeyEvent.keyCode in VALIDER
            if (avalee && evenement.type == KeyEventType.KeyUp) avaler = false
            avalee
        },
        contentAlignment = Alignment.Center,
    ) {
        val titre = ouvert
        when {
            mode == ModeFilms.FICHE && titre != null -> FicheTitre(titre, accord, services, revenir)
            mode == ModeFilms.CODE && titre != null ->
                DemanderCode(services.parental, revenir) { donne ->
                    portee.launch {
                        ouvert = films.actuel(titre, donne)
                        accord = donne
                        mode = ModeFilms.FICHE
                    }
                }
            mode == ModeFilms.ACTIONS ->
                etat.categorie?.let { PanneauCategorie(it, protection, services, revenir) }
            listes != null ->
                Accueil(
                    etat = etat,
                    services = services,
                    plusieursListes = listes.size > 1,
                    message = messageDe(etat, lues, enRoute, cause, sansRien, listes.isEmpty()),
                    avis = listOfNotNull(R.string.verrous_a_revoir.takeIf { aRevoir }, protection),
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
                            ouvrir = ouvrirTitre,
                            options = { _, clavier ->
                                avaler = clavier
                                mode = ModeFilms.ACTIONS
                            },
                        ),
                    ajouter = { ouvrir(Route(Ecran.AJOUTER)) },
                    fermer = retour,
                )
        }
    }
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
        sansListe -> MessageFilms("aucune-liste", R.string.aucune_liste)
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
    val sansListe = message?.nom == "aucune-liste"
    var demandes by remember { mutableIntStateOf(0) }
    Effet(avecGrille, sansListe, demandes) {
        withFrameNanos { }
        when {
            avecGrille -> focus.requestFocus()
            sansListe -> selection.viser("ajouter")
            else -> selection.viser("fermer")
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().background(Fond).padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Boutons {
            Onglet(R.string.films, etat.sorte == Sorte.FILM, selection.de("sorte-films")) {
                etat.changerSorte(Sorte.FILM)
                demandes++
            }
            Onglet(R.string.series, etat.sorte == Sorte.SERIE, selection.de("sorte-series")) {
                etat.changerSorte(Sorte.SERIE)
                demandes++
            }
            Bouton(stringResource(R.string.fermer), selection.de("fermer"), action = fermer)
            if (message?.reessayer != null) {
                Bouton(stringResource(R.string.reessayer), selection.de("films-reessayer")) {
                    // Le bouton va disparaître : la sélection part avant lui.
                    demandes++
                    reessayer(message.reessayer)
                }
            }
            if (sansListe) Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter"), action = ajouter)
            if (!enLigne) Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
        }
        if (message != null) Texte(message.enClair(), Modifier.testTag(message.nom))
        avis.forEach { texte ->
            val nom = if (texte == R.string.verrous_a_revoir) "verrous-a-revoir" else "protection"
            Texte(stringResource(texte), Modifier.testTag(nom), taille = 16, lignes = 2)
        }
        if (avecGrille) {
            val reste = Modifier.weight(1f).fillMaxWidth()
            GrilleFilms(etat, plusieursListes, services.affiches, focus, actions, reste)
        }
    }
}

/** L'onglet ouvert se reconnaît aussi sans la couleur. */
@Composable
private fun Onglet(
    @StringRes texte: Int,
    ouvert: Boolean,
    modifier: Modifier,
    action: () -> Unit,
) {
    val nom = stringResource(texte)
    Bouton(if (ouvert) "● $nom" else nom, modifier, action = action)
}

@Composable
private fun MessageFilms.enClair(): String {
    val principal = if (nombre == null) stringResource(texte) else stringResource(texte, nombre)
    if (cause == null) return principal
    return stringResource(R.string.etat_echec_cause, principal, stringResource(texteEchecFilms(cause)))
}
