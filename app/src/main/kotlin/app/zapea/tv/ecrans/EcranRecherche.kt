package app.zapea.tv.ecrans

import android.database.SQLException
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.recherche
import app.zapea.coeur.guide.repere
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.TitreTrouve
import app.zapea.tv.donnees.TitresTrouves
import app.zapea.tv.donnees.Trouvailles
import app.zapea.tv.donnees.Trouve
import app.zapea.tv.lecture.Regard
import app.zapea.tv.listes.Logos
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.TimeZone

private const val REPOS_MS = 250L

private enum class EtatResultats { TROP_COURT, EN_COURS, FINI, ERREUR }

/** Au-delà, la recherche se sent. */
private const val LENTE_MS = 200L

/** Début du nom des lignes de chaque colonne. */
private const val CHAINE = "trouvee-"
private const val PROGRAMME = "programme-"
private const val TITRE = "titre-"

/**
 * Chaînes, programmes, films et séries trouvés. Le texte cherché n'est gardé nulle part : ni base, ni journal, ni
 * Android ; [memoire] ne le retient que le temps d'ouvrir un titre. [ouvrir] : fiche d'un film ou d'une série.
 */
@Composable
internal fun EcranRecherche(
    services: Services,
    menu: EtatMenu,
    memoire: EtatRecherche,
    aller: (Principal) -> Unit,
    enLigne: Boolean,
    regarder: (Regard) -> Unit,
    ouvrir: (Vise) -> Unit,
    fermer: () -> Unit,
) {
    val donnees = services.donnees
    val marques by donnees.marquages.observer()
    val imports by donnees.changements.observer()
    val guides by services.programmes.changements.observer()
    val catalogues by donnees.films.changements.observer()
    val index = services.indexeur.etat.observer()
    // Seule la fin de la préparation compte ici : son avancement ferait redessiner tous les résultats.
    val complet by remember { derivedStateOf { index.value.complet } }
    val comptes = listes(services)?.any { it.active && it.type == TypeListe.XTREAM } == true
    val selection = rememberSelection("recherche")
    val texte = memoire.texte
    var relance by remember { mutableIntStateOf(0) }
    var etat by remember { mutableStateOf(EtatResultats.TROP_COURT) }
    var chaines by remember { mutableStateOf(emptyList<Chaine>()) }
    var programmes by remember { mutableStateOf<Trouvailles?>(null) }
    var titres by remember { mutableStateOf<TitresTrouves?>(null) }
    var vise by remember { mutableStateOf<ProgrammeVise?>(null) }
    var choisi by remember { mutableIntStateOf(0) }
    var protege by remember { mutableStateOf(false) }
    Effet(marques) { protege = services.parental.existe() }
    val lignes = remember(titres) { titres.alternes() }
    // Nom du premier résultat de chaque colonne qui en a.
    val premiers =
        listOfNotNull(
            CHAINE.takeIf { chaines.isNotEmpty() },
            PROGRAMME.takeIf { !programmes?.lus.isNullOrEmpty() },
            TITRE.takeIf { lignes.isNotEmpty() },
        )
    Effet(texte, marques, imports, guides, catalogues, complet, relance) {
        val demande = recherche(texte)
        // Une mise à jour ne doit pas faire redescendre toute la liste : la sélection revient à sa place.
        val place = selection.courant.takeIf { nom -> listOf(CHAINE, PROGRAMME, TITRE).any(nom::startsWith) }
        // Un verrou vient peut-être d'être posé : les anciens résultats ne restent pas.
        chaines = emptyList()
        programmes = null
        titres = null
        if (vise != null) {
            vise = null
            selection.viser("recherche")
        }
        if (demande == null) {
            etat = EtatResultats.TROP_COURT
            if (place != null) selection.viser("recherche")
            return@Effet
        }
        etat = EtatResultats.EN_COURS
        delay(REPOS_MS)
        try {
            // Ensemble : la plus lente ne retarde pas les autres, et chacune se montre dès qu'elle est prête.
            coroutineScope {
                launch { chaines = donnees.chercher(demande) }
                launch { programmes = services.programmes.chercher(demande, services.horloge()) }
                launch {
                    val debut = SystemClock.elapsedRealtime()
                    titres = donnees.repertoire.chercher(demande)
                    val duree = SystemClock.elapsedRealtime() - debut
                    // Une durée, jamais ce qui a été cherché : c'est ce qui se relève sur la box.
                    if (duree > LENTE_MS) services.noter("Recherche de titres : $duree ms", null)
                }
            }
            etat = EtatResultats.FINI
            if (place != null) {
                val rang = place.substringAfterLast('-').toInt()
                val reste =
                    when {
                        place.startsWith(CHAINE) -> chaines.size
                        place.startsWith(PROGRAMME) -> programmes?.lus.orEmpty().size
                        else -> titres.alternes().size
                    }
                selection.viser(if (rang < reste) place else "recherche")
            }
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
                val suivant = premiers.firstOrNull()?.let { "${it}0" } ?: "recherche"
                val reglage = ReglageChamp("recherche", R.string.recherche, suivant)
                Champ(reglage, texte, selection, icone = Icone.RECHERCHE) { memoire.texte = it }
            }
            // Une liste M3U entre dans la recherche avec son import : il n'y a rien à préparer.
            if (comptes) BandeIndex(services, selection)
            Message(etat, texte, premiers.isEmpty())
            if (etat == EtatResultats.ERREUR) {
                Bouton(stringResource(R.string.reessayer), selection.de("recherche-reessayer")) { relance++ }
            }
            val choisir: (Int, Trouve) -> Unit = { rang, trouve ->
                val regard = trouve.chaine.enRegard()
                val (debut, fin, titre) = trouve.programme
                if (services.horloge() in debut until fin) {
                    regarder(regard)
                } else {
                    choisi = rang
                    vise = ProgrammeVise(regard, debut, fin, titre)
                }
            }
            Resultats(premiers, Modifier.weight(1f)) { colonne ->
                when (colonne) {
                    CHAINE -> LesChaines(chaines, services.logos, selection) { regarder(it.enRegard()) }
                    PROGRAMME -> LesProgrammes(programmes, selection, choisir)
                    else -> LesTitres(lignes, titres?.partiel == true, selection) { ouvrir(it.vise()) }
                }
            }
            if (protege) SansVerrouilles()
        }
    }
    vise?.let { montre ->
        PanneauProgramme(montre, services.horloge(), regarder, fermer = {
            vise = null
            selection.viser("$PROGRAMME$choisi")
        })
    }
}

/** [rien] : aucun résultat à l'écran. Dès qu'il y en a, ils se passent de message. */
@Composable
private fun Message(
    etat: EtatResultats,
    cherche: String,
    rien: Boolean,
) {
    val texte =
        when {
            etat == EtatResultats.TROP_COURT -> stringResource(R.string.recherche_courte)
            etat == EtatResultats.ERREUR -> stringResource(R.string.recherche_erreur)
            !rien -> null
            etat == EtatResultats.EN_COURS -> stringResource(R.string.recherche_en_cours)
            else -> stringResource(R.string.recherche_vide, cherche)
        }
    if (texte != null) TexteDePage(texte, Modifier.testTag("recherche-etat"), taille = 18)
}

/**
 * Dit dès qu'un code existe, quoi que l'on cherche : une ligne « Chaîne verrouillée », qui viendrait ou partirait au
 * fil des lettres, livrerait un nom (DC-28).
 */
@Composable
private fun SansVerrouilles() {
    val place = Modifier.padding(start = LesMesures.contour, top = 6.dp).testTag("recherche-verrous")
    Texte(stringResource(R.string.recherche_verrous), place, taille = 14, couleur = LesCouleurs.texteDoux)
}

/**
 * Les [colonnes] qui ont des résultats, chacune avec son défilement ; jamais plus large que la moitié de l'écran. Sur
 * un petit écran, l'une sous l'autre.
 */
@Composable
private fun Resultats(
    colonnes: List<String>,
    modifier: Modifier,
    contenu: @Composable (String) -> Unit,
) {
    val defilante: @Composable (Modifier, @Composable () -> Unit) -> Unit = { place, dedans ->
        Column(place.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            dedans()
        }
    }
    if (!LesMesures.large) return defilante(modifier) { colonnes.forEach { key(it) { contenu(it) } } }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        colonnes.forEach { key(it) { defilante(Modifier.weight(1f)) { contenu(it) } } }
        if (colonnes.size == 1) Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun TitreDeColonne(texte: Int) {
    val place = Modifier.padding(start = LesMesures.contour, top = 6.dp, bottom = 4.dp)
    Texte(stringResource(texte), place, taille = 18, lignes = 1, gras = true)
}

@Composable
private fun LesChaines(
    chaines: List<Chaine>,
    logos: Logos,
    selection: Selection,
    choisir: (Chaine) -> Unit,
) {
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
                modifier = selection.de("$CHAINE$i"),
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
        val (debut, _, titre) = trouve.programme
        val quand = "${jour(debut)} ${repere(debut, TimeZone.getDefault())}"
        Ligne(
            texte = titre,
            modifier = selection.de("$PROGRAMME$i"),
            detail = stringResource(R.string.avec_point, quand, trouve.chaine.nom),
        ) { choisir(i, trouve) }
    }
}

/** Le zapping continue dans son groupe. */
private fun Chaine.enRegard() = Regard(this, groupe)

/** Films et séries mêlés : une recherche de deux lettres montre les deux, sans descendre. */
private fun TitresTrouves?.alternes(): List<TitreTrouve> {
    if (this == null) return emptyList()
    val rangs = 0 until maxOf(films.size, series.size)
    return rangs.flatMap { listOfNotNull(films.getOrNull(it), series.getOrNull(it)) }
}

/** Tous libres : la recherche n'en rend pas d'autres. */
@Composable
private fun LesTitres(
    titres: List<TitreTrouve>,
    partiel: Boolean,
    selection: Selection,
    choisir: (TitreTrouve) -> Unit,
) {
    TitreDeColonne(R.string.films_et_series)
    if (partiel) TexteDePage(stringResource(R.string.titres_partiels), Modifier.testTag("titres-partiels"))
    titres.forEachIndexed { i, trouve ->
        key(trouve.id) {
            val serie = trouve.sorte == Sorte.SERIE
            val sorte = stringResource(if (serie) R.string.une_serie else R.string.un_film)
            Ligne(
                texte = trouve.nom,
                modifier = selection.de("$TITRE$i"),
                detail = stringResource(R.string.avec_point, sorte, trouve.rayon),
                avant = { Pellicule(trouve.nom, if (serie) Icone.SERIES else Icone.FILMS) },
            ) { choisir(trouve) }
        }
    }
}

/** À la place d'une affiche, qui serait à demander : la teinte du titre, et ce qu'il est. */
@Composable
private fun Pellicule(
    nom: String,
    icone: Icone,
) {
    val couleurs = LesCouleurs
    Box(Modifier.size(34.dp).clip(FormeTuile).background(couleurs.teinte(nom)), Alignment.Center) {
        Dessin(icone, couleurs.texte, cote = 19.dp)
    }
}
