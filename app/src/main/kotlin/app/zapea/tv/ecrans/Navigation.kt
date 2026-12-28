package app.zapea.tv.ecrans

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.listes.EtatCompte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.DonneesGuide
import app.zapea.tv.donnees.Parental
import app.zapea.tv.essai.EcranEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.listes.Guides
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.Logos
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.saisie.Telephone
import app.zapea.tv.sauvegarde.Sauvegardes
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private const val DROITS = "droits_acceptes"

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
    val enLigne: StateFlow<Boolean>,
    /** État du compte d'une liste chez son fournisseur, ou nul s'il ne le dit pas. */
    val compte: suspend (Long) -> EtatCompte?,
    val rythme: Rythme,
    val lecteur: (Context) -> Lecteur,
    val horloge: () -> Long = System::currentTimeMillis,
    val journal: () -> String = { "" },
) {
    val programmes: DonneesGuide get() = donnees.guides
}

enum class Ecran {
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
    val portee = rememberCoroutineScope()
    val pile = rememberSaveable(saver = GardePile) { listOf(Route(Ecran.CHAINES)).toMutableStateList() }
    // Rien n'est montré avant de savoir : pas d'éclair de l'écran de bienvenue.
    var droits by remember { mutableStateOf<Boolean?>(null) }
    var langue by remember { mutableStateOf(Langue.TELE) }

    suspend fun relire() {
        langue = Langue.depuis(donnees.reglage(LANGUE))
    }
    LaunchedEffect(Unit) {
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
    AvecLangue(langue) {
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
    val route = pile.last()
    val retour: () -> Unit = {
        if (pile.size > 1) garde.removeState(pile.removeAt(pile.lastIndex).enTexte())
    }
    val racine: () -> Unit = { while (pile.size > 1) retour() }
    val ouvrir: (Route) -> Unit = { if (it != pile.last()) pile += it }
    BackHandler(enabled = pile.size > 1, onBack = retour)
    garde.SaveableStateProvider(route.enTexte()) {
        when (route.ecran) {
            Ecran.CHAINES -> EcranTele(services, aReprendre, repris = { aReprendre = false }, ouvrir = ouvrir)
            Ecran.LISTES -> EcranListes(services, ouvrir, retour)
            Ecran.LISTE -> EcranListe(route.liste, services, ouvrir, retour)
            Ecran.AJOUTER -> EcranAjouter(ouvrir, retour)
            Ecran.TELEPHONE ->
                EcranTelephone(
                    services = services,
                    corriger = {
                        aCorriger = it
                        retour()
                        ouvrir(Route(Ecran.SAISIE, type = it.type))
                    },
                    retour = retour,
                    fini = racine,
                )
            Ecran.SAISIE ->
                EcranSaisie(
                    route = route,
                    depart = remember { aCorriger.also { aCorriger = null } },
                    services = services,
                    changerType = {
                        retour()
                        ouvrir(route.copy(type = it))
                    },
                    versTelephone = {
                        retour()
                        ouvrir(Route(Ecran.TELEPHONE))
                    },
                    retour = retour,
                    fini = racine,
                )
            Ecran.DROITS -> EcranDroits(retour)
            Ecran.ESSAIS -> EcranEssai(temoin, services.donnees, retour)
            Ecran.MASQUEES -> EcranMasquees(services, retour)
            Ecran.PARENTAL -> EcranParental(services, retour)
            Ecran.GUIDES -> EcranGuides(services, retour)
            Ecran.REGLAGES -> EcranReglages(services, ouvrir, retour)
            Ecran.LECTURE -> EcranLecture(services, retour)
            Ecran.LANGUE -> EcranLangue(langue, parler, retour)
            Ecran.A_PROPOS -> EcranAPropos(ouvrir, retour)
            Ecran.LICENCES -> EcranLicences(retour)
            Ecran.JOURNAL -> EcranJournal(services, retour)
            Ecran.SAUVEGARDE ->
                EcranSauvegarde(services, retour) {
                    restaure()
                    racine()
                }
        }
    }
}
