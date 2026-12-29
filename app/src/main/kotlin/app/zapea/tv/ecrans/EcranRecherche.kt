package app.zapea.tv.ecrans

import android.database.SQLException
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.guide.repere
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Trouvailles
import app.zapea.tv.donnees.Trouve
import app.zapea.tv.lecture.Regard
import kotlinx.coroutines.delay
import java.util.TimeZone

private const val REPOS_MS = 250L

private enum class EtatResultats { TROP_COURT, EN_COURS, RIEN, PRETS, ERREUR }

/** Chaînes et programmes trouvés. Le texte cherché n'est gardé nulle part : ni base, ni journal, ni Android. */
@Composable
internal fun EcranRecherche(
    services: Services,
    menu: EtatMenu,
    aller: (Principal) -> Unit,
    enLigne: Boolean,
    regarder: (Regard) -> Unit,
    fermer: () -> Unit,
) {
    val donnees = services.donnees
    val marques by donnees.marquages.observer()
    val listes by donnees.changements.observer()
    val guides by services.programmes.changements.observer()
    val selection = rememberSelection("recherche")
    var texte by remember { mutableStateOf("") }
    var relance by remember { mutableIntStateOf(0) }
    var etat by remember { mutableStateOf(EtatResultats.TROP_COURT) }
    var chaines by remember { mutableStateOf(emptyList<Chaine>()) }
    var programmes by remember { mutableStateOf<Trouvailles?>(null) }
    var vise by remember { mutableStateOf<ProgrammeVise?>(null) }
    var choisi by remember { mutableIntStateOf(0) }
    Effet(texte, marques, listes, guides, relance) {
        val demande = recherche(texte)
        // Une mise à jour ne doit pas faire redescendre toute la liste : la sélection revient à sa place.
        val place = selection.courant.takeIf { it.startsWith("trouvee-") || it.startsWith("programme-") }
        // Un verrou vient peut-être d'être posé : les anciens résultats ne restent pas.
        chaines = emptyList()
        programmes = null
        if (vise != null) {
            vise = null
            selection.viser("recherche")
        }
        if (demande == null) {
            etat = EtatResultats.TROP_COURT
            return@Effet
        }
        etat = EtatResultats.EN_COURS
        delay(REPOS_MS)
        try {
            chaines = donnees.chercher(demande)
            val lus = services.programmes.chercher(demande, services.horloge())
            programmes = lus
            etat = if (chaines.isEmpty() && lus.lus.isEmpty()) EtatResultats.RIEN else EtatResultats.PRETS
            if (place != null) selection.viser(if (etat == EtatResultats.PRETS) place else "recherche")
        } catch (_: SQLException) {
            etat = EtatResultats.ERREUR
        }
    }
    AvecMenu(
        ici = Principal.RECHERCHE,
        services = services,
        menu = menu,
        aller = aller,
        versContenu = { selection.demander() },
        fond = Modifier.background(FondVoile),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(LesMesures.bords)
                    .testTag("ecran-recherche"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val suivant = if (chaines.isNotEmpty()) "trouvee-0" else "recherche"
            Champ(ReglageChamp("recherche", R.string.recherche, suivant), texte, selection) { texte = it }
            Message(etat, texte)
            if (!enLigne) Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
            Bouton(stringResource(R.string.retour), selection.de("fermer"), action = fermer)
            if (etat == EtatResultats.ERREUR) {
                Bouton(stringResource(R.string.reessayer), selection.de("recherche-reessayer")) { relance++ }
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Colonne(R.string.chaines_titre, chaines.isNotEmpty()) {
                    chaines.forEachIndexed { i, chaine ->
                        Bouton(chaine.titre(), selection.de("trouvee-$i")) { regarder(chaine.enRegard()) }
                    }
                }
                val lus = programmes
                Colonne(R.string.recherche_programmes, lus != null && lus.lus.isNotEmpty()) {
                    if (lus?.partiel == true) {
                        Texte(stringResource(R.string.recherche_partielle), Modifier.testTag("partiel"))
                    }
                    lus?.lus.orEmpty().forEachIndexed { i, trouve ->
                        Bouton(trouve.enClair(), selection.de("programme-$i")) {
                            val regard = trouve.chaine.enRegard()
                            val programme = trouve.programme
                            val enCours = programme == null || services.horloge() in programme.debut until programme.fin
                            if (enCours) {
                                regarder(regard)
                            } else {
                                choisi = i
                                vise = programme?.let { ProgrammeVise(regard, it.debut, it.fin, it.titre) }
                            }
                        }
                    }
                }
            }
        }
    }
    vise?.let { montre ->
        PanneauProgramme(montre, services.horloge(), regarder, fermer = {
            vise = null
            selection.viser("programme-$choisi")
        })
    }
}

@Composable
private fun Message(
    etat: EtatResultats,
    cherche: String,
) {
    val texte =
        when (etat) {
            EtatResultats.TROP_COURT -> stringResource(R.string.recherche_courte)
            EtatResultats.EN_COURS -> stringResource(R.string.recherche_en_cours)
            EtatResultats.RIEN -> stringResource(R.string.recherche_vide, cherche)
            EtatResultats.ERREUR -> stringResource(R.string.recherche_erreur)
            EtatResultats.PRETS -> null
        }
    if (texte != null) Texte(texte, Modifier.testTag("recherche-etat"))
}

@Composable
private fun RowScope.Colonne(
    titre: Int,
    visible: Boolean,
    contenu: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (visible) {
            Texte(stringResource(titre), taille = 20)
            contenu()
        }
    }
}

@Composable
private fun Trouve.enClair(): String {
    val lu = programme ?: return chaine.titre()
    val quand = "${jour(lu.debut)} ${repere(lu.debut, TimeZone.getDefault())}"
    return stringResource(R.string.recherche_programme, lu.titre, quand, chaine.nom)
}

/** Verrouillée, elle ne dit pas son groupe : le zapping le retrouvera une fois le code donné. */
private fun Chaine.enRegard() = Regard(this, groupe.takeUnless { verrouillee }, aSituer = verrouillee)
