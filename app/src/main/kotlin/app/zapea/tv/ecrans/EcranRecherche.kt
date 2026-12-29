package app.zapea.tv.ecrans

import android.database.SQLException
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import app.zapea.tv.listes.Logos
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
        fond = Modifier.background(LesCouleurs.voile),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(LesMesures.bordsDePage)
                    .testTag("ecran-recherche"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LigneDuHaut(services.horloge, enLigne, selection.de("fermer"), stringResource(R.string.fermer), fermer) {
                val suivant = if (chaines.isNotEmpty()) "trouvee-0" else "recherche"
                val reglage = ReglageChamp("recherche", R.string.recherche, suivant)
                Champ(reglage, texte, selection, icone = Icone.RECHERCHE) { texte = it }
            }
            Message(etat, texte)
            if (etat == EtatResultats.ERREUR) {
                Bouton(stringResource(R.string.reessayer), selection.de("recherche-reessayer")) { relance++ }
            }
            val choisir: (Int, Trouve) -> Unit = { rang, trouve ->
                val regard = trouve.chaine.enRegard()
                val programme = trouve.programme
                val enCours = programme == null || services.horloge() in programme.debut until programme.fin
                if (enCours) {
                    regarder(regard)
                } else {
                    choisi = rang
                    vise = programme?.let { ProgrammeVise(regard, it.debut, it.fin, it.titre) }
                }
            }
            Resultats(
                chaines = { LesChaines(chaines, services.logos, selection) { regarder(it.enRegard()) } },
                programmes = { LesProgrammes(programmes, selection, choisir) },
                modifier = Modifier.weight(1f),
            )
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
    if (texte != null) TexteDePage(texte, Modifier.testTag("recherche-etat"), taille = 18)
}

/** Deux colonnes, chacune avec son défilement ; sur un petit écran, l'une sous l'autre. */
@Composable
private fun Resultats(
    chaines: @Composable () -> Unit,
    programmes: @Composable () -> Unit,
    modifier: Modifier,
) {
    val colonne: @Composable (Modifier, @Composable () -> Unit) -> Unit = { place, contenu ->
        Column(place.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            contenu()
        }
    }
    if (LesMesures.large) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            colonne(Modifier.weight(1f), chaines)
            colonne(Modifier.weight(1f), programmes)
        }
    } else {
        colonne(modifier) {
            chaines()
            programmes()
        }
    }
}

@Composable
private fun TitreDeColonne(texte: Int) {
    val place = Modifier.padding(start = LesMesures.contour, top = 6.dp, bottom = 4.dp)
    Texte(stringResource(texte), place, taille = 18, lignes = 1, gras = true)
}

/** Verrouillée, une chaîne n'a ni nom, ni numéro, ni logo : la base ne les donne pas. */
@Composable
private fun LesChaines(
    chaines: List<Chaine>,
    logos: Logos,
    selection: Selection,
    choisir: (Chaine) -> Unit,
) {
    if (chaines.isEmpty()) return
    TitreDeColonne(R.string.chaines_titre)
    chaines.forEachIndexed { i, chaine ->
        key(chaine.id) {
            val logo = rememberLogo(chaine, logos)
            val apres: @Composable (Color) -> Unit = { encre ->
                if (chaine.favorite) Dessin(Icone.FAVORI, encre, cote = 16.dp, plein = true)
                chaine.numero?.let { Texte("$it", taille = 14, couleur = encre) }
            }
            Ligne(
                texte = chaine.nomLisible(),
                modifier = selection.de("trouvee-$i"),
                avant = { Tuile(chaine.nom, logo, 34.dp) },
                apres = apres,
            ) { choisir(chaine) }
        }
    }
}

@Composable
private fun LesProgrammes(
    lus: Trouvailles?,
    selection: Selection,
    choisir: (Int, Trouve) -> Unit,
) {
    if (lus == null || lus.lus.isEmpty()) return
    TitreDeColonne(R.string.recherche_programmes)
    if (lus.partiel) TexteDePage(stringResource(R.string.recherche_partielle), Modifier.testTag("partiel"))
    lus.lus.forEachIndexed { i, trouve ->
        val lu = trouve.programme
        val quand = lu?.let { "${jour(it.debut)} ${repere(it.debut, TimeZone.getDefault())}" }
        Ligne(
            texte = lu?.titre ?: trouve.chaine.nomLisible(),
            modifier = selection.de("programme-$i"),
            detail = quand?.let { stringResource(R.string.avec_point, it, trouve.chaine.nom) },
        ) { choisir(i, trouve) }
    }
}

/** Verrouillée, elle ne dit pas son groupe : le zapping le retrouvera une fois le code donné. */
private fun Chaine.enRegard() = Regard(this, groupe.takeUnless { verrouillee }, aSituer = verrouillee)
