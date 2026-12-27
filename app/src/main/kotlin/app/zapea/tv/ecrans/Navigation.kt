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
import app.zapea.tv.donnees.Parental
import app.zapea.tv.essai.EcranEssai
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.Logos
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.saisie.Telephone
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
    val enLigne: StateFlow<Boolean>,
    /** État du compte d'une liste chez son fournisseur, ou nul s'il ne le dit pas. */
    val compte: suspend (Long) -> EtatCompte?,
    val rythme: Rythme,
    val lecteur: (Context) -> Lecteur,
)

enum class Ecran { CHAINES, LISTES, LISTE, AJOUTER, TELEPHONE, SAISIE, DROITS, ESSAIS, MASQUEES, PARENTAL }

/** [liste] à 0 : nouvelle liste. Ne contient jamais de secret : Android garde la pile hors de l'application. */
data class Route(
    val ecran: Ecran,
    val liste: Long = 0,
    val type: TypeListe = TypeListe.M3U,
) {
    fun enTexte() = "$ecran $liste $type"
}

private fun routeDepuis(texte: String): Route {
    val (ecran, liste, type) = texte.split(' ')
    return Route(Ecran.valueOf(ecran), liste.toLong(), TypeListe.valueOf(type))
}

private val GardePile =
    listSaver<SnapshotStateList<Route>, String>(
        save = { pile -> pile.map { it.enTexte() } },
        restore = { textes -> textes.map(::routeDepuis).toMutableStateList() },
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
    LaunchedEffect(Unit) { droits = donnees.reglage(DROITS) != null }
    Box(Modifier.fillMaxSize().background(Fond)) {
        when (droits) {
            null -> Unit
            true -> Pile(pile, services, temoin)
            false ->
                EcranBienvenue {
                    portee.launch {
                        donnees.regler(DROITS, "oui")
                        pile += Route(Ecran.AJOUTER)
                        droits = true
                    }
                }
        }
    }
}

@Composable
private fun Pile(
    pile: SnapshotStateList<Route>,
    services: Services,
    temoin: String,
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
        }
    }
}
