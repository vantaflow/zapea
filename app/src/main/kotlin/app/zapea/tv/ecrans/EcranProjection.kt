package app.zapea.tv.ecrans

import android.view.KeyEvent
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.aReprendre
import app.zapea.coeur.lecture.dureeEcrite
import app.zapea.coeur.lecture.pasFilm
import app.zapea.coeur.listes.Episode
import app.zapea.tv.R
import app.zapea.tv.donnees.video
import app.zapea.tv.lecture.EtatLecture
import app.zapea.tv.lecture.Projecteur
import app.zapea.tv.listes.BilanFiche
import app.zapea.tv.listes.Occupation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Le temps de lire que ce film ne permet pas d'avancer. */
private const val SANS_SAUTS_MS = 7_000L

private enum class ModeFilm { VIDEO, COMMANDES, SON_ET_IMAGE }

/** Épisode proposé à la fin d'un autre. */
private class Suivant(
    val episode: Episode,
    val suite: Suite,
)

/**
 * Film ou épisode à l'écran. Lecteur et surface n'existent que le temps de cet écran : la chaîne regardée avant est
 * déjà fermée, et rien n'est demandé au catalogue pendant ce temps. [quitter] : le titre s'est verrouillé, il ne doit
 * plus rien en rester, pas même sa fiche.
 */
@Composable
internal fun EcranProjection(
    demande: Demande,
    porte: PorteFilms,
    services: Services,
    quitter: () -> Unit,
) {
    val contexte = LocalContext.current
    val portee = rememberPortee()
    val donnees = services.donnees
    val titre = demande.titre
    val surface = remember { SurfaceView(contexte) }
    val devant = rememberDevant()
    val projecteur =
        remember {
            Projecteur(
                donnees = donnees,
                lecteur = services.lecteur(contexte),
                surface = surface,
                portee = portee,
                enLigne = services.enLigne,
                gardien = services.gardien,
                devant = devant,
                garder = services.films::garder,
                ceder = services.films::ceder,
                compte = services.compte,
                rythme = services.rythme,
                horloge = services.chrono,
            )
        }
    var ici by remember { mutableStateOf(demande) }
    var lancee by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(ModeFilm.VIDEO) }
    var suivant by remember { mutableStateOf<Suivant?>(null) }
    var suiteConnue by remember { mutableStateOf<Episode?>(null) }
    var sansSauts by remember { mutableStateOf(false) }
    var sansSautsDit by remember { mutableStateOf(false) }
    var gestes by remember { mutableIntStateOf(0) }
    // Appui long encore maintenu : il a ouvert le bandeau, il ne doit pas y choisir un bouton.
    var avaler by remember { mutableStateOf(false) }
    val annonce = remember { Annonce() }
    val enchainement = remember { Enchainement() }
    val seance by projecteur.etat.observer()
    val sousTitres by projecteur.sousTitres.observer()
    val marquages by donnees.marquages.observer()
    val changements by donnees.films.changements.observer()
    // Déjà en mémoire, ou rien : aucune image ne se demande pendant la lecture.
    val affiche by rememberLu<ImageBitmap?>(null, titre) {
        value = services.affiches.gardee(titre, demande.accord)?.asImageBitmap()
    }

    // Garde l'endroit, ferme la connexion et oublie le code. Au retour d'une autre application, rien ne repart seul.
    val liberer: () -> Unit = {
        projecteur.fermer()
        ici = ici.avec(accord = null)
        services.guides.lecture(Occupation.LIBRE)
    }
    DisposableEffect(Unit) { onDispose { liberer() } }
    EnArrierePlan(liberer)
    val sortir: () -> Unit = {
        liberer()
        porte.quitterLaVideo()
    }
    val lancer: (Demande) -> Unit = {
        ici = it
        porte.derniere = it.video
        suivant = null
        mode = ModeFilm.VIDEO
        projecteur.regarder(it.video, titre.nom, it.departMs, it.accord, it.dureeMs)
        lancee = true
    }
    val enchainer: (Episode) -> Unit = { episode ->
        portee.launch {
            val avancement = donnees.positions.avancement(titre.video(episode))
            lancer(titre.demande(ici.accord, porte.bilan, avancement, episode))
        }
    }
    Effet(Unit) { lancer(demande) }
    // Place reprise par une autre vidéo, ou retour d'une autre application : il n'y a plus rien à montrer.
    // Lu à la source : la copie de l'écran peut avoir une image de retard sur ce qui vient d'être lancé.
    Effet(lancee, seance == null) { if (lancee && projecteur.etat.value == null) sortir() }
    Effet(seance?.etat) { services.guides.lecture(occupation(seance?.etat)) }
    // Un verrou posé pendant la lecture : le projecteur ne le relirait qu'à sa prochaine ouverture. Vidéo déjà fermée,
    // derrière une autre application par exemple : il n'y a plus rien à faire ici.
    val fermerSi: (Boolean) -> Unit = { verrouille ->
        if (verrouille && ici.accord == null && projecteur.etat.value != null) {
            liberer()
            quitter()
        }
    }
    Effet(marquages) { fermerSi(donnees.films.actuel(titre)?.verrouille != false) }
    // Une mise à jour a pu le ranger ailleurs. S'il manque un instant pendant qu'elle s'écrit, il continue.
    Effet(changements) { fermerSi(donnees.films.actuel(titre)?.verrouille == true) }
    Effet(ici) { suiteConnue = suiteDe(ici, services) }
    val finie = seance?.finie == true
    Effet(finie, ici.video) {
        val fin = projecteur.etat.value?.takeIf { it.finie && it.video.designe(ici.video) } ?: return@Effet
        // Plus rien n'est ouvert : la fiche peut être demandée, si l'épisode est parti de l'accueil sans elle.
        val complete = if (titre.serie) avecSesEpisodes(ici, porte, services) else ici
        val episode = suiteDe(complete, services) ?: return@Effet sortir()
        // Quittée pendant cette demande : la suite ne doit rien rouvrir, ni reprendre le code oublié.
        if (projecteur.etat.value !== fin) return@Effet
        ici = complete
        suivant = Suivant(episode, enchainement.suite(fin.enchainer))
    }
    Effet(seance?.avancer == false) {
        if (seance?.avancer != false || sansSautsDit) return@Effet
        sansSautsDit = true
        sansSauts = true
        delay(SANS_SAUTS_MS)
        sansSauts = false
    }
    val etat = seance?.etat ?: EtatLecture.Chargement
    val enPanne = etat is EtatLecture.Echec
    Effet(enPanne) { if (enPanne) mode = ModeFilm.VIDEO }
    BackHandler { if (mode == ModeFilm.VIDEO) sortir() else mode = ModeFilm.VIDEO }

    Box(
        Modifier
            .fillMaxSize()
            .testTag("ecran-film")
            .background(Color.Black)
            .onPreviewKeyEvent { evenement ->
                gestes++
                enchainement.geste()
                val avalee = avaler && evenement.nativeKeyEvent.keyCode in VALIDER
                if (avalee && evenement.type == KeyEventType.KeyUp) avaler = false
                avalee
            }.surGesteDeSouris(enchainement::geste),
        contentAlignment = Alignment.Center,
    ) {
        val image = etat as? EtatLecture.Image
        val ratio = image?.ratio ?: 0f
        val format = seance?.format ?: FormatImage.AJUSTE
        AndroidView(factory = { surface }, modifier = Modifier.dansLeCadre(format, ratio))
        // Fermée, il n'en reste rien ; pas encore ouverte, son nom est déjà là.
        val nom = seance?.nom ?: if (lancee) "" else titre.nom
        val textes = ici.textes(nom)
        val informe = mode == ModeFilm.VIDEO && image != null && (annonce.visible || seance?.enPause == true)
        if (ratio == 0f) {
            val place = projecteur.position().takeIf { enPanne && !finie && aReprendre(it, 0) }
            val gardee = place?.let { stringResource(R.string.place_gardee, dureeEcrite(it)) }
            // Fin d'un épisode repris de l'accueil : ses voisins sont en train d'être demandés.
            val attente = if (finie && titre.serie && suivant == null) stringResource(R.string.chargement) else null
            val messages = listOfNotNull(seance?.let { messageFilm(it) }, gardee, attente)
            val encart: (@Composable () -> Unit)? =
                suivant?.takeIf { finie }?.let { prochain ->
                    {
                        val sien = titre.demande(ici.accord, porte.bilan, null, prochain.episode)
                        key(sien.video) {
                            EncartSuite(
                                nom = sien.textes(nom).titre.orEmpty(),
                                suite = prochain.suite,
                                partir = {
                                    enchainement.parti()
                                    enchainer(prochain.episode)
                                },
                                lancer = {
                                    enchainement.geste()
                                    enchainer(prochain.episode)
                                },
                                annuler = sortir,
                            )
                        }
                    }
                }
            VoileFilm(nom, ici.situation(), affiche, messages, muet = etat == EtatLecture.Verrou, cote = encart)
        } else {
            SousTitres(sousTitres, ratio, sousBandeau = informe || mode == ModeFilm.COMMANDES)
        }
        if (seance?.enPause != true && !enPanne) Box(Modifier.keepScreenOn())
        val commandes =
            CommandesFilm(
                position = projecteur::position,
                pause = projecteur::basculerPause,
                sauter = projecteur::sauter,
                allerA = projecteur::allerA,
                sonEtImage = { mode = ModeFilm.SON_ET_IMAGE },
                episodes = sortir.takeIf { titre.serie },
                suivant = suiteConnue?.let { episode -> { enchainer(episode) } },
            )
        val courante = seance
        when {
            courante == null -> Unit
            // Déjà posé avec le voile, à côté du texte.
            finie -> Unit
            etat == EtatLecture.Verrou ->
                Panneau {
                    DemanderCode(services.parental, sortir) { donne ->
                        porte.accorder(donne)
                        lancer(ici.avec(accord = donne, departMs = projecteur.position()))
                    }
                }
            enPanne -> {
                val duDebut: () -> Unit = { projecteur.reessayer(depuisLeDebut = true) }
                val place = aReprendre(projecteur.position(), 0)
                BoutonsDePanne({ projecteur.reessayer() }, duDebut.takeIf { place }, sortir)
            }
            mode == ModeFilm.SON_ET_IMAGE ->
                SonEtImage(courante.pistes, courante.format, projecteur::choisir, projecteur::changerFormat) {
                    mode = ModeFilm.VIDEO
                }
            mode == ModeFilm.COMMANDES ->
                BandeauOuvert(gestes, { mode = ModeFilm.VIDEO }) { selection ->
                    BandeauFilm(courante, textes, affiche, commandes, selection, gestes)
                }
            else -> {
                SurLImage(ici, annonce, commandes) { long ->
                    avaler = long
                    mode = ModeFilm.COMMANDES
                }
                if (informe) BandeauFilm(courante, textes, affiche, commandes, null, gestes)
            }
        }
        if (sansSauts) SansSauts()
    }
}

/** Épisode qui suit, avec son verrou relu maintenant ; nul pour un film, ou si la fiche n'est pas connue. */
private suspend fun suiteDe(
    demande: Demande,
    services: Services,
): Episode? {
    val lu = demande.episode ?: return null
    return services.donnees.films.suivant(demande.titre, demande.episodes, lu, demande.accord)
}

/** Repris de l'accueil, un épisode ne connaît pas les autres : sa fiche se lit une fois la vidéo finie. */
private suspend fun avecSesEpisodes(
    demande: Demande,
    porte: PorteFilms,
    services: Services,
): Demande {
    if (demande.episode != null) return demande
    val bilan = services.films.fiche(demande.titre, demande.accord)
    porte.bilan = bilan
    val episodes = (bilan as? BilanFiche.Serie)?.fiche?.episodes.orEmpty()
    val lu = episodes.firstOrNull { demande.titre.video(it).designe(demande.video) }
    return demande.avec(episode = lu, episodes = episodes)
}

/** [nom] : celui du film ou de la série, vide si le titre est verrouillé. Rien d'autre n'en est alors dit. */
@Composable
private fun Demande.textes(nom: String): TexteBandeau {
    val saison = video.saison
    val numero = video.numero
    return when {
        nom.isEmpty() -> TexteBandeau(null, stringResource(R.string.titre_verrouille), "film-titre")
        !titre.serie -> TexteBandeau(stringResource(R.string.un_film), nom, "film-titre")
        saison == null || numero == null -> TexteBandeau(stringResource(R.string.une_serie), nom, "film-titre")
        else -> {
            val place = stringResource(R.string.saison_episode, saison, numero)
            val sien = episode?.nom?.ifEmpty { null } ?: stringResource(R.string.episode, numero)
            TexteBandeau(stringResource(R.string.avec_point, nom, place), sien, "film-titre")
        }
    }
}

/** « Saison 1, épisode 4 · Brouillard », sans répéter le nom de la série ; nul pour un film. */
@Composable
private fun Demande.situation(): String? {
    val saison = video.saison
    val numero = video.numero
    val place = if (saison == null || numero == null) null else stringResource(R.string.saison_episode, saison, numero)
    return listOfNotNull(place, episode?.nom?.ifEmpty { null }).joinToString(" · ").ifEmpty { null }
}

/** L'image seule : les flèches avancent et reculent, OK met en pause. [ouvrir] : vrai si OK est encore maintenu. */
@Composable
private fun SurLImage(
    demande: Demande,
    annonce: Annonce,
    commandes: CommandesFilm,
    ouvrir: (long: Boolean) -> Unit,
) {
    val nom = stringResource(R.string.video_nom)
    val focus = remember { FocusRequester() }
    var appuis by remember { mutableIntStateOf(0) }
    Effet(Unit) { focus.requestFocus() }
    val quoi = demande.video to appuis
    Effet(quoi) { annonce.montrer(quoi) }
    val gestes = GestesLecture(::pasFilm, commandes.sauter, commandes.pause) { ouvrir(false) }
    Box(
        Modifier
            .fillMaxSize()
            .testTag("video")
            .semantics { contentDescription = nom }
            .onKeyEvent { evenement ->
                val touche = evenement.nativeKeyEvent.keyCode
                val appui = evenement.type == KeyEventType.KeyDown
                val repetitions = evenement.nativeKeyEvent.repeatCount
                val long = estLong(touche, appui, repetitions)
                val menu = touche == KeyEvent.KEYCODE_MENU
                if (long || (menu && !appui)) ouvrir(long)
                // Chaque appui remontre où l'on en est.
                if (appui && !long && !menu) appuis++
                long || menu || gestes.traiter(touche, appui, repetitions)
            }.focusRequester(focus)
            .focusProperties { canFocus = true }
            .focusable()
            .clickable(remember { MutableInteractionSource() }, indication = null) { ouvrir(false) }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent().type == PointerEventType.Move) ouvrir(false)
                }
            },
    )
}

/** Bandeau avec ses boutons. Il se referme seul, cinq secondes après la dernière touche ou le dernier mouvement. */
@Composable
private fun BoxScope.BandeauOuvert(
    gestes: Int,
    cacher: () -> Unit,
    contenu: @Composable BoxScope.(Selection) -> Unit,
) {
    val selection = rememberSelection("film-pause")
    var souris by remember { mutableIntStateOf(0) }
    Effet(gestes, souris) {
        delay(BANDEAU_MS)
        cacher()
    }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) if (awaitPointerEvent().type == PointerEventType.Move) souris++ }
        },
    ) { contenu(selection) }
}

/** Dit une seule fois par séance : ensuite, le bandeau le rappelle en trois mots. */
@Composable
private fun BoxScope.SansSauts() {
    Texte(
        stringResource(R.string.film_sans_sauts),
        Modifier
            .align(Alignment.TopEnd)
            .padding(start = 48.dp, top = 27.dp, end = 48.dp)
            .widthIn(max = 430.dp)
            .clip(FormePanneau)
            .background(LesCouleurs.panneau)
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .testTag("film-sans-sauts"),
        taille = 17,
        interligne = 1.3f,
    )
}
