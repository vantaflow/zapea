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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Numero
import app.zapea.coeur.lecture.saut
import app.zapea.coeur.listes.Genre
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.Vision
import app.zapea.tv.lecture.Zappeur
import app.zapea.tv.listes.Occupation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val BANDEAU_MS = 5_000L
private const val SAISIE_MS = 2_000L
private const val AVIS_MS = 3_000L
private val CHANGER_DE_CHAINE = setOf(KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN)
private val LECTURE_PAUSE =
    setOf(
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PAUSE,
        KeyEvent.KEYCODE_SPACE,
    )
private val VALIDER =
    setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

private enum class Mode { LISTE, VIDEO, COMMANDES, PAVE, CHOIX, SON_ET_IMAGE, ACTIONS, CODE, GUIDE, RECHERCHE }

/** Là, les chiffres ne sont pas un numéro de chaîne. */
private val SANS_NUMERO = setOf(Mode.ACTIONS, Mode.CODE, Mode.RECHERCHE)
private val PAR_DESSUS = setOf(Mode.GUIDE, Mode.RECHERCHE)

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
    val portee = rememberPortee()
    val surface = remember { SurfaceView(contexte) }
    val zappeur =
        remember {
            val lecteur = services.lecteur(contexte)
            val enLigne = services.enLigne
            Zappeur(
                donnees = services.donnees,
                lecteur = lecteur,
                surface = surface,
                portee = portee,
                enLigne = enLigne,
                compte = services.compte,
                rythme = services.rythme,
                horloge = services.horloge,
            )
        }
    val chaines = remember { EtatChaines(services.donnees) }
    var souvenir by rememberSaveable(stateSaver = GardePlace) { mutableStateOf(null) }
    var mode by remember { mutableStateOf(Mode.LISTE) }
    var numero by remember { mutableStateOf<Numero?>(null) }
    var avis by remember { mutableStateOf<Int?>(null) }
    var doublons by remember { mutableStateOf(emptyList<Regard>()) }
    var gestes by remember { mutableIntStateOf(0) }
    var pret by remember { mutableStateOf(false) }

    // Gardé par Android : s'il ferme l'application derrière une autre, la vidéo reprend au retour.
    var surVideo by rememberSaveable { mutableStateOf(false) }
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
    var avantEcran by remember { mutableStateOf(Mode.LISTE) }
    // Bouton du haut par lequel on est sorti de la liste : la sélection y revient.
    var sortie by rememberSaveable { mutableStateOf<String?>(null) }
    var guideQuitte by rememberSaveable { mutableStateOf(false) }
    var departGuide by remember { mutableStateOf<Pair<Etendue, Chaine?>?>(null) }

    DisposableEffect(Unit) { onDispose { zappeur.fermer() } }
    val occupe: (Boolean) -> Unit = { devant ->
        services.guides.lecture(if (devant) occupation(vision?.etat) else Occupation.LIBRE)
    }
    CouperEnArrierePlan(zappeur, occupe) {
        val derriere = if (mode == Mode.ACTIONS) avantActions else mode
        derriere == Mode.LISTE || (derriere in PAR_DESSUS && avantEcran == Mode.LISTE)
    }
    // Le guide se charge en laissant la place à la vidéo.
    Effet(vision?.etat) { services.guides.lecture(occupation(vision?.etat)) }
    DisposableEffect(Unit) { onDispose { services.guides.lecture(Occupation.LIBRE) } }
    EnArrierePlan {
        // Une saisie de code ne reste pas ouverte sans surveillance.
        avaler = false
        if (mode == Mode.CODE) mode = Mode.VIDEO
        if (mode == Mode.ACTIONS) mode = avantActions
    }
    Effet(listes, marquages) {
        if (listes == null) return@Effet
        chaines.rafraichir(listes, souvenir)
        if (!pret && (reprendre || surVideo) && zappeur.reprendre()) mode = Mode.VIDEO
        repris()
        pret = true
    }
    Effet(pret, mode, vision == null) { if (pret) surVideo = vision != null && mode != Mode.LISTE }
    Effet(chaines.place) { chaines.place?.let { souvenir = it } }

    val regarder: (Regard) -> Unit = { regard ->
        sortie = null
        val courante = vision
        val meme = regard.enVue().memeChaine(courante?.regard?.enVue())
        val dejaLa = meme && courante?.etat !is EtatLecture.Echec
        val rouvrir = !dejaLa || regard.revue != null || courante?.regard?.revue != null
        if (rouvrir) zappeur.regarder(regard) else zappeur.situer(regard)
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
                // Un verrou posé ailleurs ne touche pas à ce qui se regarde.
                change == Genre.VERROU && suite.verrouillee != regardee.verrouillee ->
                    if (suite.verrouillee) zappeur.verifier() else zappeur.relancer()
                else -> zappeur.rafraichir()
            }
        }
    }
    val ouvrirGuide: () -> Unit = {
        val regard = vision?.regard
        val rayon = chaines.rayon
        departGuide =
            if (mode != Mode.LISTE && regard != null) {
                Etendue(regard.chaine.liste.takeIf { !regard.favoris }, regard.groupe) to regard.chaine
            } else {
                Etendue(rayon?.liste?.id, rayon?.groupe) to chaines.choisie
            }
        avantEcran = if (mode == Mode.LISTE) Mode.LISTE else Mode.VIDEO
        mode = Mode.GUIDE
    }
    // « Vos guides » remplace cet écran : au retour, c'est le guide qui est attendu, pas la liste.
    val versGuides: (Route) -> Unit = {
        guideQuitte = true
        ouvrir(it)
    }
    Effet(pret) {
        if (pret && guideQuitte) {
            guideQuitte = false
            ouvrirGuide()
        }
    }
    val ouvrirRecherche: () -> Unit = {
        avantEcran = if (mode == Mode.LISTE) Mode.LISTE else Mode.VIDEO
        mode = Mode.RECHERCHE
    }
    // Chiffres d'une télécommande : validés seuls après un instant.
    Effet(numero, mode) {
        if (numero == null || mode == Mode.PAVE) return@Effet
        delay(SAISIE_MS)
        chercher()
    }
    Effet(enPanne) { if (enPanne && mode == Mode.SON_ET_IMAGE) mode = Mode.VIDEO }
    Effet(avis) {
        // Sans avis, rien à attendre : cette attente effacerait celui qui arrive au même instant.
        if (avis == null) return@Effet
        delay(AVIS_MS)
        avis = null
    }
    val fermer: () -> Unit = {
        numero = null
        when {
            mode == Mode.VIDEO -> montrerListe()
            mode == Mode.ACTIONS -> mode = avantActions
            mode in PAR_DESSUS -> mode = avantEcran
            else -> mode = if (vision == null) Mode.LISTE else Mode.VIDEO
        }
    }
    BackHandler(enabled = mode != Mode.LISTE, onBack = fermer)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { evenement ->
                gestes++
                val touche = evenement.nativeKeyEvent.keyCode
                val appui = evenement.type == KeyEventType.KeyDown
                val chiffre = chiffre(touche).takeIf { mode !in SANS_NUMERO }
                val premierAppui = appui && evenement.nativeKeyEvent.repeatCount == 0
                val guide = touche == KeyEvent.KEYCODE_GUIDE && mode !in SANS_NUMERO
                if (guide && premierAppui && mode != Mode.GUIDE) ouvrirGuide()
                val validee = numero != null && mode != Mode.PAVE && touche in VALIDER
                if (chiffre != null && premierAppui) numero = (numero ?: Numero()).ajouter(chiffre)
                if (validee && !appui) chercher()
                val avalee = avaler && touche in VALIDER
                if (avalee && !appui) avaler = false
                val chercher = touche == KeyEvent.KEYCODE_SEARCH && mode !in SANS_NUMERO
                if (chercher && premierAppui) ouvrirRecherche()
                chiffre != null || validee || avalee || guide || chercher
            },
        contentAlignment = Alignment.Center,
    ) {
        val image = vision?.etat as? EtatLecture.Image
        val format = vision?.format ?: FormatImage.AJUSTE
        AndroidView(factory = { surface }, modifier = Modifier.dansLeCadre(format, image?.ratio ?: 0f))
        // Une radio n'a pas d'image : sans voile, celle de la chaîne précédente resterait figée derrière.
        if (image == null || image.ratio == 0f) Voile(vision) else SousTitres(sousTitres, image.ratio)
        // Pas d'économiseur d'écran par-dessus une vidéo ; il peut revenir sur la liste ou un message d'arrêt.
        val surImage = mode != Mode.LISTE && (mode !in PAR_DESSUS || image != null) && vision?.enPause != true
        if (surImage && !enPanne) Box(Modifier.keepScreenOn())
        val fiche = rememberFiche(vision?.regard?.enVue() to vision?.etat, services) { zappeur.fiche(it) }
        val enRevue = vision?.regard?.revue != null
        val revoir = remember(zappeur) { CommandesRevue(zappeur) }
        if (pret) {
            val commandes =
                Commandes(
                    zapper = zappeur::zapper,
                    derniereVue = zappeur::derniereVue,
                    numero = { mode = Mode.PAVE },
                    sonEtImage = { mode = Mode.SON_ET_IMAGE },
                    options = { vision?.let { agir(Cible.UneChaine(it.regard.chaine), false) } },
                    guide = ouvrirGuide,
                    recherche = ouvrirRecherche,
                    liste = montrerListe,
                )
            when (mode) {
                Mode.LISTE ->
                    Liste(
                        chaines = chaines,
                        services = services,
                        avecListes = listes.orEmpty().isNotEmpty(),
                        sortie = sortie,
                        sortir = { sortie = it },
                        enLigne = enLigne,
                        guide = ouvrirGuide,
                        chercher = ouvrirRecherche,
                        agir = agir,
                        regarder = regarder,
                        ouvrir = ouvrir,
                    )
                Mode.GUIDE ->
                    departGuide?.let { (etendue, chaine) ->
                        EcranGuide(services, etendue, chaine, enLigne, regarder, versGuides, fermer)
                    }
                Mode.RECHERCHE -> EcranRecherche(services, enLigne, regarder, fermer)
                Mode.ACTIONS ->
                    cible?.let {
                        val voir: () -> Unit = {
                            mode = avantActions
                            ouvrirGuide()
                        }
                        PanneauActions(it, services, voir, actionFinie)
                    }
                Mode.CODE ->
                    Box(Modifier.background(FondVoile).padding(24.dp)) {
                        DemanderCode(services.parental, { mode = Mode.VIDEO }) {
                            zappeur.autoriser(it)
                            mode = Mode.VIDEO
                        }
                    }
                Mode.VIDEO ->
                    if (enPanne) {
                        EcranPanne(commandes, zappeur::reessayer, zappeur::direct.takeIf { enRevue })
                    } else {
                        PleinEcran(vision, fiche, commandes, revoir) {
                            mode = if (vision?.etat == EtatLecture.Verrou) Mode.CODE else Mode.COMMANDES
                        }
                    }
                Mode.SON_ET_IMAGE -> vision?.let { SonEtImage(it, zappeur::choisir, zappeur::changerFormat, fermer) }
                Mode.COMMANDES -> BandeauCommandes(vision, fiche, commandes, revoir, gestes) { mode = Mode.VIDEO }
                Mode.PAVE -> {
                    val selection = rememberSelection("chiffre-1")
                    Pave(numero ?: Numero(), selection, { numero = it }, fermer, chercher)
                }
                Mode.CHOIX -> {
                    val selection = rememberSelection("choix-0")
                    val premier = doublons.firstOrNull()?.chaine?.numero ?: 0
                    Choix(premier, doublons, listes.orEmpty(), selection, fermer, regarder)
                }
            }
        }
        val tape = numero
        if (tape != null && mode != Mode.PAVE) Avis(tape.chiffres, "numero-tape")
        avis?.let { Avis(stringResource(R.string.numero_absent, it), "avis") }
    }
}

private fun occupation(etat: EtatLecture?): Occupation =
    when (etat) {
        EtatLecture.Chargement -> Occupation.OUVERTURE
        is EtatLecture.Image -> Occupation.IMAGE
        // Des coupures répétées viennent peut-être du guide, si le compte n'admet qu'une connexion.
        is EtatLecture.Essai -> if (etat.refus || etat.numero > 1) Occupation.REFUSEE else Occupation.OUVERTURE
        else -> Occupation.LIBRE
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
    Box(Modifier.fillMaxSize().background(Fond).testTag("voile"), contentAlignment = Alignment.Center) {
        if (vision != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Texte(vision.regard.chaine.titre(), taille = 32)
                val annonce = Modifier.testTag("message-lecture").semantics { liveRegion = LiveRegionMode.Polite }
                if (vision.etat !is EtatLecture.Image) Texte(messageLecture(vision.etat), annonce, taille = 22)
            }
        }
    }
}

@Composable
private fun Liste(
    chaines: EtatChaines,
    services: Services,
    avecListes: Boolean,
    sortie: String?,
    sortir: (String?) -> Unit,
    enLigne: Boolean,
    guide: () -> Unit,
    chercher: () -> Unit,
    agir: (Cible, Boolean) -> Unit,
    regarder: (Regard) -> Unit,
    ouvrir: (Route) -> Unit,
) {
    val vide = chaines.rayons.isEmpty()
    val focus = remember { FocusRequester() }
    val selection = rememberSelection(if (avecListes) "ouvrir-reglages" else "ajouter")
    Column(
        modifier = Modifier.fillMaxSize().background(FondVoile).padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Boutons {
            Texte(stringResource(R.string.chaines_titre), taille = 26)
            Bouton(stringResource(R.string.reglages), selection.de("ouvrir-reglages")) {
                sortir("ouvrir-reglages")
                ouvrir(Route(Ecran.REGLAGES))
            }
            Bouton(stringResource(R.string.guide_titre), selection.de("guide")) {
                sortir("guide")
                guide()
            }
            Bouton(stringResource(R.string.recherche), selection.de("chercher")) {
                sortir("chercher")
                chercher()
            }
            Bouton(stringResource(R.string.films_et_series), selection.de("films")) {
                sortir("films")
                ouvrir(Route(Ecran.FILMS))
            }
            if (!enLigne) Texte(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
        }
        if (vide) {
            Texte(stringResource(R.string.aucune_chaine), Modifier.testTag("aucune-chaine"), taille = 22)
            Bouton(stringResource(R.string.ajouter_liste), selection.de("ajouter")) { ouvrir(Route(Ecran.AJOUTER)) }
        } else {
            Effet(Unit) {
                withFrameNanos { }
                if (sortie == null) focus.requestFocus() else selection.viser(sortie)
                sortir(null)
            }
            val chaine = chaines.choisie?.takeIf { chaines.dansChaines }
            val fiche =
                rememberFiche(chaine?.id, services) { instant ->
                    chaine?.let { services.programmes.fiche(it.id, instant) }
                }
            // À côté sur une télé, dessous sur un petit écran.
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth >= 720.dp) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        GrilleChaines(chaines, services.logos, focus, Modifier.weight(3f), agir, regarder)
                        if (chaine != null) FicheProgramme(fiche, chaine.verrouillee, Modifier.weight(1f), lignes = 10)
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        GrilleChaines(chaines, services.logos, focus, Modifier.weight(1f), agir, regarder)
                        if (chaine != null) FicheProgramme(fiche, chaine.verrouillee, lignes = 2)
                    }
                }
            }
        }
    }
}

/** Les flèches zappent ; le bandeau d'information s'efface seul et ne les prend pas. */
@Composable
private fun BoxScope.PleinEcran(
    vision: Vision?,
    fiche: Fiche?,
    commandes: Commandes,
    revoir: CommandesRevue,
    montrerCommandes: () -> Unit,
) {
    val nom = stringResource(R.string.video_nom)
    val focus = remember { FocusRequester() }
    val selection = rememberSelection("suivante")
    var informer by remember { mutableStateOf(true) }
    Effet(Unit) { focus.requestFocus() }
    val revue = vision?.regard?.revue
    // Chaque appui pendant une relecture remontre l'heure.
    var appuis by remember { mutableIntStateOf(0) }
    Effet(vision?.regard, appuis) {
        informer = true
        delay(BANDEAU_MS)
        informer = false
    }
    Box(
        Modifier
            .fillMaxSize()
            .testTag("video")
            .semantics { contentDescription = nom }
            .onKeyEvent { evenement ->
                val touche = evenement.nativeKeyEvent.keyCode
                val appui = evenement.type == KeyEventType.KeyDown
                // Une relecture qui se rouvre reste une relecture : gauche et droite n'y changent jamais de chaîne.
                val etat = vision?.etat
                val enRelecture = revue != null && etat !is EtatLecture.Echec && etat != EtatLecture.Verrou
                if (enRelecture && touche !in CHANGER_DE_CHAINE) {
                    if (appui) appuis++
                    revoir.traiter(touche, appui, evenement.nativeKeyEvent.repeatCount, montrerCommandes)
                } else if (touche in VALIDER) {
                    if (!appui) montrerCommandes()
                    true
                } else {
                    val action = commandes.pour(touche)
                    // Maintenue, seule une touche de zapping se répète.
                    val repetee = evenement.nativeKeyEvent.repeatCount > 0 && commandes.zapping(touche) == null
                    if (appui && !repetee) action?.invoke()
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
    if (revue != null && (informer || vision.enPause)) {
        BandeauRevue(vision, revue, revoir, commandes, null, Modifier.align(Alignment.BottomCenter))
    } else if (informer && vision != null) {
        val chaine = vision.regard.chaine
        Bandeau(
            chaine.titre(),
            fiche,
            chaine.verrouillee,
            selection,
            null,
            Modifier.align(Alignment.BottomCenter),
        )
    }
}

/** Bandeau fermé : OK met en pause, gauche et droite reculent et avancent, haut et bas ouvrent le bandeau. */
private fun CommandesRevue.traiter(
    touche: Int,
    appui: Boolean,
    repetitions: Int,
    ouvrir: () -> Unit,
): Boolean {
    val ecart =
        when (touche) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> -saut(repetitions)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> saut(repetitions)
            else -> 0
        }
    val basculer = touche in VALIDER || touche in LECTURE_PAUSE
    val bandeau = touche == KeyEvent.KEYCODE_DPAD_UP || touche == KeyEvent.KEYCODE_DPAD_DOWN
    when {
        ecart != 0L -> if (appui) sauter(ecart)
        basculer -> if (!appui) pause()
        // Au relâchement : la même touche ne doit pas agir aussi dans le bandeau.
        bandeau -> if (!appui) ouvrir()
    }
    return ecart != 0L || basculer || bandeau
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
    fiche: Fiche?,
    commandes: Commandes,
    revoir: CommandesRevue,
    gestes: Int,
    cacher: () -> Unit,
) {
    val revue = vision?.regard?.revue
    val selection = rememberSelection(if (revue != null) "revue-pause" else "suivante")
    var souris by remember { mutableIntStateOf(0) }
    Effet(gestes, souris) {
        delay(BANDEAU_MS)
        cacher()
    }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) if (awaitPointerEvent().type == PointerEventType.Move) souris++ }
        },
    )
    val chaine = vision?.regard?.chaine
    val place = Modifier.align(Alignment.BottomCenter)
    if (revue != null) {
        BandeauRevue(vision, revue, revoir, commandes, selection, place)
    } else {
        Bandeau(chaine?.titre().orEmpty(), fiche, chaine?.verrouillee == true, selection, commandes, place)
    }
}

/** Derrière une autre application, ni image, ni son, ni connexion occupée chez le fournisseur. */
@Composable
private fun CouperEnArrierePlan(
    zappeur: Zappeur,
    occupe: (devant: Boolean) -> Unit,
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
                    // Plus aucune vidéo : un guide peut se charger pendant ce temps.
                    occupe(false)
                } else if (evenement == Lifecycle.Event.ON_START && coupe) {
                    coupe = false
                    occupe(true)
                    zappeur.continuer()
                }
            }
        activite.lifecycle.addObserver(suivi)
        onDispose { activite.lifecycle.removeObserver(suivi) }
    }
}
