package app.zapea.tv.ecrans

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.zapea.coeur.lecture.Fenetre
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Liste
import app.zapea.tv.lecture.Regard
import app.zapea.tv.listes.Logos
import kotlinx.coroutines.delay

const val LIGNES_CHAINES = 9
private const val PAGE = 100
private const val PAGES_MAX = 5
private const val REPOS_LOGO_MS = 150L

/** Ligne de la première colonne : une liste entière ([groupe] nul), ou un de ses groupes. */
data class Rayon(
    val liste: Liste,
    val groupe: String?,
    val chaines: Int,
)

/** Ce qui suffit à retrouver sa place au retour d'un autre écran. */
data class Place(
    val liste: Long,
    val groupe: String?,
    val rang: Int,
)

@Stable
class EtatChaines(
    private val donnees: Donnees,
) {
    var rayons by mutableStateOf(emptyList<Rayon>())
        private set
    var gauche by mutableStateOf(Fenetre(0, LIGNES_CHAINES))
        private set
    var droite by mutableStateOf(Fenetre(0, LIGNES_CHAINES))
        private set

    /** Vrai quand les flèches agissent sur les chaînes, faux sur les groupes. */
    var dansChaines by mutableStateOf(false)
        private set
    private val pages = mutableStateMapOf<Int, List<Chaine>>()

    val rayon: Rayon? get() = rayons.getOrNull(gauche.choisie)
    val choisie: Chaine? get() = chaine(droite.choisie)
    val place: Place? get() = rayon?.let { Place(it.liste.id, it.groupe, droite.choisie) }

    fun chaine(rang: Int): Chaine? = pages[rang / PAGE]?.getOrNull(rang % PAGE)

    /** Relit les groupes et garde la chaîne choisie, même si la liste a changé. */
    suspend fun rafraichir(
        listes: List<Liste>,
        souvenir: Place?,
    ) {
        val avant = choisie
        val voulue = place ?: souvenir
        rayons =
            listes.filter { it.active }.flatMap { liste ->
                val groupes = donnees.groupes(liste.id)
                val toutes = Rayon(liste, null, groupes.sumOf { it.chaines })
                listOf(toutes) + groupes.map { Rayon(liste, it.nom, it.chaines) }
            }
        val index = rayons.indexOfFirst { it.liste.id == voulue?.liste && it.groupe == voulue.groupe }
        choisirRayon(maxOf(0, index))
        val suivie = avant?.let { donnees.actuelle(it) }
        val rang = if (suivie != null) donnees.rang(suivie, rayon?.groupe) else voulue?.rang ?: 0
        if (index >= 0) droite = droite.centrer(rang)
        dansChaines = dansChaines && droite.nombre > 0 || index >= 0 && droite.nombre > 0
        charger()
    }

    /** Se place sur la chaîne regardée. */
    suspend fun montrer(regard: Regard) {
        val index = rayons.indexOfFirst { it.liste.id == regard.chaine.liste && it.groupe == regard.groupe }
        if (index < 0) return
        choisirRayon(index)
        droite = droite.centrer(donnees.rang(regard.chaine, regard.groupe))
        dansChaines = true
        charger()
    }

    /** Lit les pages visibles, et oublie les plus lointaines. */
    suspend fun charger() {
        val rayon = rayon ?: return
        val voulues = (droite.visibles.first / PAGE)..(maxOf(droite.visibles.first, droite.visibles.last) / PAGE)
        for (page in voulues) {
            if (page in pages) continue
            val lues = donnees.chaines(rayon.liste.id, page * PAGE, PAGE, rayon.groupe)
            if (rayon != this.rayon) return
            pages[page] = lues
        }
        if (pages.size > PAGES_MAX) pages.keys.filter { it !in voulues }.forEach(pages::remove)
    }

    private fun choisirRayon(index: Int) {
        gauche = Fenetre(rayons.size, LIGNES_CHAINES).viser(index)
        droite = Fenetre(rayon?.chaines ?: 0, LIGNES_CHAINES)
        pages.clear()
    }

    /** Faux quand le bord est atteint. */
    fun deplacer(ecart: Int): Boolean {
        if (dansChaines) {
            val avant = droite
            droite = avant.deplacer(ecart)
            return droite != avant
        }
        val suivant = gauche.deplacer(ecart)
        if (suivant == gauche) return false
        val index = suivant.choisie
        choisirRayon(index)
        gauche = suivant
        return true
    }

    fun entrer(): Boolean {
        val possible = !dansChaines && droite.nombre > 0
        if (possible) dansChaines = true
        return possible
    }

    fun sortir(): Boolean = dansChaines.also { dansChaines = false }

    fun viserRayon(index: Int) {
        choisirRayon(index)
        dansChaines = false
    }

    fun viserChaine(rang: Int) {
        droite = droite.viser(rang)
        dansChaines = true
    }
}

/** Groupes à gauche, chaînes à droite. Un seul élément reçoit les flèches, et seul ce qui est visible existe. */
@Composable
fun GrilleChaines(
    etat: EtatChaines,
    logos: Logos,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
    regarder: (Regard) -> Unit,
) {
    LaunchedEffect(etat.rayon, etat.droite.premiere) { etat.charger() }
    val valider = { etat.choisie?.let { regarder(Regard(it, etat.rayon?.groupe)) } }
    val annonce = etat.annonce()
    Row(
        modifier =
            modifier
                .testTag("chaines")
                .semantics { contentDescription = annonce }
                .onKeyEvent { evenement ->
                    val touche = evenement.nativeKeyEvent
                    val appui = evenement.type == KeyEventType.KeyDown
                    when (touche.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            // Au relâchement : la même touche ne doit pas agir aussi dans l'écran suivant.
                            if (!appui && !etat.entrer()) valider()
                            true
                        }
                        else -> appui && (etat.traiter(touche.keyCode) || touche.repeatCount > 0)
                    }
                }.focusRequester(focus)
                .focusProperties { canFocus = true }
                .focusable()
                .defilement { etat.deplacer(it) },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Colonne(etat.gauche, !etat.dansChaines, Modifier.weight(1f), "groupe", { etat.viserRayon(it) }) { index ->
            etat.rayons.getOrNull(index)?.let { Etiquette(it.titre(etat.rayons), Modifier.fillMaxWidth()) }
        }
        val clic: (Int) -> Unit = {
            etat.viserChaine(it)
            valider()
        }
        Colonne(etat.droite, etat.dansChaines, Modifier.weight(2f), "chaine", clic) { rang ->
            val chaine = etat.chaine(rang)
            if (chaine == null) {
                Etiquette("…")
            } else {
                Logo(chaine, logos)
                Etiquette(chaine.titre(), Modifier.weight(1f))
            }
        }
    }
}

private fun EtatChaines.traiter(touche: Int): Boolean =
    when (touche) {
        KeyEvent.KEYCODE_DPAD_UP -> deplacer(-1)
        KeyEvent.KEYCODE_DPAD_DOWN -> deplacer(1)
        KeyEvent.KEYCODE_DPAD_RIGHT -> entrer()
        KeyEvent.KEYCODE_DPAD_LEFT -> sortir()
        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> deplacer(-LIGNES_CHAINES)
        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> deplacer(LIGNES_CHAINES)
        else -> false
    }

@Composable
private fun EtatChaines.annonce(): String {
    val rayon = rayon?.titre(rayons).orEmpty()
    val chaine = choisie?.takeIf { dansChaines } ?: return rayon
    return stringResource(R.string.chaine_annonce, chaine.titre(), rayon)
}

@Composable
internal fun Rayon.titre(tous: List<Rayon>): String {
    val seule = tous.all { it.liste.id == liste.id }
    val nom =
        when {
            groupe == null -> if (seule) stringResource(R.string.groupe_toutes) else liste.nom
            groupe.isEmpty() -> stringResource(R.string.groupe_sans_nom)
            else -> groupe
        }
    return stringResource(R.string.groupe_nombre, nom, chaines)
}

@Composable
internal fun Chaine.titre(): String = numero?.let { stringResource(R.string.chaine_numero, it, nom) } ?: nom

@Composable
private fun Colonne(
    fenetre: Fenetre,
    active: Boolean,
    modifier: Modifier,
    nom: String,
    choisir: (Int) -> Unit,
    contenu: @Composable RowScope.(Int) -> Unit,
) {
    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (rang in fenetre.visibles) {
            key(rang) {
                val choisie = rang == fenetre.choisie
                Row(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(Forme)
                            .background(if (choisie) FondChoisi else FondBouton)
                            .border(3.dp, if (choisie && active) Accent else Color.Transparent, Forme)
                            .focusProperties { canFocus = false }
                            .clickable { choisir(rang) }
                            .testTag(if (choisie) "$nom-choisi" else nom),
                    verticalAlignment = Alignment.CenterVertically,
                ) { contenu(rang) }
            }
        }
        // Les lignes gardent la même hauteur quand la liste est courte.
        val vides = fenetre.lignes - fenetre.visibles.count()
        if (vides > 0) Spacer(Modifier.weight(vides.toFloat()))
    }
}

@Composable
private fun Logo(
    chaine: Chaine,
    logos: Logos,
) {
    val image by produceState<Bitmap?>(null, chaine.id) {
        // Pendant un défilement rapide, rien n'est demandé.
        delay(REPOS_LOGO_MS)
        value = logos.charger(chaine)
    }
    Box(Modifier.padding(start = 8.dp).size(36.dp), contentAlignment = Alignment.Center) {
        val trouvee = image
        if (trouvee == null) {
            Etiquette(chaine.nom.take(1))
        } else {
            Image(trouvee.asImageBitmap(), contentDescription = null, modifier = Modifier.size(36.dp))
        }
    }
}

@Composable
private fun Etiquette(
    texte: String,
    modifier: Modifier = Modifier,
) {
    Text(
        texte,
        modifier = modifier.padding(horizontal = 8.dp),
        color = TexteClair,
        fontSize = 18.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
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
