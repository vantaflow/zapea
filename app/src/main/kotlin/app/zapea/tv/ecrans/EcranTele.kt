package app.zapea.tv.ecrans

import android.view.KeyEvent
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Numero
import app.zapea.coeur.listes.Genre
import app.zapea.tv.R
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.Vision
import app.zapea.tv.lecture.Zappeur
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val BANDEAU_MS = 5_000L
private const val SAISIE_MS = 2_000L
private const val AVIS_MS = 3_000L
private val VALIDER =
    setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

private enum class Mode { LISTE, VIDEO, COMMANDES, PAVE, CHOIX, SON_ET_IMAGE, ACTIONS, CODE }

/** Là, les chiffres ne sont pas un numéro de chaîne. */
private val SANS_NUMERO = setOf(Mode.ACTIONS, Mode.CODE)

private val GardePlace =
    listSaver<Place?, Any?>(
        save = { place -> place?.let { listOf(it.liste, it.groupe, it.rang) }.orEmpty() },
        restore = { if (it.isEmpty()) null else Place(it[0] as Long, it[1] as String?, it[2] as Int) },
    )

/** Accueil : la liste des chaînes, posée sur la vidéo. La surface vidéo reste la même d'un mode à l'autre. */
@Composable
fun EcranTele(
    services: Services,
    reprendre: Boolean,
    repris: () -> Unit,
    ouvrir: (Route) -> Unit,
) {
    val contexte = LocalContext.current
    val portee = rememberCoroutineScope()
    val surface = remember { SurfaceView(contexte) }
    val zappeur =
        remember {
            val lecteur = services.lecteur(contexte)
            val enLigne = services.enLigne
            Zappeur(services.donnees, lecteur, surface, portee, enLigne, services.compte, services.rythme)
        }
    val chaines = remember { EtatChaines(services.donnees) }
    var souvenir by rememberSaveable(stateSaver = GardePlace) { mutableStateOf(null) }
    var mode by remember { mutableStateOf(Mode.LISTE) }
    var numero by remember { mutableStateOf<Numero?>(null) }
    var avis by remember { mutableStateOf<Int?>(null) }
    var doublons by remember { mutableStateOf(emptyList<Regard>()) }
    var gestes by remember { mutableIntStateOf(0) }
    var pret by remember { mutableStateOf(false) }
    val vision by zappeur.etat.collectAsState()
    val listes = listes(services)
    val sousTitres by zappeur.sousTitres.collectAsState()
    val enLigne by services.enLigne.collectAsState()
    val marquages by services.donnees.marquages.collectAsState()
    val enPanne = vision?.etat is EtatLecture.Echec
    var cible by remember { mutableStateOf<Cible?>(null) }
    var avantActions by remember { mutableStateOf(Mode.LISTE) }
    // Appui long encore maintenu : il a ouvert les actions, il ne doit pas en choisir une.
    var avaler by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { zappeur.fermer() } }
    CouperEnArrierePlan(zappeur) { mode == Mode.LISTE || (mode == Mode.ACTIONS && avantActions == Mode.LISTE) }
    EnArrierePlan {
        // Une saisie de code ne reste pas ouverte sans surveillance.
        if (mode == Mode.CODE) mode = Mode.VIDEO
        if (mode == Mode.ACTIONS) mode = avantActions
    }
    LaunchedEffect(listes, marquages) {
        if (listes == null) return@LaunchedEffect
        chaines.rafraichir(listes, souvenir)
        if (!pret && reprendre && zappeur.reprendre()) mode = Mode.VIDEO
        repris()
        pret = true
    }
    LaunchedEffect(chaines.place) { chaines.place?.let { souvenir = it } }

    val regarder: (Regard) -> Unit = { regard ->
        val courante = vision
        val dejaLa = courante?.regard?.chaine?.id == regard.chaine.id && courante.etat !is EtatLecture.Echec
        if (!dejaLa) zappeur.regarder(regard.chaine, regard.groupe, regard.favoris)
        mode = Mode.VIDEO
    }
    val montrerListe: () -> Unit = {
        portee.launch {
            vision?.let { chaines.montrer(it.regard) }
            mode = Mode.LISTE
        }
    }
    val chercher: () -> Unit = {
        val voulu = numero?.valeur
        numero = null
        if (voulu != null) {
            portee.launch {
                val trouves = zappeur.parNumero(voulu)
                avis = voulu.takeIf { trouves.isEmpty() }
                doublons = trouves
                when {
                    trouves.size > 1 -> mode = Mode.CHOIX
                    trouves.size == 1 -> regarder(trouves.single())
                    mode == Mode.PAVE -> mode = Mode.VIDEO
                }
            }
        }
    }
    val agir: (Cible, Boolean) -> Unit = { visee, clavier ->
        cible = visee
        avantActions = mode
        avaler = clavier
        mode = Mode.ACTIONS
    }
    val actionFinie: (Genre?) -> Unit = { change ->
        portee.launch {
            mode = avantActions
            val regardee = vision?.regard?.chaine
            val suite = if (change == null || regardee == null) null else services.donnees.actuelle(regardee)
            when {
                change == null || regardee == null -> Unit
                suite == null -> {
                    zappeur.fermer()
                    mode = Mode.LISTE
                }
                change == Genre.VERROU -> if (suite.verrouillee) zappeur.verifier() else zappeur.reessayer()
            }
        }
    }
    // Chiffres d'une télécommande : validés seuls après un instant.
    LaunchedEffect(numero, mode) {
        if (numero == null || mode == Mode.PAVE) return@LaunchedEffect
        delay(SAISIE_MS)
        chercher()
    }
    LaunchedEffect(enPanne) { if (enPanne && mode == Mode.SON_ET_IMAGE) mode = Mode.VIDEO }
    LaunchedEffect(avis) {
        delay(AVIS_MS)
        avis = null
    }
    BackHandler(enabled = mode != Mode.LISTE) {
        numero = null
        when {
            mode == Mode.VIDEO -> montrerListe()
            mode == Mode.ACTIONS -> mode = avantActions
            else -> mode = if (vision == null) Mode.LISTE else Mode.VIDEO
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { evenement ->
                gestes++
                val touche = evenement.nativeKeyEvent.keyCode
                val appui = evenement.type == KeyEventType.KeyDown
                val chiffre = chiffre(touche).takeIf { mode !in SANS_NUMERO }
                val validee = numero != null && mode != Mode.PAVE && touche in VALIDER
                if (chiffre != null && appui) numero = (numero ?: Numero()).ajouter(chiffre)
                if (validee && !appui) chercher()
                val avalee = avaler && touche in VALIDER
                if (avalee && !appui) avaler = false
                chiffre != null || validee || avalee
            },
        contentAlignment = Alignment.Center,
    ) {
        val image = vision?.etat as? EtatLecture.Image
        val format = vision?.format ?: FormatImage.AJUSTE
        AndroidView(factory = { surface }, modifier = Modifier.dansLeCadre(format, image?.ratio ?: 0f))
        if (image == null) Voile(vision) else SousTitres(sousTitres, image.ratio)
        // Pas d'économiseur d'écran par-dessus une vidéo ; il peut revenir sur la liste ou un message d'arrêt.
        if (mode != Mode.LISTE && !enPanne) Box(Modifier.keepScreenOn())
        if (pret) {
            val commandes =
                Commandes(
                    zapper = zappeur::zapper,
                    derniereVue = zappeur::derniereVue,
                    numero = { mode = Mode.PAVE },
                    sonEtImage = { mode = Mode.SON_ET_IMAGE },
                    options = { vision?.let { agir(Cible.UneChaine(it.regard.chaine), false) } },
                    liste = montrerListe,
                )
            when (mode) {
                Mode.LISTE ->
                    Liste(chaines, services, listes.orEmpty().isNotEmpty(), enLigne, agir, regarder, ouvrir)
                Mode.ACTIONS -> cible?.let { PanneauActions(it, services, actionFinie) }
                Mode.CODE ->
                    Box(Modifier.background(FondVoile).padding(24.dp)) {
                        DemanderCode(services.parental, { mode = Mode.VIDEO }) {
                            zappeur.autoriser(it)
                            mode = Mode.VIDEO
                        }
                    }
                Mode.VIDEO ->
                    if (enPanne) {
                        EcranPanne(commandes, zappeur::reessayer)
                    } else {
                        PleinEcran(vision, commandes) {
                            mode = if (vision?.etat == EtatLecture.Verrou) Mode.CODE else Mode.COMMANDES
                        }
                    }
                Mode.SON_ET_IMAGE -> vision?.let { SonEtImage(it, zappeur::choisir, zappeur::changerFormat) }
                Mode.COMMANDES -> BandeauCommandes(vision, commandes, gestes) { mode = Mode.VIDEO }
                Mode.PAVE -> {
                    val selection = rememberSelection("chiffre-1")
                    Pave(numero ?: Numero(), selection, { numero = it }, chercher)
                }
                Mode.CHOIX -> {
                    val selection = rememberSelection("choix-0")
                    val premier = doublons.firstOrNull()?.chaine?.numero ?: 0
                    Choix(premier, doublons, listes.orEmpty(), selection, regarder)
                }
            }
        }
        val tape = numero
        if (tape != null && mode != Mode.PAVE) Avis(tape.chiffres, "numero-tape")
        avis?.let { Avis(stringResource(R.string.numero_absent, it), "avis") }
    }
}

@Composable
private fun BoxScope.Avis(
    texte: String,
    nom: String,
) {
    Texte(
        texte,
        Modifier
            .align(Alignment.TopEnd)
            .padding(horizontal = 48.dp, vertical = 27.dp)
            .background(FondVoile)
            .padding(16.dp)
            .testTag(nom),
        taille = 28,
    )
}

/** Cache l'image de la chaîne précédente jusqu'à l'arrivée de la nouvelle. */
@Composable
private fun Voile(vision: Vision?) {
    Box(Modifier.fillMaxSize().background(Fond), contentAlignment = Alignment.Center) {
        if (vision != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Texte(vision.regard.chaine.titre(), taille = 32)
                val annonce = Modifier.testTag("message-lecture").semantics { liveRegion = LiveRegionMode.Polite }
                Texte(messageLecture(vision.etat), annonce, taille = 22)
            }
        }
    }
}

@Composable
private fun Liste(
    chaines: EtatChaines,
    services: Services,
    avecListes: Boolean,
    enLigne: Boolean,
    agir: (Cible, Boolean) -> Unit,
    regarder: (Regard) -> Unit,
    ouvrir: (Route) -> Unit,
) {
    val vide = chaines.rayons.isEmpty()
    val focus = remember { FocusRequester() }
    val selection = rememberSelection(if (avecListes) "vos-listes" else "ajouter")
    Column(
        modifier = Modifier.fillMaxSize().background(FondVoile).padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Texte(stringResource(R.string.chaines_titre), taille = 26)
            Bouton(stringResource(R.string.vos_listes), selection.de("vos-listes")) { ouvrir(Route(Ecran.LISTES)) }
            if (!enLigne) Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
        }
        if (vide) {
            Texte(stringResource(R.string.aucune_chaine), Modifier.testTag("aucune-chaine"), taille = 22)
            Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter")) { ouvrir(Route(Ecran.AJOUTER)) }
        } else {
            LaunchedEffect(Unit) {
                withFrameNanos { }
                focus.requestFocus()
            }
            GrilleChaines(chaines, services.logos, focus, Modifier.weight(1f).fillMaxWidth(), agir, regarder)
        }
    }
}

/** Les flèches zappent ; le bandeau d'information s'efface seul et ne les prend pas. */
@Composable
private fun BoxScope.PleinEcran(
    vision: Vision?,
    commandes: Commandes,
    montrerCommandes: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val selection = rememberSelection("suivante")
    var informer by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(vision?.regard) {
        informer = true
        delay(BANDEAU_MS)
        informer = false
    }
    Box(
        Modifier
            .fillMaxSize()
            .testTag("video")
            .onKeyEvent { evenement ->
                val touche = evenement.nativeKeyEvent.keyCode
                val appui = evenement.type == KeyEventType.KeyDown
                if (touche in VALIDER) {
                    if (!appui) montrerCommandes()
                    true
                } else {
                    val action = commandes.pour(touche)
                    if (appui) action?.invoke()
                    action != null
                }
            }.focusRequester(focus)
            .focusProperties { canFocus = true }
            .focusable()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = montrerCommandes)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent().type == PointerEventType.Move) montrerCommandes()
                }
            },
    )
    if (informer && vision != null) {
        Bandeau(vision.regard.chaine.titre(), selection, null, Modifier.align(Alignment.BottomCenter))
    }
}

private fun Commandes.pour(touche: Int): (() -> Unit)? =
    when (touche) {
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_LAST_CHANNEL -> derniereVue
        KeyEvent.KEYCODE_DPAD_LEFT -> liste
        else -> zapping(touche)
    }

internal fun Commandes.zapping(touche: Int): (() -> Unit)? =
    when (touche) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> ({ zapper(true) })
        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> ({ zapper(false) })
        else -> null
    }

@Composable
private fun BoxScope.BandeauCommandes(
    vision: Vision?,
    commandes: Commandes,
    gestes: Int,
    cacher: () -> Unit,
) {
    val selection = rememberSelection("suivante")
    var souris by remember { mutableIntStateOf(0) }
    LaunchedEffect(gestes, souris) {
        delay(BANDEAU_MS)
        cacher()
    }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) if (awaitPointerEvent().type == PointerEventType.Move) souris++ }
        },
    )
    val titre = vision?.let { it.regard.chaine.titre() }.orEmpty()
    Bandeau(titre, selection, commandes, Modifier.align(Alignment.BottomCenter))
}

/** Derrière une autre application, ni image, ni son, ni connexion occupée chez le fournisseur. */
@Composable
private fun CouperEnArrierePlan(
    zappeur: Zappeur,
    enListe: () -> Boolean,
) {
    val activite = LocalActivity.current as? LifecycleOwner ?: return
    DisposableEffect(activite) {
        var coupe = false
        val suivi =
            LifecycleEventObserver { _, evenement ->
                if (evenement == Lifecycle.Event.ON_STOP) {
                    coupe = true
                    zappeur.suspendre()
                    if (enListe()) zappeur.fermer()
                } else if (evenement == Lifecycle.Event.ON_START && coupe) {
                    coupe = false
                    zappeur.continuer()
                }
            }
        activite.lifecycle.addObserver(suivi)
        onDispose { activite.lifecycle.removeObserver(suivi) }
    }
}
