package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.guide.repere
import app.zapea.coeur.lecture.Fenetre
import app.zapea.coeur.lecture.Vue
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Liste
import app.zapea.tv.lecture.Regard
import kotlinx.coroutines.delay
import java.util.TimeZone

const val LIGNES_CHAINES = 7
internal const val CADENAS = "🔒"
private const val PAGE = 100
private const val PAGES_MAX = 5

/** De quoi remplir la largeur d'une télé : au-delà, un groupe ne se verrait pas. */
private const val ONGLETS_MAX = 9
private const val PROGRAMMES_MAX = 200

/** Pendant un défilement rapide, ni programme, ni logo n'est demandé. */
private const val REPOS_MS = 150L
private const val RELIRE_MIN_MS = 1_000L
private const val RELIRE_MAX_MS = 600_000L
private val HAUTEUR_LIGNE = 54.dp
private val HAUTEUR_CHOISIE = 96.dp
private val HAUTEUR_ONGLET = 36.dp

/** La ligne choisie dépasse un peu les autres, des deux côtés. */
internal val DEBORD = 7.dp

/** Onglet : les favoris ([liste] nulle), une liste entière ([groupe] nul), ou un groupe. */
data class Rayon(
    val liste: Liste?,
    val groupe: String?,
    val chaines: Int,
    val verrouille: Boolean = false,
) {
    val favoris: Boolean get() = liste == null
}

/** Ce qui suffit à retrouver sa place au retour d'un autre écran. [liste] à 0 : les favoris. */
data class Place(
    val liste: Long,
    val groupe: String?,
    val rang: Int,
    /** Le nom de ce groupe ne doit pas sortir de l'application. */
    val verrouillee: Boolean = false,
)

@Stable
class EtatChaines(
    private val donnees: Donnees,
) {
    var rayons by mutableStateOf(emptyList<Rayon>())
        private set
    var onglet by mutableIntStateOf(0)
        private set
    var lignes by mutableStateOf(Fenetre(0, LIGNES_CHAINES))
        private set
    private var surOnglets by mutableStateOf(false)
    private val pages = mutableStateMapOf<Int, List<Chaine>>()

    /** Change quand les pages sont oubliées : une lecture commencée avant n'est plus bonne. */
    private var version = 0

    /** Ce qui passe sur les chaînes déjà vues, par numéro de ligne. */
    var programmes by mutableStateOf(emptyMap<Long, Programme>())
        private set

    /** Vrai quand les flèches agissent sur les chaînes, faux sur les onglets. Un groupe vide n'a que son onglet. */
    val dansChaines: Boolean get() = !surOnglets && lignes.nombre > 0
    val rayon: Rayon? get() = rayons.getOrNull(onglet)
    val choisie: Chaine? get() = chaine(lignes.choisie)
    val place: Place? get() = rayon?.let { Place(it.liste?.id ?: 0, it.groupe, lignes.choisie, it.verrouille) }

    /** L'onglet choisi se montre en deuxième, pour laisser voir celui d'avant. */
    val onglets: IntRange
        get() {
            val premier = maxOf(0, onglet - 1)
            return premier until minOf(rayons.size, premier + ONGLETS_MAX)
        }

    /** Chaînes à l'écran, déjà lues. */
    val visibles: List<Long> get() = lignes.visibles.mapNotNull { chaine(it)?.id }

    fun chaine(rang: Int): Chaine? = pages[rang / PAGE]?.getOrNull(rang % PAGE)

    /** Relit les groupes et garde la chaîne choisie, même si la liste a changé. Tout se remplace d'un coup. */
    suspend fun rafraichir(
        listes: List<Liste>,
        souvenir: Place?,
    ) {
        val neufs = lireRayons(listes)
        val voulue = place ?: souvenir
        val index = voulue?.let { neufs.indexDe(it.liste, it.groupe) } ?: -1
        // Sans souvenir : les favoris s'il y en a, sinon la première liste. Groupe disparu : son voisin.
        val depart = if ((neufs.firstOrNull()?.chaines ?: 0) > 0) 0 else 1
        val choisi =
            when {
                index >= 0 -> index
                voulue == null -> depart
                else -> onglet
            }.coerceIn(0, maxOf(0, neufs.size - 1))
        val neuf = neufs.getOrNull(choisi)
        val vide = Fenetre(neuf?.chaines ?: 0, LIGNES_CHAINES)
        val fenetre =
            if (index < 0) {
                vide
            } else {
                val suivie = choisie?.let { donnees.actuelle(it) }?.takeIf { it.favorite || neuf?.favoris != true }
                val rang = suivie?.let { rangDe(it, neuf) } ?: voulue?.rang ?: 0
                if (place == null) vide.centrer(rang) else lignes.suivre(vide.nombre, rang)
            }
        val lues = pagesDe(fenetre).associateWith { lirePage(neuf, it) }
        rayons = neufs
        onglet = choisi
        lignes = fenetre
        version++
        pages.clear()
        pages.putAll(lues)
    }

    private suspend fun lireRayons(listes: List<Liste>): List<Rayon> {
        val deListes =
            listes.filter { it.active }.flatMap { liste ->
                val groupes = donnees.groupes(liste.id)
                val toutes = Rayon(liste, null, groupes.sumOf { it.chaines })
                listOf(toutes) + groupes.map { Rayon(liste, it.nom, it.chaines, it.verrouille) }
            }
        val favoris = Rayon(null, null, donnees.nombreFavoris())
        return if (deListes.isEmpty()) emptyList() else listOf(favoris) + deListes
    }

    private fun List<Rayon>.indexDe(
        liste: Long,
        groupe: String?,
    ) = indexOfFirst { (it.liste?.id ?: 0) == liste && it.groupe == groupe }

    private suspend fun rangDe(
        chaine: Chaine,
        rayon: Rayon?,
    ) = donnees.rang(chaine, rayon?.groupe, rayon?.favoris == true)

    /** Se place sur la chaîne regardée. */
    suspend fun montrer(regard: Regard) {
        val index = rayons.indexDe(if (regard.favoris) 0 else regard.chaine.liste, regard.groupe)
        if (index < 0) return
        val rang = rangDe(regard.chaine, rayons[index])
        if (index != onglet) choisirRayon(index)
        // Déjà à l'écran, la fenêtre ne bouge pas : on retrouve la liste comme on l'a quittée.
        if (rang !in lignes.visibles) lignes = lignes.centrer(rang)
        lignes = lignes.viser(rang)
        surOnglets = false
        charger()
    }

    private fun pagesDe(fenetre: Fenetre): IntRange {
        val visibles = fenetre.visibles
        return (visibles.first / PAGE)..(maxOf(visibles.first, visibles.last) / PAGE)
    }

    private suspend fun lirePage(
        rayon: Rayon?,
        page: Int,
    ): List<Chaine> =
        when {
            rayon == null -> emptyList()
            rayon.liste == null -> donnees.pageFavoris(page * PAGE, PAGE)
            else -> donnees.chaines(rayon.liste.id, page * PAGE, PAGE, rayon.groupe)
        }

    /** Lit les pages visibles, et oublie les plus lointaines. */
    suspend fun charger() {
        val rayon = rayon ?: return
        val voulues = pagesDe(lignes)
        for (page in voulues) {
            if (page in pages) continue
            val demandee = version
            val lues = lirePage(rayon, page)
            if (demandee != version) return
            pages[page] = lues
        }
        if (pages.size > PAGES_MAX) pages.keys.filter { it !in voulues }.forEach(pages::remove)
    }

    /** Programmes des lignes visibles seulement ; les autres se liront en y arrivant. */
    suspend fun lireProgrammes(instant: Long) {
        val lues = visibles
        val passent = donnees.guides.enCours(lues, instant)
        val gardes = if (programmes.size > PROGRAMMES_MAX) emptyMap() else programmes - lues.toSet()
        programmes = gardes + passent
    }

    /** Temps avant que le premier programme visible se termine. */
    fun attente(instant: Long): Long {
        val fin = visibles.mapNotNull { programmes[it]?.fin }.minOrNull() ?: return RELIRE_MAX_MS
        return (fin - instant).coerceIn(RELIRE_MIN_MS, RELIRE_MAX_MS)
    }

    private fun choisirRayon(index: Int) {
        onglet = index
        lignes = Fenetre(rayon?.chaines ?: 0, LIGNES_CHAINES)
        pages.clear()
        version++
    }

    /** Faux quand le bord est atteint. */
    fun deplacer(ecart: Int): Boolean {
        val avant = lignes
        lignes = avant.deplacer(ecart)
        return lignes != avant
    }

    /** Groupe voisin, sur sa première ligne. Depuis un onglet, la sélection reste sur les onglets. */
    fun changerDeGroupe(ecart: Int): Boolean {
        val voulu = onglet + ecart
        if (voulu !in rayons.indices) return false
        choisirRayon(voulu)
        return true
    }

    fun entrer(): Boolean {
        val possible = !dansChaines && lignes.nombre > 0
        if (possible) surOnglets = false
        return possible
    }

    /** Des chaînes aux onglets. */
    fun sortir(): Boolean = dansChaines.also { surOnglets = true }

    /** [rester] : la sélection va sur l'onglet, pour agir sur le groupe ; sinon, sur sa première chaîne. */
    fun viserRayon(
        index: Int,
        rester: Boolean = false,
    ) {
        if (index != onglet) choisirRayon(index)
        surOnglets = rester
    }

    fun viserChaine(rang: Int) {
        lignes = lignes.viser(rang)
        surOnglets = false
    }

    /** Ce que visent les actions ; nul sur « Favoris » ou sur une liste entière. */
    fun cible(): Cible? {
        if (dansChaines) return choisie?.let { Cible.UneChaine(it) }
        val rayon = rayon
        val liste = rayon?.liste
        val groupe = rayon?.groupe
        return if (liste == null || groupe == null) null else Cible.UnGroupe(liste.id, groupe, rayon.verrouille)
    }
}

/**
 * Groupes en onglets, chaînes dessous avec ce qui y passe. Un seul élément reçoit les flèches, et seul ce qui est
 * visible existe. [fiche] : celle de la chaîne choisie. [regardee] : la chaîne ouverte derrière, marquée dans la liste.
 */
@Composable
internal fun GrilleChaines(
    etat: EtatChaines,
    services: Services,
    fiche: Fiche?,
    regardee: Vue?,
    focus: FocusRequester,
    agir: (Cible, clavier: Boolean) -> Unit,
    regarder: (Regard) -> Unit,
    modifier: Modifier = Modifier,
) {
    LireLaListe(etat, services)
    val maintenant = rememberMaintenant(services.horloge)
    val valider = { etat.choisie?.let { regarder(Regard(it, etat.rayon?.groupe, etat.rayon?.favoris == true)) } }
    val options = { clavier: Boolean -> etat.cible()?.let { agir(it, clavier) } }
    val annonce = etat.annonce()
    var active by remember { mutableStateOf(false) }
    Column(
        modifier =
            modifier
                .testTag("chaines")
                .semantics { contentDescription = annonce }
                .onFocusChanged { active = it.isFocused }
                .onKeyEvent { evenement ->
                    val touche = evenement.nativeKeyEvent
                    val appui = evenement.type == KeyEventType.KeyDown
                    when (touche.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            // Au relâchement : la même touche ne doit pas agir aussi dans l'écran suivant.
                            if (appui && touche.repeatCount == 1) options(true)
                            if (!appui && !etat.entrer()) valider()
                            true
                        }
                        KeyEvent.KEYCODE_MENU -> true.also { if (!appui) options(false) }
                        else -> appui && (etat.traiter(touche.keyCode, touche.repeatCount) || touche.repeatCount > 0)
                    }
                }.focusRequester(focus)
                .focusProperties { canFocus = true }
                .focusable()
                .defilement { etat.deplacer(it) },
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Onglets(etat, active && !etat.dansChaines) { options(false) }
        if (etat.lignes.nombre == 0) {
            val vide = if (etat.rayon?.favoris == true) R.string.favoris_vides else R.string.aucune_chaine
            Texte(stringResource(vide), Modifier.padding(horizontal = DEBORD).testTag("colonne-vide"))
        } else {
            Column {
                for (rang in etat.lignes.visibles) {
                    val chaine = etat.chaine(rang)
                    key(chaine?.id ?: -rang) {
                        val choisir: () -> Unit = {
                            etat.viserChaine(rang)
                            valider()
                        }
                        val appuyer: () -> Unit = {
                            etat.viserChaine(rang)
                            options(false)
                        }
                        val ligne =
                            chaine?.let {
                                LigneLue(
                                    chaine = it,
                                    // Lu ici : choisir la ligne ne doit pas faire clignoter son logo.
                                    logo = rememberLogo(it, services.logos),
                                    passe = etat.programme(it, maintenant),
                                    ouverte = regardee.designe(it),
                                    maintenant = maintenant,
                                )
                            }
                        if (rang == etat.lignes.choisie) {
                            val sienne = fiche.takeIf { chaine?.verrouillee == false }
                            LigneChoisie(ligne, sienne, active && etat.dansChaines, choisir, appuyer)
                        } else {
                            LigneChaine(ligne, choisir, appuyer)
                        }
                    }
                }
            }
        }
    }
}

/** Pages et programmes de ce qui est visible, relus quand il le faut. Rien pendant un défilement rapide. */
@Composable
private fun LireLaListe(
    etat: EtatChaines,
    services: Services,
) {
    val marques by services.donnees.marquages.observer()
    val listes by services.donnees.changements.observer()
    val guides by services.programmes.changements.observer()
    Effet(etat.rayon, etat.lignes.premiere) { etat.charger() }
    Effet(etat.visibles, marques, listes, guides) {
        if (etat.programmes.isNotEmpty()) delay(REPOS_MS)
        while (true) {
            val instant = services.horloge()
            etat.lireProgrammes(instant)
            delay(etat.attente(instant))
        }
    }
}

private fun Vue?.designe(chaine: Chaine) = this != null && liste == chaine.liste && trace == chaine.trace

/** Verrouillée depuis la dernière lecture, une chaîne ne dit déjà plus rien. */
private fun EtatChaines.programme(
    chaine: Chaine,
    maintenant: Long,
): Programme? = programmes[chaine.id]?.takeIf { !chaine.verrouillee && maintenant < it.fin }

private fun EtatChaines.traiter(
    touche: Int,
    repetitions: Int,
): Boolean =
    when (touche) {
        // Une touche maintenue s'arrête à la première ligne ; un nouvel appui va aux onglets.
        KeyEvent.KEYCODE_DPAD_UP -> dansChaines && (deplacer(-1) || (repetitions == 0 && sortir()))
        KeyEvent.KEYCODE_DPAD_DOWN -> if (dansChaines) deplacer(1) else entrer()
        KeyEvent.KEYCODE_DPAD_RIGHT -> changerDeGroupe(1)
        KeyEvent.KEYCODE_DPAD_LEFT -> changerDeGroupe(-1)
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> deplacer(-LIGNES_CHAINES)
        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> deplacer(LIGNES_CHAINES)
        else -> false
    }

@Composable
private fun EtatChaines.annonce(): String {
    val rayon = rayon?.titre(rayons).orEmpty()
    val chaine = choisie?.takeIf { dansChaines } ?: return rayon
    val passe = programmes[chaine.id]?.takeIf { !chaine.verrouillee }
    return listOfNotNull(chaine.titre(), passe?.titre, rayon).joinToString()
}

/** [actif] : les flèches agissent sur les onglets. [options] : actions du groupe, une fois son onglet choisi. */
@Composable
private fun Onglets(
    etat: EtatChaines,
    actif: Boolean,
    options: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(HAUTEUR_ONGLET)
                .effacerVersLaDroite()
                .padding(start = DEBORD)
                .wrapContentWidth(Alignment.Start, unbounded = true),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        for (rang in etat.onglets) {
            key(rang) {
                val appuyer: () -> Unit = {
                    etat.viserRayon(rang, rester = true)
                    options()
                }
                val choisi = rang == etat.onglet
                Onglet(etat.rayons[rang], etat.rayons, choisi, choisi && actif, appuyer) { etat.viserRayon(rang) }
            }
        }
    }
}

/** Le nombre de chaînes n'est pas écrit, mais il est dit. */
@Composable
private fun Onglet(
    rayon: Rayon,
    tous: List<Rayon>,
    choisi: Boolean,
    actif: Boolean,
    appuyer: () -> Unit,
    choisir: () -> Unit,
) {
    val couleurs = LesCouleurs
    val encre = if (choisi) couleurs.surActif else couleurs.texteDoux
    val dit = rayon.titre(tous)
    Row(
        modifier =
            Modifier
                .fillMaxHeight()
                .clip(FormeRonde)
                .background(if (choisi) couleurs.actif else Color.Transparent)
                .border(LesMesures.contour, if (actif) couleurs.accent else Color.Transparent, FormeRonde)
                .focusProperties { canFocus = false }
                .combinedClickable(onLongClick = appuyer, onClick = choisir)
                .semantics { contentDescription = dit }
                .testTag(if (choisi) "groupe-choisi" else "groupe")
                .padding(horizontal = if (choisi) 16.dp else 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rayon.verrouille) Dessin(Icone.CADENAS, encre, cote = 16.dp)
        Texte(rayon.nom(tous), Modifier.widthIn(max = 180.dp), lignes = 1, couleur = encre, gras = choisi)
    }
}

/** Ce qui continue au-delà se devine, au lieu d'être coupé net. */
private fun Modifier.effacerVersLaDroite(): Modifier =
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen, clip = true).drawWithContent {
        drawContent()
        val fondu = Brush.horizontalGradient(0.85f to Color.Black, 1f to Color.Transparent)
        drawRect(fondu, blendMode = BlendMode.DstIn)
    }

/** [passe] : ce que la chaîne montre en ce moment, si on le sait. [ouverte] : c'est elle que l'on regarde. */
@Immutable
private class LigneLue(
    val chaine: Chaine,
    val logo: ImageBitmap?,
    val passe: Programme?,
    val ouverte: Boolean,
    val maintenant: Long,
)

/** [ligne] nulle : pas encore lue. */
@Composable
private fun LigneChaine(
    ligne: LigneLue?,
    choisir: () -> Unit,
    appuyer: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(HAUTEUR_LIGNE)
                .clip(Forme)
                .focusProperties { canFocus = false }
                .combinedClickable(onLongClick = appuyer, onClick = choisir)
                .testTag("chaine")
                .padding(horizontal = DEBORD + 6.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ligne == null) Texte("…", couleur = LesCouleurs.texteDiscret) else Contenu(ligne)
    }
}

@Composable
private fun RowScope.Contenu(ligne: LigneLue) {
    val couleurs = LesCouleurs
    val chaine = ligne.chaine
    Tuile(chaine.nom, ligne.logo, 38.dp)
    Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Texte(chaine.nomLisible(), Modifier.weight(1f, fill = false), taille = 17, lignes = 1, gras = true)
            if (ligne.ouverte) EnCours(couleurs.accent)
        }
        val titre = ligne.passe?.titre
        if (titre != null) Texte(titre, taille = 14, lignes = 1, couleur = couleurs.texteDoux)
    }
    if (ligne.passe != null) {
        Barre(ligne.passe.part(ligne.maintenant), Modifier.width(60.dp), hauteur = 4.dp)
    }
}

/** Une icône et un mot : la couleur ne suffit pas à reconnaître la chaîne que l'on regarde. */
@Composable
private fun EnCours(couleur: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        Dessin(Icone.LECTURE, couleur, cote = 12.dp)
        val mot = stringResource(R.string.chaine_en_cours)
        Texte(mot, Modifier.testTag("chaine-en-cours"), taille = 12, lignes = 1, couleur = couleur, gras = true)
    }
}

/**
 * La chaîne choisie, avec ce qui y passe en plus grand. Le fond qui se clique est à côté des textes et non autour : ils
 * se lisent un par un. [active] : les flèches agissent sur elle.
 */
@Composable
private fun LigneChoisie(
    ligne: LigneLue?,
    fiche: Fiche?,
    active: Boolean,
    choisir: () -> Unit,
    appuyer: () -> Unit,
) {
    val couleurs = LesCouleurs
    val encre = if (active) couleurs.surAccent else couleurs.texte
    val nom = ligne?.chaine?.titre() ?: "…"
    Box(Modifier.fillMaxWidth().height(HAUTEUR_CHOISIE)) {
        Box(
            Modifier
                .matchParentSize()
                .clip(Forme)
                .background(if (active) couleurs.accent else couleurs.choisi)
                .focusProperties { canFocus = false }
                .combinedClickable(onLongClick = appuyer, onClick = choisir)
                .semantics { contentDescription = nom }
                .testTag("chaine-choisi"),
        )
        if (ligne != null) {
            Row(
                modifier = Modifier.fillMaxSize().padding(start = DEBORD + 6.dp),
                horizontalArrangement = Arrangement.spacedBy(13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tuile(ligne.chaine.nom, ligne.logo, 56.dp)
                Column(Modifier.weight(1f)) { TextesChoisis(ligne, fiche, encre) }
                Options(encre, appuyer)
            }
        }
    }
}

/** Sans programme connu, le nom prend sa place. */
@Composable
private fun TextesChoisis(
    ligne: LigneLue,
    fiche: Fiche?,
    encre: Color,
) {
    val chaine = ligne.chaine
    val passe = fiche?.actuel?.programme ?: ligne.passe
    val nom = chaine.nomLisible()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val dessus = if (passe == null) chaine.numero?.toString() else chaine.numerote(nom)
        if (dessus != null) {
            Texte(dessus, Modifier.weight(1f, fill = false), taille = 14, lignes = 1, couleur = encre)
        }
        if (chaine.favorite) Dessin(Icone.FAVORI, encre, cote = 14.dp)
        if (ligne.ouverte) EnCours(encre)
    }
    Texte(
        passe?.titre ?: nom,
        Modifier.testTag("fiche-titre"),
        taille = 21,
        lignes = 1,
        couleur = encre,
        gras = true,
    )
    if (passe != null) {
        val place = Modifier.padding(top = 5.dp, bottom = 4.dp)
        Barre(passe.part(ligne.maintenant), place, 4.dp, encre, encre.copy(alpha = 0.25f))
    }
    val suite = suite(passe, fiche?.suivant)
    if (suite != null) Texte(suite, Modifier.testTag("fiche-suivant"), taille = 13, lignes = 1, couleur = encre)
}

@Composable
private fun suite(
    passe: Programme?,
    suivant: Programme?,
): String? {
    val fuseau = TimeZone.getDefault()
    return when {
        passe != null && suivant != null ->
            stringResource(R.string.jusqu_a_puis, repere(passe.fin, fuseau), suivant.titre)
        passe != null -> stringResource(R.string.jusqu_a, repere(passe.fin, fuseau))
        suivant != null -> stringResource(R.string.guide_ensuite, repere(suivant.debut, fuseau), suivant.titre)
        else -> null
    }
}

/** Part déjà passée, de 0 à 1. */
internal fun Programme.part(maintenant: Long): Float =
    ((maintenant - debut).toFloat() / maxOf(1, fin - debut)).coerceIn(0f, 1f)

/** Nom du groupe, seul. */
@Composable
private fun Rayon.nom(tous: List<Rayon>): String {
    val seule = tous.mapNotNull { it.liste?.id }.distinct().size == 1
    return when {
        liste == null -> stringResource(R.string.groupe_favoris)
        groupe == null -> if (seule) stringResource(R.string.groupe_toutes) else liste.nom
        groupe.isEmpty() -> stringResource(R.string.groupe_sans_nom)
        else -> groupe
    }
}

/** Avec son nombre de chaînes et son verrou : ce que dit le lecteur d'écran. */
@Composable
internal fun Rayon.titre(tous: List<Rayon>): String {
    val titre = stringResource(R.string.groupe_nombre, nom(tous), chaines)
    return if (verrouille) verrouille(titre, vu = false) else titre
}

/** [vu] : à l'écran, un cadenas devant, car « verrouillé » serait coupé après un nom long. Sinon, un mot à dire. */
@Composable
internal fun verrouille(
    titre: String,
    vu: Boolean,
): String = if (vu) "$CADENAS $titre" else stringResource(R.string.groupe_verrouille, titre)

/** « Chaîne verrouillée » si la base n'a pas donné son nom. Avec le bon code, le vrai nom est là. */
@Composable
internal fun Chaine.nomLisible(): String =
    if (verrouillee && nom.isEmpty()) stringResource(R.string.chaine_verrouillee) else nom

/** « 3 · Boréale », pour l'œil. */
@Composable
internal fun Chaine.numerote(nom: String = nomLisible()): String =
    numero?.let { stringResource(R.string.chaine_point, it, nom) } ?: nom

@Composable
internal fun Chaine.titre(): String {
    val lisible = nomLisible()
    val titre = numero?.let { stringResource(R.string.chaine_numero, it, lisible) } ?: lisible
    return if (favorite) stringResource(R.string.favori_marque, titre) else titre
}

/**
 * Colonne où le parent reçoit les flèches. [active] : elles agissent ici, et la ligne choisie est corail, comme dans la
 * liste des chaînes. [appuyer] : appui long, ou « ⋮ » ; nul s'il n'y a pas d'actions. [avecActions] : faux pour une
 * ligne qui n'en a pas. [contenu] reçoit l'encre, et si la ligne est choisie.
 */
@Composable
internal fun ColonneChoix(
    fenetre: Fenetre,
    active: Boolean,
    modifier: Modifier,
    nom: String,
    choisir: (Int) -> Unit,
    appuyer: ((Int) -> Unit)?,
    avecActions: (Int) -> Boolean = { true },
    contenu: @Composable RowScope.(rang: Int, encre: Color, choisie: Boolean) -> Unit,
) {
    val couleurs = LesCouleurs
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (rang in fenetre.visibles) {
            key(rang) {
                val choisie = rang == fenetre.choisie
                val agir = appuyer?.takeIf { avecActions(rang) }
                val (fond, encre) =
                    when {
                        !choisie -> Color.Transparent to couleurs.texteDoux
                        active -> couleurs.accent to couleurs.surAccent
                        else -> couleurs.choisi to couleurs.texte
                    }
                Row(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(Forme)
                            .background(fond)
                            .focusProperties { canFocus = false }
                            .combinedClickable(onLongClick = agir?.let { { it(rang) } }) { choisir(rang) }
                            .testTag(if (choisie) "$nom-choisi" else nom),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    contenu(rang, encre, choisie)
                    if (choisie && active && agir != null) Options(encre) { agir(rang) }
                }
            }
        }
        // Les lignes gardent la même hauteur quand la liste est courte.
        val vides = fenetre.lignes - fenetre.visibles.count()
        if (vides > 0) Spacer(Modifier.weight(vides.toFloat()))
    }
}

/** Pour une souris, ou une télécommande sans appui long. */
@Composable
private fun RowScope.Options(
    couleur: Color,
    ouvrir: () -> Unit,
) {
    val nom = stringResource(R.string.options)
    Box(
        Modifier
            .align(Alignment.CenterVertically)
            .focusProperties { canFocus = false }
            .clickable(onClick = ouvrir)
            .padding(horizontal = 16.dp)
            .semantics { contentDescription = nom }
            .testTag("ligne-options"),
    ) { Texte("⋮", taille = 22, couleur = couleur) }
}

/** Une ligne par cran de molette. */
internal fun Modifier.defilement(avancer: (Int) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val evenement = awaitPointerEvent()
                if (evenement.type != PointerEventType.Scroll) continue
                evenement.changes.forEach { it.consume() }
                val pointeur = evenement.changes.first()
                val crans = pointeur.scrollDelta.y
                if (crans != 0f) avancer(if (crans > 0) 1 else -1)
            }
        }
    }
