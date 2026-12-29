package app.zapea.tv.ecrans

import android.content.Context
import android.database.SQLException
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.EtatCompte
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.DonneesGuide
import app.zapea.tv.donnees.LANGUE
import app.zapea.tv.donnees.Parental
import app.zapea.tv.enregistrement.Enregistreur
import app.zapea.tv.essai.EcranEssai
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.listes.Affiches
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Guides
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.Indexeur
import app.zapea.tv.listes.Logos
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.saisie.Telephone
import app.zapea.tv.sauvegarde.Sauvegardes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val DROITS = "droits_acceptes"
private const val AVIS_PANNE_MS = 6_000L

/** Écrans qui mènent à une nouvelle liste. */
private val AJOUTS = setOf(Ecran.AJOUTER, Ecran.TELEPHONE, Ecran.SAISIE)

/** Tout ce dont les écrans ont besoin. Donné en paramètre, pour être remplacé dans les essais. */
class Services(
    val donnees: Donnees,
    val parental: Parental,
    val importateur: Importateur,
    val misesAJour: MisesAJour,
    val telephone: Telephone,
    val logos: Logos,
    val guides: Guides,
    val sauvegardes: Sauvegardes,
    val films: Catalogues,
    /** Prépare la recherche dans tout le catalogue. */
    val indexeur: Indexeur,
    val affiches: Affiches,
    val enLigne: StateFlow<Boolean>,
    /** État du compte d'une liste chez son fournisseur, ou nul s'il ne le dit pas. */
    val compte: suspend (Long) -> EtatCompte?,
    val rythme: Rythme,
    /** Toute connexion vidéo lui demande une place. */
    val gardien: Gardien,
    val enregistreur: Enregistreur,
    val lecteur: (Context) -> Lecteur,
    val horloge: () -> Long = System::currentTimeMillis,
    /** Temps depuis le démarrage de l'appareil : mesure ce qui a vraiment été regardé d'un film. */
    val chrono: () -> Long = SystemClock::elapsedRealtime,
    val journal: () -> String = { "" },
    val noter: (String, Throwable?) -> Unit = { _, _ -> },
) {
    val programmes: DonneesGuide get() = donnees.guides
}

enum class Ecran {
    /** Accueil, chaînes, guide, recherche et vidéo. Nom gardé : Android a pu retenir une pile qui le contient. */
    CHAINES,
    LISTES,
    LISTE,
    AJOUTER,
    TELEPHONE,
    SAISIE,
    DROITS,
    ESSAIS,
    MASQUEES,
    PARENTAL,
    GUIDES,
    REGLAGES,
    LECTURE,
    LANGUE,
    A_PROPOS,
    LICENCES,
    JOURNAL,
    SAUVEGARDE,
    FILMS,
}

/** [liste] à 0 : nouvelle liste. Ne contient jamais de secret : Android garde la pile hors de l'application. */
data class Route(
    val ecran: Ecran,
    val liste: Long = 0,
    val type: TypeListe = TypeListe.M3U,
) {
    fun enTexte() = "$ecran $liste $type"
}

/** Nulle si cet écran n'existe plus : la pile a pu être gardée par une version plus ancienne. */
private fun routeDepuis(texte: String): Route? {
    val (nom, liste, type) = texte.split(' ')
    val ecran = Ecran.entries.firstOrNull { it.name == nom } ?: return null
    return Route(ecran, liste.toLong(), TypeListe.valueOf(type))
}

private val GardePile =
    listSaver<SnapshotStateList<Route>, String>(
        save = { pile -> pile.map { it.enTexte() } },
        restore = { textes -> textes.mapNotNull(::routeDepuis).toMutableStateList() },
    )

@Composable
fun AppZapea(
    services: Services,
    temoin: String,
) {
    val donnees = services.donnees
    // Change à chaque écriture refusée, pour que l'avis reparte de zéro.
    var pannes by remember { mutableIntStateOf(0) }
    var avis by remember { mutableStateOf(false) }
    val panne: (SQLException) -> Unit = {
        services.noter("Écriture refusée", it)
        pannes++
    }
    val portee = rememberPortee(panne)
    val pile = rememberSaveable(saver = GardePile) { listOf(Route(Ecran.CHAINES)).toMutableStateList() }
    // Rien n'est montré avant de savoir : pas d'éclair de l'écran de bienvenue.
    var droits by remember { mutableStateOf<Boolean?>(null) }
    var langue by remember { mutableStateOf(Langue.TELE) }

    suspend fun relire() {
        langue = Langue.depuis(donnees.reglage(LANGUE))
    }
    Effet(Unit) {
        relire()
        droits = donnees.reglage(DROITS) != null
    }
    val commencer: (Ecran) -> Unit = { ecran ->
        portee.launch {
            donnees.regler(DROITS, "oui")
            pile += Route(ecran)
            droits = true
        }
    }
    val parler: (Langue) -> Unit = {
        langue = it
        portee.launch { donnees.regler(LANGUE, it.code) }
    }
    Effet(pannes) {
        avis = pannes > 0
        delay(AVIS_PANNE_MS)
        avis = false
    }
    AvancerLaRechercheDevant(services)
    AvecLangue(langue) {
        val largeur = LocalConfiguration.current.screenWidthDp
        val apparence = remember(largeur) { Apparence(mesures = mesuresPour(largeur)) }
        CompositionLocalProvider(LocalPanne provides panne, LocalApparence provides apparence) {
            Box(Modifier.fillMaxSize().background(Fond)) {
                when (droits) {
                    null -> Unit
                    true -> Pile(pile, services, temoin, langue, parler, restaure = { portee.launch { relire() } })
                    false ->
                        EcranBienvenue(
                            accepter = { commencer(Ecran.AJOUTER) },
                            restaurer = { commencer(Ecran.SAUVEGARDE) },
                        )
                }
                if (avis) {
                    val place = Modifier.align(Alignment.TopCenter).background(FondVoile).padding(24.dp)
                    Texte(stringResource(R.string.ecriture_refusee), place.testTag("ecriture-refusee"), taille = 22)
                }
            }
        }
    }
}

/** La recherche complète ne se prépare que devant la personne. Déjà à l'écran, Android le redit à qui s'inscrit. */
@Composable
private fun AvancerLaRechercheDevant(services: Services) {
    val activite = LocalActivity.current as? LifecycleOwner ?: return
    val indexeur = services.indexeur
    DisposableEffect(activite, indexeur) {
        val suivi =
            LifecycleEventObserver { _, evenement ->
                if (evenement == Lifecycle.Event.ON_START) indexeur.devant(true)
                if (evenement == Lifecycle.Event.ON_STOP) indexeur.devant(false)
            }
        activite.lifecycle.addObserver(suivi)
        onDispose {
            activite.lifecycle.removeObserver(suivi)
            indexeur.devant(false)
        }
    }
}

@Composable
private fun Pile(
    pile: SnapshotStateList<Route>,
    services: Services,
    temoin: String,
    langue: Langue,
    parler: (Langue) -> Unit,
    restaure: () -> Unit,
) {
    val garde = rememberSaveableStateHolder()
    // Identifiants reçus du téléphone et à corriger : en mémoire seulement, jamais dans la route.
    var aCorriger by remember { mutableStateOf<Acces?>(null) }
    // Une seule reprise par ouverture : revenir d'un autre écran ne relance rien.
    var aReprendre by rememberSaveable { mutableStateOf(pile.size == 1) }
    // Accueil, chaînes, guide ou recherche : ce qui revient quand on quitte un autre écran.
    var lieu by rememberSaveable { mutableStateOf(Principal.ACCUEIL) }
    var retrouver by remember { mutableStateOf<Retrouver?>(null) }
    var sorte by remember { mutableStateOf(Sorte.FILM) }
    var vise by remember { mutableStateOf<Vise?>(null) }
    // Le texte cherché reste le temps d'ouvrir un titre trouvé. Changer d'écran l'oublie, fermer l'application aussi.
    val recherche = remember { EtatRecherche() }
    val menu = remember { EtatMenu(services.donnees.films) }
    val route = pile.last()
    val retour: () -> Unit = {
        if (pile.size > 1) garde.removeState(pile.removeAt(pile.lastIndex).enTexte())
    }
    val racine: () -> Unit = { while (pile.size > 1) retour() }
    // Un ajout ou une restauration finie : l'accueil s'ouvre comme au lancement.
    val fini: () -> Unit = {
        retrouver = null
        racine()
    }
    val ouvrir: (Route) -> Unit = { if (it != pile.last()) pile += it }
    // De ces deux-là, Retour ramène à l'accueil, sur l'icône de l'écran quitté.
    val quitterVers: (Principal, Ecran) -> Unit = { principal, ecran ->
        racine()
        lieu = Principal.ACCUEIL
        retrouver = Retrouver.DansLeMenu(principal)
        ouvrir(Route(ecran))
    }
    val aller: (Principal) -> Unit = { voulu ->
        vise = null
        if (voulu != Principal.RECHERCHE || route.ecran != Ecran.CHAINES) recherche.oublier()
        when (voulu) {
            Principal.FILMS, Principal.SERIES -> {
                sorte = if (voulu == Principal.FILMS) Sorte.FILM else Sorte.SERIE
                quitterVers(voulu, Ecran.FILMS)
            }
            Principal.REGLAGES -> quitterVers(voulu, Ecran.REGLAGES)
            else -> {
                racine()
                lieu = voulu
                retrouver = null
            }
        }
    }
    // Retour ramène là d'où l'on vient : sur la même carte de l'accueil, ou sur la même ligne de la recherche.
    val versTitre: (Vise, Principal) -> Unit = { voulu, depuis ->
        sorte = if (voulu.serie) Sorte.SERIE else Sorte.FILM
        vise = voulu
        lieu = depuis
        retrouver = if (depuis == Principal.ACCUEIL) Retrouver.UnFilm(voulu) else null
        ouvrir(Route(Ecran.FILMS))
    }
    BackHandler(enabled = pile.size > 1, onBack = retour)
    // Un seul code pour tout un ajout, d'un écran à l'autre ; il ne vaut plus une fois l'ajout quitté.
    var ajoutPermis by remember { mutableStateOf<Accord?>(null) }
    val selecteur = remember { EtatSelecteur() }
    Effet(route.ecran in AJOUTS) { if (route.ecran !in AJOUTS) ajoutPermis = null }
    EnArrierePlan { if (!selecteur.ouvert) ajoutPermis = null }
    val avecCode: @Composable (@Composable () -> Unit) -> Unit = { contenu ->
        CompositionLocalProvider(LocalSelecteur provides selecteur) {
            AvecCode(services, ajoutPermis != null, { ajoutPermis = it }, retour, contenu)
        }
    }
    garde.SaveableStateProvider(route.enTexte()) {
        when (route.ecran) {
            Ecran.CHAINES ->
                EcranTele(
                    services = services,
                    menu = menu,
                    lieu = lieu,
                    retrouver = retrouver,
                    reprendre = aReprendre,
                    repris = { aReprendre = false },
                    recherche = recherche,
                    aller = aller,
                    ouvrir = {
                        retrouver = null
                        ouvrir(it)
                    },
                    versTitre = versTitre,
                )
            Ecran.LISTES -> EcranListes(services, ouvrir, retour)
            Ecran.LISTE -> EcranListe(route.liste, services, ouvrir, retour)
            Ecran.AJOUTER -> avecCode { EcranAjouter(ouvrir, retour) }
            Ecran.TELEPHONE ->
                avecCode {
                    EcranTelephone(
                        services = services,
                        corriger = {
                            aCorriger = it
                            retour()
                            ouvrir(Route(Ecran.SAISIE, type = it.type))
                        },
                        retour = retour,
                        fini = fini,
                    )
                }
            Ecran.SAISIE ->
                avecCode {
                    EcranSaisie(
                        route = route,
                        depart = remember { aCorriger.also { aCorriger = null } },
                        services = services,
                        accord = ajoutPermis,
                        changerType = {
                            retour()
                            ouvrir(route.copy(type = it))
                        },
                        versTelephone = {
                            retour()
                            ouvrir(Route(Ecran.TELEPHONE))
                        },
                        retour = retour,
                        fini = fini,
                    )
                }
            Ecran.DROITS -> EcranDroits(retour)
            Ecran.ESSAIS -> EcranEssai(temoin, services, retour)
            Ecran.MASQUEES -> EcranMasquees(services, retour)
            Ecran.PARENTAL -> EcranParental(services, retour)
            Ecran.GUIDES -> EcranGuides(services, retour)
            Ecran.REGLAGES -> EcranReglages(services, menu, aller, ouvrir, retour)
            Ecran.LECTURE -> EcranLecture(services, retour)
            Ecran.LANGUE -> EcranLangue(langue, parler, retour)
            Ecran.A_PROPOS -> EcranAPropos(ouvrir, retour)
            Ecran.LICENCES -> EcranLicences(retour)
            Ecran.JOURNAL -> EcranJournal(services, retour)
            Ecran.FILMS -> {
                // Films et séries partagent cet écran, qui change seul d'onglet : seul le retour doit le savoir.
                val ailleurs: (Principal) -> Unit = {
                    if (it in FILMS_ET_SERIES) retrouver = Retrouver.DansLeMenu(it) else aller(it)
                }
                EcranFilms(services, menu, sorte, vise, ailleurs, ouvrir, retour)
            }
            Ecran.SAUVEGARDE ->
                EcranSauvegarde(services, retour) {
                    restaure()
                    fini()
                }
        }
    }
}
