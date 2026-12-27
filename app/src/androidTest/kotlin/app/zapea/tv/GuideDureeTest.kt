package app.zapea.tv

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.essai.sensDuParcours
import app.zapea.tv.ecrans.GrilleGuide
import app.zapea.tv.essai.DEPLACEMENTS
import app.zapea.tv.essai.GuideMesure
import app.zapea.tv.essai.MesuresGuide
import app.zapea.tv.essai.UNE_MINUTE
import app.zapea.tv.essai.etatFabrique
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Sans la règle de test Compose, qui remplacerait l'horloge et fausserait les mesures. */
@RunWith(AndroidJUnit4::class)
class GuideDureeTest {
    private val etat = etatFabrique()
    private val mesures = MesuresGuide()
    private val outils = InstrumentationRegistry.getInstrumentation()
    private lateinit var scene: ActivityScenario<MainActivity>

    @Before
    fun ouvrir() {
        scene = ActivityScenario.launch(MainActivity::class.java)
        scene.onActivity {
            it.setContent {
                GuideMesure(etat, mesures)
                val ecoute =
                    Modifier.onPreviewKeyEvent { touche ->
                        mesures.appui(touche.nativeKeyEvent.eventTime, etat.position)
                        false
                    }
                GrilleGuide(etat, ecoute.fillMaxSize())
            }
        }
        images(10)
    }

    @After
    fun fermer() = scene.close()

    private fun images(nombre: Int) = runBlocking(Dispatchers.Main) { repeat(nombre) { awaitFrame() } }

    /** Garde-fou large : un émulateur ne prouve pas les 0,2 s, réservées à la box. */
    @Test
    fun soixanteAppuisRestentLoinDUnGrosRalentissement() {
        repeat(60) {
            outils.sendKeyDownUpSync(if (it % 3 == 2) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN)
            images(2)
        }
        assertEquals(40, etat.position.ligne)
        assertTrue("médiane : ${mesures.mediane} ms sur ${mesures.nombre}", mesures.nombre >= 50)
        assertTrue("médiane : ${mesures.mediane} ms", mesures.mediane < 500)
    }

    @Test
    fun sixMilleDeplacementsNeRemplissentPasLaMemoire() {
        val pas = 5
        repeat(DEPLACEMENTS / pas) { tour ->
            runBlocking(Dispatchers.Main) {
                repeat(pas) { etat.deplacer(sensDuParcours(tour * pas + it)) }
                awaitFrame()
            }
            if ((tour + 1) * pas % UNE_MINUTE == 0) mesures.releverMemoire()
        }
        assertTrue("mémoire : +${mesures.hausseMemoire} %", mesures.hausseMemoire < 20)
        assertEquals(Lifecycle.State.RESUMED, scene.state)
        assertTrue("trop peu de chaînes parcourues", etat.position.ligne > 1_000)
    }
}
