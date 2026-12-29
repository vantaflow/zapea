package app.zapea.tv

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.lecture.Rythme
import app.zapea.tv.donnees.Parental
import app.zapea.tv.ecrans.AppZapea
import app.zapea.tv.ecrans.Services
import app.zapea.tv.enregistrement.Enregistreur
import app.zapea.tv.enregistrement.dossiersApp
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.listes.Affiches
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Comptes
import app.zapea.tv.listes.Delais
import app.zapea.tv.listes.Guides
import app.zapea.tv.listes.Indexeur
import app.zapea.tv.listes.Logos
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.listes.Telechargement
import app.zapea.tv.saisie.PageTelephone
import app.zapea.tv.saisie.Telephone
import app.zapea.tv.sauvegarde.Sauvegardes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import java.net.InetAddress
import java.util.concurrent.ConcurrentLinkedQueue

/** Temps laissé aux lectures de la base commencées par un écran qui vient de se fermer. */
private const val REQUETES_MS = 200L
private const val PRET_MS = 5_000L

/** JUnit donne ce fil à un essai limité dans le temps : lui aussi a le droit de rouvrir les écrans. */
private const val FIL_LIMITE = "Time-limited test"
private const val PLACE_LIBRE = 1_000_000_000L

/** L'application entière, sur une base neuve et un faux fournisseur, avec un clavier et un sélecteur factices. */
abstract class EssaiEcrans : EssaiListes() {
    @get:Rule
    val regle = createAndroidComposeRule<ComponentActivity>()

    /** Réglages demandés au clavier, champ après champ. */
    protected val claviers = mutableListOf<EditorInfo>()
    protected lateinit var services: Services
    protected lateinit var misesAJour: MisesAJour
    protected lateinit var guides: Guides
    protected val reseau = MutableStateFlow(true)
    protected val lecteur = FauxLecteur()

    /** Mêmes règles que l'application, en plus rapide. */
    protected open val rythme = Rythme(listOf(100, 200, 300), refusMs = 200)

    /** Nul : [lecteur] répond à la place d'une vraie vidéo. */
    protected open fun vraiLecteur(contexte: Context): Lecteur? = null

    protected var maintenant = System.currentTimeMillis()

    /** Heure vue par le guide des programmes. */
    protected var heureGuide = System.currentTimeMillis()

    /** Temps de lecture ajouté au vrai : une minute de film se regarde alors en un instant. */
    protected var regardeMs = 0L

    /** Temps écoulé depuis le démarrage de l'appareil, pour le code parental. */
    protected var depuisDemarrage = 1_000_000L

    /** Place libre sur l'appareil, pour préparer la recherche complète. */
    @Volatile
    protected var placeLibre = PLACE_LIBRE

    /** Réponse du faux sélecteur de fichiers. */
    protected var selecteur: () -> Any? = { null }
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ouverture by mutableIntStateOf(0)
    private var affiches by mutableStateOf(true)
    private val android by lazy { StateRestorationTester(regle) }

    /** Écrans modifiés depuis un autre fil que le principal : à deux sur le même, ils finissent par planter. */
    private val horsFil = ConcurrentLinkedQueue<Throwable>()
    private lateinit var garde: ObserverHandle

    @Before
    fun afficher() {
        val permis = setOf(Thread.currentThread(), Looper.getMainLooper().thread)
        garde =
            Snapshot.registerGlobalWriteObserver {
                val fil = Thread.currentThread()
                if (fil !in permis && fil.name != FIL_LIMITE) horsFil += Throwable("sur le fil ${fil.name}")
            }
        val logos = Logos(donnees)
        val telechargement = Telechargement(journal::noter, delais = Delais(5_000, 10_000))
        guides =
            Guides(donnees, telechargement, journal::noter, { reseau.value }, portee, { PLACE_LIBRE }) { maintenant }
        val gardien = Gardien(donnees::abonnement, journal::noter)
        val enregistreur =
            Enregistreur(
                donnees = donnees,
                gardien = gardien,
                enLigne = reseau,
                portee = portee,
                noter = journal::noter,
                // Le vrai service ne connaît que la vraie application : il a ses propres essais.
                veiller = { true },
                dossiers = { dossiersApp(contexte) },
                rythme = rythme,
            )
        val catalogues = Catalogues(donnees, telechargement, journal::noter, { reseau.value }, portee)
        misesAJour = MisesAJour(donnees, importateur, portee, guides, catalogues) { maintenant }
        services =
            Services(
                donnees = donnees,
                parental = Parental(donnees) { depuisDemarrage },
                importateur = importateur,
                misesAJour = misesAJour,
                telephone = telephone(),
                logos = logos,
                guides = guides,
                sauvegardes =
                    Sauvegardes(
                        donnees = donnees,
                        importateur = importateur,
                        misesAJour = misesAJour,
                        guides = guides,
                        films = catalogues,
                        gardien = gardien,
                        enLigne = reseau,
                        portee = portee,
                        noter = journal::noter,
                        // Le minimum permis : la clé se calcule assez vite pour un émulateur.
                        iterations = 100_000,
                    ),
                films = catalogues,
                indexeur =
                    Indexeur(
                        donnees = donnees,
                        catalogues = catalogues,
                        occupe = gardien.occupe,
                        enLigne = reseau,
                        libre = { placeLibre },
                        portee = portee,
                        noter = journal::noter,
                        reposMs = 1_000,
                    ),
                affiches = Affiches(donnees),
                enLigne = reseau,
                compte = Comptes(donnees, journal::noter)::etat,
                rythme = rythme,
                gardien = gardien,
                enregistreur = enregistreur,
                lecteur = { vraiLecteur(it) ?: lecteur },
                horloge = { heureGuide },
                chrono = { SystemClock.elapsedRealtime() + regardeMs },
                journal = journal::lire,
            )
        // Comme l'application au départ : elle suit ensuite ce qui est à l'écran.
        services.indexeur.demarrer()
        android.setContent { if (affiches) key(ouverture) { Factices { AppZapea(services, "TEMOIN") } } }
    }

    /** Par défaut, la boucle locale : toujours joignable, même sans réseau. */
    protected open fun telephone(): Telephone {
        val page = PageTelephone { contexte.assets.open("telephone/$it") }
        return Telephone({ adressesTelephone }, page)
    }

    protected var adressesTelephone = listOf(InetAddress.getByName("127.0.0.1"))

    @After
    fun arreterLesTravaux() {
        // Les écrans d'abord : ils lisent la base, que la suite va fermer.
        affiches = false
        regle.waitForIdle()
        Thread.sleep(REQUETES_MS)
        finir(portee)
        garde.dispose()
        horsFil.firstOrNull()?.let { throw AssertionError("écran modifié hors du fil principal", it) }
    }

    /** Comme si Android avait fermé l'application derrière une autre : seul ce qu'il garde revient. */
    protected fun revenirApresFermetureParAndroid() {
        android.emulateSavedInstanceStateRestore()
        regle.waitForIdle()
    }

    /** Comme une nouvelle ouverture : aucun état d'écran n'est gardé. */
    protected fun rouvrirEcrans() {
        ouverture++
        regle.waitForIdle()
    }

    protected fun saisir(
        champ: String,
        texte: String,
    ) {
        regle.cliquer(champ)
        regle.attendre("$champ-saisie").performTextInput(texte)
        regle.waitForIdle()
        appuyer(KeyEvent.KEYCODE_BACK)
    }

    /** Comme une personne : attend que l'écran soit prêt à recevoir la touche. Entre deux écrans, elle se perdrait. */
    protected fun appuyer(
        touche: Int,
        fois: Int = 1,
    ) = repeat(fois) {
        try {
            regle.waitUntil(PRET_MS) { regle.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty() }
        } catch (_: ComposeTimeoutException) {
            // Écran sans rien à choisir : la touche part quand même.
        }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(touche)
        regle.waitForIdle()
    }

    /** Touche maintenue, avec ses répétitions, puis relâchée. */
    protected fun appuyerLong(touche: Int) {
        val clavier = InstrumentationRegistry.getInstrumentation()
        val debut = SystemClock.uptimeMillis()
        repeat(6) { n ->
            clavier.sendKeySync(KeyEvent(debut, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, touche, n))
            regle.waitForIdle()
        }
        clavier.sendKeySync(KeyEvent(debut, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, touche, 0))
        regle.waitForIdle()
    }

    /** Depuis n'importe quel écran du menu. */
    protected fun ouvrirChaines() {
        regle.attendre("ouvrir-chaines").performClick()
        regle.waitForIdle()
    }

    /** Boutons rangés dans « Plus », que la souris ouvre par un sixième rond. */
    private val dansPlus = setOf("suivante", "precedente", "derniere", "numero", "chercher", "options")

    /** Un bouton du bandeau. Il s'efface seul, parfois entre la recherche du bouton et le clic : on le rappelle. */
    protected fun commander(bouton: String) {
        var raison: AssertionError? = null
        repeat(3) {
            try {
                // « Plus » resté ouvert à la tentative d'avant : la vidéo n'est plus là pour être cliquée.
                if (!regle.onAllNodesPresent("panneau-plus")) {
                    regle.attendre("video").performClick()
                    if (bouton in dansPlus) regle.attendre("plus").performClick()
                }
                val noeud = regle.attendre(bouton)
                // Déjà visible, il n'y a rien à faire défiler.
                if (!noeud.isDisplayed()) noeud.performScrollTo()
                noeud.performClick()
                regle.waitForIdle()
                return
            } catch (e: AssertionError) {
                raison = e
                regle.waitForIdle()
            }
        }
        throw AssertionError("bouton $bouton introuvable dans le bandeau", raison)
    }

    protected fun verifierMessage(texte: Int) {
        regle.attendre("message").assertTextContains(regle.activity.getString(texte))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun Factices(contenu: @Composable () -> Unit) {
        val fichiers =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry =
                    object : ActivityResultRegistry() {
                        override fun <I, O> onLaunch(
                            requestCode: Int,
                            contract: ActivityResultContract<I, O>,
                            input: I,
                            options: ActivityOptionsCompat?,
                        ) {
                            dispatchResult(requestCode, selecteur())
                        }
                    }
            }
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides fichiers) {
            InterceptPlatformTextInput(
                interceptor = { demande, _ ->
                    claviers += EditorInfo().also { demande.createInputConnection(it) }
                    awaitCancellation()
                },
                content = contenu,
            )
        }
    }
}
