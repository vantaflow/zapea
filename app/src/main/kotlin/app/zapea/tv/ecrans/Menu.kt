package app.zapea.tv.ecrans

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.zapea.tv.R
import app.zapea.tv.donnees.DonneesCatalogue

/** Écrans du menu, dans l'ordre. [nom] sert aux essais. */
enum class Principal(
    internal val nom: String,
    @param:StringRes internal val titre: Int,
    internal val icone: Icone,
) {
    ACCUEIL("ouvrir-accueil", R.string.accueil, Icone.ACCUEIL),
    CHAINES("ouvrir-chaines", R.string.chaines_titre, Icone.CHAINES),
    GUIDE("guide", R.string.guide_titre, Icone.GUIDE),
    FILMS("films", R.string.films, Icone.FILMS),
    SERIES("series", R.string.series, Icone.SERIES),
    RECHERCHE("chercher", R.string.recherche, Icone.RECHERCHE),
    REGLAGES("ouvrir-reglages", R.string.reglages, Icone.REGLAGES),
}

/** Le même écran, avec deux onglets. */
internal val FILMS_ET_SERIES = setOf(Principal.FILMS, Principal.SERIES)

/**
 * Où remettre la sélection en revenant sur l'accueil. En mémoire seulement : la clé d'un film M3U contient son nom, et
 * Android garde le reste hors de l'application.
 */
internal sealed interface Retrouver {
    /** Sur l'icône de l'écran quitté. */
    data class DansLeMenu(
        val ecran: Principal,
    ) : Retrouver

    /** Sur la carte de ce titre, commencé ou favori. */
    class UnFilm(
        val vise: Vise,
    ) : Retrouver

    /** Sur la carte dont on vient de fermer les actions. */
    data object LaChaine : Retrouver
}

/** Le même menu d'un écran à l'autre. */
@Stable
class EtatMenu(
    private val films: DonneesCatalogue,
) {
    private val demandeurs = Principal.entries.associateWith { FocusRequester() }
    private var avecFilms by mutableStateOf(true)

    /** Vrai quand la sélection y est. */
    var dedans by mutableStateOf(false)
        internal set

    /** La dernière touche est encore maintenue : parcourir une rangée jusqu'au bout ne doit pas mener ici. */
    internal var maintenue = false

    /** Films et séries ne partent que si l'on sait qu'il n'y en a pas. */
    suspend fun relire() {
        avecFilms = films.possibles()
    }

    internal fun ecrans(ici: Principal): List<Principal> =
        Principal.entries.filter { avecFilms || it !in FILMS_ET_SERIES || ici in FILMS_ET_SERIES }

    internal fun demandeur(ecran: Principal): FocusRequester = demandeurs.getValue(ecran)

    /** Icône absente : la sélection reste où elle est. */
    fun viser(ecran: Principal) = demandeur(ecran).demander()
}

/**
 * Écran principal et son menu. [versContenu] remet la sélection dans l'écran, là où elle était. L'écran garde libre la
 * place du menu avec [Mesures.bordsDePage] ; [fond] va d'un bord à l'autre.
 */
@Composable
internal fun AvecMenu(
    ici: Principal,
    services: Services,
    menu: EtatMenu,
    aller: (Principal) -> Unit,
    versContenu: () -> Unit,
    fond: Modifier = Modifier,
    contenu: @Composable BoxScope.() -> Unit,
) {
    val donnees = services.donnees
    val listes by donnees.changements.observer()
    val catalogues by donnees.films.changements.observer()
    Effet(listes, catalogues) { menu.relire() }
    // Déclaré après celui de l'écran : Retour sort d'abord du menu.
    BackHandler(enabled = menu.dedans, onBack = versContenu)
    DisposableEffect(menu) { onDispose { menu.dedans = false } }
    Box(
        Modifier
            .fillMaxSize()
            .then(fond)
            .onPreviewKeyEvent {
                menu.maintenue = it.nativeKeyEvent.repeatCount > 0
                false
            }.onKeyEvent {
                // Là où elle n'ouvre pas d'actions : dans le guide, « Gauche » remonte le temps, le menu serait loin.
                val touche = it.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_MENU
                if (touche && it.type == KeyEventType.KeyUp) menu.viser(ici)
                touche
            },
    ) {
        Box(Modifier.fillMaxSize().focusGroup(), content = contenu)
        if (menu.dedans) VoileDuMenu()
        Icones(ici, menu, aller, versContenu)
    }
}

/** Menu ouvert : plein sous ses noms, puis assez clair pour que l'écran se devine encore. */
@Composable
private fun VoileDuMenu() {
    val fond = LesCouleurs.fond
    Box(
        Modifier
            .fillMaxSize()
            .testTag("menu-voile")
            .calque()
            .drawWithCache {
                val arrets = arrayOf(0f to fond, 0.65f to fond, 1f to fond.copy(alpha = 0.6f))
                val voile = Brush.horizontalGradient(*arrets, startX = 0f, endX = 380.dp.toPx())
                onDrawBehind { drawRect(voile) }
            },
    )
}

@Composable
private fun Icones(
    ici: Principal,
    menu: EtatMenu,
    aller: (Principal) -> Unit,
    versContenu: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .testTag("menu")
                .width(LesMesures.menu)
                .fillMaxHeight()
                .onFocusChanged { menu.dedans = it.hasFocus }
                .focusProperties {
                    onEnter = {
                        when (requestedFocusDirection) {
                            FocusDirection.Left ->
                                if (menu.maintenue) cancelFocusChange() else menu.demandeur(ici).requestFocus()
                            // « Bas » depuis la dernière rangée ne doit pas sauter sur les réglages.
                            FocusDirection.Up, FocusDirection.Down, FocusDirection.Right -> cancelFocusChange()
                            else -> Unit
                        }
                    }
                }.focusGroup(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        for (ecran in menu.ecrans(ici)) {
            key(ecran) {
                IconeDuMenu(ecran, ecran == ici, menu, versContenu) {
                    if (ecran == ici) versContenu() else aller(ecran)
                }
            }
        }
    }
}

/** Menu ouvert, tous les noms paraissent ; sinon, celui que la souris survole. */
@Composable
private fun IconeDuMenu(
    ecran: Principal,
    ici: Boolean,
    menu: EtatMenu,
    versContenu: () -> Unit,
    ouvrir: () -> Unit,
) {
    val mesures = LesMesures
    val nom = stringResource(ecran.titre)
    val cote = mesures.rond + mesures.contour * 2
    var choisie by remember { mutableStateOf(false) }
    var survolee by remember { mutableStateOf(false) }
    Box(Modifier.size(cote).survol { survolee = it }) {
        BoutonRond(
            icone = ecran.icone,
            nom = nom,
            modifier =
                Modifier
                    .testTag(ecran.nom)
                    .focusRequester(menu.demandeur(ecran))
                    .onFocusChanged { choisie = it.isFocused }
                    .onKeyEvent { evenement ->
                        val sort = evenement.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                        if (sort && evenement.type == KeyEventType.KeyDown) versContenu()
                        sort
                    },
            actif = ici,
            action = ouvrir,
        )
        if (choisie || survolee) {
            // Par-dessus l'écran, sans rien déplacer.
            val place =
                Modifier
                    .align(Alignment.CenterStart)
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .offset(x = cote + 6.dp)
            Pastille(place, LesCouleurs.panneau) {
                // Le lecteur d'écran a déjà lu ce nom sur l'icône.
                val muet = Modifier.testTag("menu-nom").semantics { hideFromAccessibility() }
                Texte(nom, muet, taille = 16, lignes = 1, gras = true)
            }
        } else if (menu.dedans) {
            val place =
                Modifier
                    .align(Alignment.CenterStart)
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .offset(x = cote + 20.dp)
                    .clearAndSetSemantics { }
            Texte(nom, place, taille = 16, lignes = 1, couleur = LesCouleurs.texteDoux)
        }
    }
}

/** Souris au-dessus, sans clic. */
private fun Modifier.survol(changer: (Boolean) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val type = awaitPointerEvent().type
                if (type == PointerEventType.Enter) changer(true)
                if (type == PointerEventType.Exit) changer(false)
            }
        }
    }
