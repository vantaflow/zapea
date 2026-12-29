package app.zapea.tv.ecrans

import android.view.KeyEvent
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Numero
import app.zapea.coeur.lecture.Revue
import app.zapea.coeur.lecture.saut
import app.zapea.coeur.listes.Genre
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Commence
import app.zapea.tv.donnees.OUI
import app.zapea.tv.donnees.REPRISE
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.Vision
import app.zapea.tv.lecture.Zappeur
import app.zapea.tv.listes.Occupation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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

private enum class Mode {
    ACCUEIL,
    LISTE,
    VIDEO,
    COMMANDES,
    PLUS,
    PAVE,
    CHOIX,
    SON_ET_IMAGE,
    ACTIONS,
    CODE,
    GUIDE,
    RECHERCHE,
}

/** Écrans du menu : la vidéo, s'il y en a une, continue derrière. */
private val PRINCIPAUX =
    mapOf(
        Mode.ACCUEIL to Principal.ACCUEIL,
        Mode.LISTE to Principal.CHAINES,
        Mode.GUIDE to Principal.GUIDE,
        Mode.RECHERCHE to Principal.RECHERCHE,
    )

/** Là, les chiffres ne sont pas un numéro de chaîne. */
private val SANS_NUMERO = setOf(Mode.ACTIONS, Mode.CODE, Mode.RECHERCHE)
private val PAR_DESSUS = setOf(Mode.GUIDE, Mode.RECHERCHE)

/** Rien n'y est posé au milieu de l'écran : le message d'une chaîne sans image peut s'y lire. */
private val A_L_IMAGE = setOf(Mode.VIDEO, Mode.COMMANDES)

private val GardePlace =
    listSaver<Place?, Any?>(
        save = { place -> place?.let { listOf(it.liste, it.groupe, it.rang) }.orEmpty() },
        restore = { if (it.isEmpty()) null else Place(it[0] as Long, it[1] as String?, it[2] as Int) },
    )

/**
 * Accueil, chaînes, guide et recherche, posés sur la vidéo. La surface vidéo reste la même d'un mode à l'autre : aucun
 * changement d'écran ne la rouvre. [lieu] : écran principal à montrer en arrivant ; [aller] apprend chaque changement.
 */
@Composable
internal fun EcranTele(
    services: Services,
    menu: EtatMenu,
    lieu: Principal,
    retrouver: Retrouver?,
    reprendre: Boolean,
    repris: () -> Unit,
    aller: (Principal) -> Unit,
    ouvrir: (Route) -> Unit,
    film: (Commence) -> Unit,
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
                gardien = services.gardien,
                enCours = services.enregistreur.enCours,
                compte = services.compte,
                rythme = services.rythme,
                horloge = services.horloge,
            )
        }
    val donnees = services.donnees
    val chaines = remember { EtatChaines(donnees) }
    val mesures = LesMesures
    val accueil = remember { EtatAccueil(donnees, mesures.chaines, mesures.films, services.horloge) }
    var souvenir by rememberSaveable(stateSaver = GardePlace) { mutableStateOf(null) }
    var mode by remember {
        mutableStateOf(PRINCIPAUX.entries.firstOrNull { it.value == lieu }?.key ?: Mode.ACCUEIL)
    }
    var numero by remember { mutableStateOf<Numero?>(null) }
    var avis by remember { mutableStateOf<Int?>(null) }
    var doublons by remember { mutableStateOf(emptyList<Regard>()) }
    var gestes by remember { mutableIntStateOf(0) }
    // Le bandeau vient d'être ouvert par la souris : elle n'a pas d'appui long sur OK.
    var parSouris by remember { mutableStateOf(false) }
    val annonce = remember { Annonce() }
    var pret by remember { mutableStateOf(false) }
    var chainesLues by remember { mutableStateOf(false) }

    // Gardé par Android : s'il ferme l'application derrière une autre, la vidéo reprend au retour.
    var surVideo by rememberSaveable { mutableStateOf(false) }
    val vision by zappeur.etat.observer()
    val listes = listes(services)
    val sousTitres by zappeur.sousTitres.observer()
    val enLigne by services.enLigne.observer()
    val changements by donnees.changements.observer()
    val marquages by donnees.marquages.observer()
    val guides by services.programmes.changements.observer()
    val positions by donnees.positions.changements.observer()
    val enPanne = vision?.etat is EtatLecture.Echec
    var cible by remember { mutableStateOf<Cible?>(null) }
    var avantActions by remember { mutableStateOf(Mode.ACCUEIL) }
    var avantChoix by remember { mutableStateOf(Mode.VIDEO) }
    // Appui long encore maintenu : il a ouvert les actions, il ne doit pas en choisir une.
    var avaler by remember { mutableStateOf(false) }
    // Liste, guide ou recherche ouverts pendant la vidéo : Retour y ramène, au lieu de l'accueil.
    var depuisVideo by remember { mutableStateOf(false) }
    var aRetrouver by remember { mutableStateOf(retrouver) }
    var departGuide by remember { mutableStateOf<Pair<Etendue, Chaine?>?>(null) }

    DisposableEffect(Unit) { onDispose { zappeur.fermer() } }
    val occupe: (Boolean) -> Unit = { devant ->
        services.guides.lecture(if (devant) occupation(vision?.etat) else Occupation.LIBRE)
    }
    // Faux sur l'accueil et dans la liste, même si l'image continue derrière : elle ne reprendra pas toute seule.
    val regardeLaVideo = {
        val ecran = if (mode == Mode.ACTIONS) avantActions else mode
        ecran !in PRINCIPAUX || (ecran in PAR_DESSUS && depuisVideo)
    }
    CouperEnArrierePlan(zappeur, occupe) { !regardeLaVideo() }
    // Le guide se charge en laissant la place à la vidéo.
    Effet(vision?.etat) { services.guides.lecture(occupation(vision?.etat)) }
    DisposableEffect(Unit) { onDispose { services.guides.lecture(Occupation.LIBRE) } }
    EnArrierePlan {
        // Une saisie de code ne reste pas ouverte sans surveillance.
        avaler = false
        if (mode == Mode.CODE) mode = Mode.VIDEO
        if (mode == Mode.ACTIONS) mode = avantActions
    }
    Effet(Unit) {
        menu.relire()
        // Une vidéo ne s'ouvre d'elle-même que si l'on en regardait une, ou si l'option le demande (DC-24).
        val voulue = surVideo || (reprendre && donnees.reglage(REPRISE) == OUI)
        if (voulue && zappeur.reprendre()) {
            mode = Mode.VIDEO
        } else if (mode == Mode.ACCUEIL) {
            accueil.rafraichir(null)
        }
        repris()
        pret = true
    }
    // Après l'accueil, qui n'en a pas besoin : compter les groupes d'une grande liste prend du temps.
    Effet(pret, listes, marquages) {
        if (!pret || listes == null) return@Effet
        chaines.rafraichir(listes, souvenir)
        chainesLues = true
    }
    Effet(pret && mode == Mode.ACCUEIL, changements, marquages, guides, positions) {
        if (!pret || mode != Mode.ACCUEIL) return@Effet
        accueil.rafraichir(zappeur.etat.value?.regard)
        while (true) {
            delay(accueil.attente())
            accueil.relireProgrammes()
        }
    }
    val verrouDerriere = vision != null && accueil.vedette?.chaine?.verrouillee == true
    val aFermer = verrouDerriere || vision?.resteDerriereLAccueil() == false
    Effet(mode, aFermer) { if (mode == Mode.ACCUEIL && aFermer) zappeur.fermer() }
    Effet(pret, mode, depuisVideo, vision == null) { if (pret) surVideo = vision != null && regardeLaVideo() }
    Effet(chaines.place) { chaines.place?.let { souvenir = it } }

    val montrer: (Mode) -> Unit = {
        mode = it
        PRINCIPAUX[it]?.let(aller)
    }
    val regarder: (Regard) -> Unit = { regard ->
        val courante = vision
        val meme = regard.enVue().memeChaine(courante?.regard?.enVue())
        val dejaLa = meme && courante?.etat !is EtatLecture.Echec
        val rouvrir = !dejaLa || regard.revue != null || courante?.regard?.revue != null
        if (rouvrir) zappeur.regarder(regard) else zappeur.situer(regard)
        mode = Mode.VIDEO
    }
    val montrerAccueil: (Retrouver?) -> Unit = { ou ->
        portee.launch {
            // Avant tout le reste : ni nom, ni image d'une chaîne ouverte avec le code ne doivent y paraître.
            if (zappeur.etat.value?.resteDerriereLAccueil() == false) zappeur.fermer()
            accueil.rafraichir(zappeur.etat.value?.regard)
            aRetrouver = ou
            montrer(Mode.ACCUEIL)
        }
    }
    val montrerListe: () -> Unit = {
        portee.launch {
            snapshotFlow { chainesLues }.first { it }
            vision?.let { chaines.montrer(it.regard) }
            depuisVideo = vision != null
            montrer(Mode.LISTE)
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
                    trouves.size > 1 -> {
                        avantChoix = mode.takeIf { it in PRINCIPAUX } ?: Mode.VIDEO
                        aRetrouver = null
                        mode = Mode.CHOIX
                    }
                    trouves.size == 1 -> regarder(trouves.single())
                    mode == Mode.PAVE -> mode = Mode.VIDEO
                }
            }
        }
    }
    val agir: (Cible, Boolean) -> Unit = { visee, clavier ->
        cible = visee
        // Ouvertes par « Plus », elles rendent la vidéo, jamais « Plus ».
        avantActions = mode.takeIf { it in PRINCIPAUX } ?: Mode.VIDEO
        // Fermées, elles rendent la sélection à la carte d'où elles viennent.
        aRetrouver = Retrouver.LaChaine
        avaler = clavier
        mode = Mode.ACTIONS
    }
    val actionFinie: (Genre?) -> Unit = { change ->
        portee.launch {
            mode = avantActions
            val regardee = vision?.regard?.chaine
            val suite = if (change == null || regardee == null) null else donnees.actuelle(regardee)
            when {
                change == null || regardee == null -> Unit
                suite == null -> {
                    zappeur.fermer()
                    depuisVideo = false
                    if (avantActions != Mode.ACCUEIL) montrer(Mode.LISTE)
                }
                // Un verrou posé ailleurs ne touche pas à ce qui se regarde.
                change == Genre.VERROU && suite.verrouillee != regardee.verrouillee ->
                    if (suite.verrouillee) zappeur.verifier() else zappeur.relancer()
                else -> zappeur.rafraichir()
            }
        }
    }
    // Dernière place dans la liste des chaînes ; nulle tant qu'elle n'est pas lue.
    val placeDansLaListe: () -> Pair<Etendue, Chaine?>? = {
        val rayon = chaines.rayon
        if (chainesLues) Etendue(rayon?.liste?.id, rayon?.groupe) to chaines.choisie else null
    }
    val ouvrirGuideSur: (Chaine?) -> Unit = { visee ->
        val regard = vision?.regard
        departGuide =
            when {
                visee != null -> Etendue(visee.liste, null) to visee
                mode != Mode.LISTE && regard != null ->
                    Etendue(regard.chaine.liste.takeIf { !regard.favoris }, regard.groupe) to regard.chaine
                else -> placeDansLaListe()
            }
        depuisVideo = vision != null && mode !in PRINCIPAUX
        montrer(Mode.GUIDE)
    }
    val ouvrirGuide: () -> Unit = { ouvrirGuideSur(null) }
    // Au retour de « Vos guides », ou choisi avant que les chaînes soient lues.
    Effet(chainesLues, mode) { if (mode == Mode.GUIDE && departGuide == null) departGuide = placeDansLaListe() }
    val ouvrirRecherche: () -> Unit = {
        depuisVideo = vision != null && mode !in PRINCIPAUX
        montrer(Mode.RECHERCHE)
    }
    val choisir: (Principal) -> Unit = { voulu ->
        when (voulu) {
            Principal.ACCUEIL -> montrerAccueil(null)
            Principal.CHAINES -> {
                depuisVideo = false
                montrer(Mode.LISTE)
            }
            Principal.GUIDE -> ouvrirGuide()
            Principal.RECHERCHE -> ouvrirRecherche()
            else -> aller(voulu)
        }
    }
    // Chiffres d'une télécommande : validés seuls après un instant.
    Effet(numero, mode) {
        if (numero == null || mode == Mode.PAVE) return@Effet
        delay(SAISIE_MS)
        chercher()
    }
    Effet(enPanne) { if (enPanne && (mode == Mode.SON_ET_IMAGE || mode == Mode.COMMANDES)) mode = Mode.VIDEO }
    Effet(avis) {
        // Sans avis, rien à attendre : cette attente effacerait celui qui arrive au même instant.
        if (avis == null) return@Effet
        delay(AVIS_MS)
        avis = null
    }
    val depuisLeDebut: (Regard, Programme) -> Unit = { regard, programme ->
        val (debut, fin, titre) = programme
        regarder(regard.copy(revue = Revue(debut, debut, fin, titre, commencee = true)))
    }
    val changerFavori: () -> Unit = {
        val chaine = vision?.regard?.chaine
        if (chaine != null) {
            portee.launch {
                donnees.marquer(chaine, Genre.FAVORI, !chaine.favorite)
                zappeur.rafraichir()
            }
        }
    }
    val fermer: () -> Unit = {
        numero = null
        val principal = PRINCIPAUX[mode]
        when {
            mode == Mode.ACTIONS -> mode = avantActions
            mode == Mode.CHOIX -> mode = avantChoix
            // Pavé, son et image, code et bandeau ne s'ouvrent que pendant une chaîne.
            principal == null && mode != Mode.VIDEO && vision != null -> mode = Mode.VIDEO
            depuisVideo && principal != null && vision != null -> mode = Mode.VIDEO
            else -> montrerAccueil(principal?.let { Retrouver.DansLeMenu(it) })
        }
    }
    BackHandler(enabled = mode != Mode.ACCUEIL, onBack = fermer)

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
        val visible = image != null && image.ratio != 0f
        when {
            // L'accueil et la liste dessinent leur propre fond quand il n'y a pas d'image.
            mode == Mode.ACCUEIL || mode == Mode.LISTE -> Unit
            // Une radio n'a pas d'image : sans voile, celle de la chaîne précédente resterait figée derrière.
            !visible -> Voile(vision, services.logos, muet = mode !in A_L_IMAGE)
            mode !in PRINCIPAUX -> {
                val sousBandeau = mode == Mode.COMMANDES || (mode == Mode.VIDEO && annonce.visible)
                SousTitres(sousTitres, image?.ratio ?: 0f, sousBandeau)
            }
        }
        // Pas d'économiseur d'écran sur une vidéo ; il peut revenir sur l'accueil, ou sur un message d'arrêt.
        val regardee = mode !in PRINCIPAUX || (mode != Mode.ACCUEIL && image != null)
        if (regardee && vision?.enPause != true && !enPanne) Box(Modifier.keepScreenOn())
        // Un favori changé ou l'image qui arrive la font relire : le bandeau ne doit pas clignoter pour autant. Le code
        // donné, elle repart de rien : ce qui se disait d'une chaîne verrouillée n'est plus vrai.
        val sansCode = vision?.etat == EtatLecture.Verrou
        val memeChaine = vision?.regard?.let { Triple(it.enVue(), it.chaine.verrouillee, sansCode) }
        val fiche = rememberFiche(memeChaine to vision?.etat, services, memeChaine) { zappeur.fiche(it) }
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
                    favori = changerFavori,
                    depuisLeDebut = { programme -> vision?.let { depuisLeDebut(it.regard, programme) } },
                    plus = { clavier ->
                        avaler = clavier
                        mode = Mode.PLUS
                    },
                )
            when (mode) {
                Mode.ACCUEIL -> {
                    val actions =
                        ActionsAccueil(
                            regarder = { regard ->
                                // Déjà derrière, même en relecture ou en pause : il suffit de la montrer.
                                val derriere = vision?.regard?.enVue()
                                if (regard.enVue().memeChaine(derriere)) mode = Mode.VIDEO else regarder(regard)
                            },
                            depuisLeDebut = depuisLeDebut,
                            options = agir,
                            film = film,
                            ouvrir = { ouvrir(Route(it)) },
                            aller = choisir,
                        )
                    if (accueil.pret) EcranAccueil(accueil, services, menu, vision, enLigne, aRetrouver, actions)
                }
                Mode.LISTE -> {
                    val actions =
                        ActionsChaines(
                            regarder = regarder,
                            agir = agir,
                            ouvrir = { ouvrir(Route(it)) },
                            aller = choisir,
                            revenir = { mode = Mode.VIDEO },
                        )
                    EcranChaines(chaines, chainesLues, services, menu, vision, enLigne, actions)
                }
                Mode.GUIDE ->
                    departGuide?.let { (etendue, chaine) ->
                        EcranGuide(services, menu, choisir, etendue, chaine, enLigne, regarder, ouvrir, fermer)
                    }
                Mode.RECHERCHE -> EcranRecherche(services, menu, choisir, enLigne, regarder, fermer)
                Mode.ACTIONS ->
                    cible?.let {
                        val voir: () -> Unit = {
                            val visee = (it as? Cible.UneChaine)?.chaine
                            mode = avantActions
                            ouvrirGuideSur(visee.takeIf { avantActions == Mode.ACCUEIL })
                        }
                        PanneauActions(it, services, voir, actionFinie)
                    }
                Mode.CODE ->
                    Panneau {
                        DemanderCode(services.parental, { mode = Mode.VIDEO }) {
                            zappeur.autoriser(it)
                            mode = Mode.VIDEO
                        }
                    }
                Mode.VIDEO ->
                    if (enPanne) {
                        EcranPanne(commandes, zappeur::reessayer, zappeur::direct.takeIf { enRevue })
                    } else {
                        PleinEcran(vision, fiche, services, commandes, revoir, annonce) { souris ->
                            parSouris = souris
                            mode = if (vision?.etat == EtatLecture.Verrou) Mode.CODE else Mode.COMMANDES
                        }
                    }
                Mode.SON_ET_IMAGE -> vision?.let { SonEtImage(it, zappeur::choisir, zappeur::changerFormat, fermer) }
                Mode.COMMANDES ->
                    vision?.let {
                        BandeauCommandes(it, fiche, services, commandes, revoir, gestes, parSouris) {
                            mode = Mode.VIDEO
                        }
                    }
                Mode.PLUS -> {
                    // Zapper referme le panneau : on veut voir la chaîne qui arrive.
                    val siennes = commandes.fermant { mode = Mode.VIDEO }
                    val regard = vision?.regard
                    PanneauPlus(regard?.chaine?.numerote().orEmpty(), enRevue, siennes, fermer)
                }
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
        // Sous l'heure, qui est là sur l'accueil et dans la liste.
        val haut = if (mode in PRINCIPAUX) 76.dp else 27.dp
        if (tape != null && mode != Mode.PAVE) Avis(tape.chiffres, "numero-tape", haut)
        avis?.let { Avis(stringResource(R.string.numero_absent, it), "avis", haut) }
    }
}

/** Pas encore d'image, mais elle vient : du fournisseur, ou de l'enregistrement qui commence. */
private val ARRIVENT = setOf<EtatLecture?>(EtatLecture.Chargement, EtatLecture.VersFichier)

/** Sans image, une vidéo se rouvrirait toute seule derrière l'accueil ; verrouillée, elle y montrerait la sienne. */
private fun Vision.resteDerriereLAccueil(): Boolean =
    !regard.chaine.verrouillee && (etat is EtatLecture.Image || etat in ARRIVENT)

private fun occupation(etat: EtatLecture?): Occupation =
    when (etat) {
        in ARRIVENT -> Occupation.OUVERTURE
        is EtatLecture.Image -> Occupation.IMAGE
        // Des coupures répétées viennent peut-être du guide, si le compte n'admet qu'une connexion.
        is EtatLecture.Essai -> if (etat.refus || etat.numero > 1) Occupation.REFUSEE else Occupation.OUVERTURE
        else -> Occupation.LIBRE
    }

@Composable
private fun BoxScope.Avis(
    texte: String,
    nom: String,
    haut: Dp,
) {
    Texte(
        texte,
        Modifier
            .align(Alignment.TopEnd)
            .padding(start = 48.dp, top = haut, end = 48.dp)
            .clip(FormePanneau)
            .background(LesCouleurs.panneau)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag(nom),
        taille = 24,
        gras = true,
    )
}

/** Bandeau d'information : cinq secondes pour chaque nouvelle chaîne, et non à chaque retour sur la vidéo. */
@Stable
private class Annonce {
    var visible by mutableStateOf(false)
        private set
    private var derniere: Any? = null

    /** S'arrête avec l'écran : le bandeau ne reste pas derrière un autre. */
    suspend fun montrer(quoi: Any) {
        if (quoi == derniere) return
        derniere = quoi
        visible = true
        try {
            delay(BANDEAU_MS)
        } finally {
            // Une chaîne choisie entre-temps a déjà rallumé le bandeau pour elle.
            if (derniere == quoi) visible = false
        }
    }
}

/** Les flèches zappent ; le bandeau d'information s'efface seul et ne les prend pas. */
@Composable
private fun BoxScope.PleinEcran(
    vision: Vision?,
    fiche: Fiche?,
    services: Services,
    commandes: Commandes,
    revoir: CommandesRevue,
    annonce: Annonce,
    montrerCommandes: (souris: Boolean) -> Unit,
) {
    val nom = stringResource(R.string.video_nom)
    val focus = remember { FocusRequester() }
    Effet(Unit) { focus.requestFocus() }
    val revue = vision?.regard?.revue
    // Chaque appui pendant une relecture remontre l'heure.
    var appuis by remember { mutableIntStateOf(0) }
    // Déverrouillée, la chaîne peut enfin dire ce qui y passe.
    val verrou = vision?.etat == EtatLecture.Verrou
    val quoi = listOf(vision?.regard?.enVue(), revue, appuis, verrou)
    Effet(quoi) { annonce.montrer(quoi) }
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
                if (commandes.versPlus(touche, appui, evenement.nativeKeyEvent.repeatCount)) {
                    true
                } else if (enRelecture && touche !in CHANGER_DE_CHAINE) {
                    if (appui) appuis++
                    val ouvrir = { montrerCommandes(false) }
                    revoir.traiter(touche, appui, evenement.nativeKeyEvent.repeatCount, ouvrir)
                } else if (touche in VALIDER) {
                    if (!appui) montrerCommandes(false)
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
            .clickable(remember { MutableInteractionSource() }, indication = null) { montrerCommandes(true) }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent().type == PointerEventType.Move) montrerCommandes(true)
                }
            },
    )
    if (vision == null) return
    if (revue != null) {
        val visible = annonce.visible || vision.enPause
        if (visible) BandeauRevue(vision, revue, revoir, commandes, services.logos, null, false)
    } else if (annonce.visible && !verrou) {
        // Verrouillée, tout est déjà dit au milieu de l'écran.
        Bandeau(vision.regard.chaine, fiche, services, commandes, null, false)
    }
}

/** OK maintenu, ou la touche Menu : « Plus ». La touche relâchée ensuite n'y choisit rien. */
private fun Commandes.versPlus(
    touche: Int,
    appui: Boolean,
    repetitions: Int,
): Boolean {
    val long = touche in VALIDER && appui && repetitions == 1
    val menu = touche == KeyEvent.KEYCODE_MENU
    if (long || (menu && !appui)) plus(long)
    return long || menu
}

/** Les mêmes, dont celles qui changent de chaîne appellent [apres]. */
private fun Commandes.fermant(apres: () -> Unit): Commandes =
    Commandes(
        zapper = {
            zapper(it)
            apres()
        },
        derniereVue = {
            derniereVue()
            apres()
        },
        numero = numero,
        sonEtImage = sonEtImage,
        options = options,
        guide = guide,
        recherche = recherche,
        liste = liste,
        favori = favori,
        depuisLeDebut = depuisLeDebut,
        plus = plus,
    )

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
    vision: Vision,
    fiche: Fiche?,
    services: Services,
    commandes: Commandes,
    revoir: CommandesRevue,
    gestes: Int,
    parSouris: Boolean,
    cacher: () -> Unit,
) {
    val revue = vision.regard.revue
    val enRevue = revue != null
    // Revenu au direct, les boutons changent : la sélection ne doit pas se perdre avec l'ancien.
    val selection = key(enRevue) { rememberSelection(if (enRevue) "revue-pause" else "liste") }
    var souris by remember { mutableIntStateOf(0) }
    Effet(gestes, souris) {
        delay(BANDEAU_MS)
        cacher()
    }
    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent {
                val appui = it.type == KeyEventType.KeyDown
                commandes.versPlus(it.nativeKeyEvent.keyCode, appui, it.nativeKeyEvent.repeatCount)
            }.pointerInput(Unit) {
                awaitPointerEventScope { while (true) if (awaitPointerEvent().type == PointerEventType.Move) souris++ }
            },
    ) {
        val avecSouris = parSouris || souris > 0
        if (revue != null) {
            BandeauRevue(vision, revue, revoir, commandes, services.logos, selection, avecSouris)
        } else {
            Bandeau(vision.regard.chaine, fiche, services, commandes, selection, avecSouris)
        }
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
