package app.zapea.tv

import android.content.Context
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isDisplayed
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
import app.zapea.tv.lecture.Lecteur
import app.zapea.tv.listes.Comptes
import app.zapea.tv.listes.Logos
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.saisie.PageTelephone
import app.zapea.tv.saisie.Telephone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Before
import org.junit.Rule
import java.net.InetAddress

/** Temps laissé aux lectures de la base commencées par un écran qui vient de se fermer. */
private const val REQUETES_MS = 200L

/** L'application entière, sur une base neuve et un faux fournisseur, avec un clavier et un sélecteur factices. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
abstract class EssaiEcrans : EssaiListes() {
    /**
     * Les effets des écrans passent par une file, comme dans l'application. Par défaut, l'outil d'essai les exécute
     * sur le fil qui les réveille, base comprise : l'affichage plante alors environ une fois sur sept sous Android 7.1.
     */
    @get:Rule
    val regle = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())

    /** Réglages demandés au clavier, champ après champ. */
    protected val claviers = mutableListOf<EditorInfo>()
    protected lateinit var services: Services
    protected lateinit var misesAJour: MisesAJour
    protected val reseau = MutableStateFlow(true)
    protected val lecteur = FauxLecteur()

    /** Mêmes règles que l'application, en plus rapide. */
    protected open val rythme = Rythme(listOf(100, 200, 300), refusMs = 200)

    /** Nul : [lecteur] répond à la place d'une vraie vidéo. */
    protected open fun vraiLecteur(contexte: Context): Lecteur? = null

    protected var maintenant = System.currentTimeMillis()

    /** Temps écoulé depuis le démarrage de l'appareil, pour le code parental. */
    protected var depuisDemarrage = 1_000_000L

    /** Réponse du faux sélecteur de fichiers. */
    protected var selecteur: () -> Any? = { null }
    private val portee = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var ouverture by mutableIntStateOf(0)
    private var affiches by mutableStateOf(true)

    @Before
    fun afficher() {
        misesAJour = MisesAJour(donnees, importateur, portee) { maintenant }
        val logos = Logos(donnees)
        services =
            Services(
                donnees = donnees,
                parental = Parental(donnees) { depuisDemarrage },
                importateur = importateur,
                misesAJour = misesAJour,
                telephone = telephone(),
                logos = logos,
                enLigne = reseau,
                compte = Comptes(donnees, journal::noter)::etat,
                rythme = rythme,
                lecteur = { vraiLecteur(it) ?: lecteur },
            )
        regle.setContent { if (affiches) key(ouverture) { Factices { AppZapea(services, "TEMOIN") } } }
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

    protected fun appuyer(
        touche: Int,
        fois: Int = 1,
    ) = repeat(fois) {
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

    /** Un bouton du bandeau. Il s'efface seul, parfois entre la recherche du bouton et le clic : on le rappelle. */
    protected fun commander(bouton: String) {
        var raison: AssertionError? = null
        repeat(3) {
            try {
                regle.attendre("video").performClick()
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
