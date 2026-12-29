package app.zapea.tv

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.tv.enregistrement.AVIS_FIN
import app.zapea.tv.enregistrement.Fin
import app.zapea.tv.enregistrement.annoncerFin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** L'avis qui dit pourquoi un enregistrement s'est arrêté, sur une base à part. */
@RunWith(AndroidJUnit4::class)
class AvisDeFinTest : EssaiBase() {
    private val avis = contexte.getSystemService(NotificationManager::class.java)

    @Before
    fun permettre() {
        permettreLesAvis()
        avis.cancelAll()
    }

    @After
    fun effacer() = avis.cancelAll()

    private fun texte(): String? {
        val montre = avis.activeNotifications.firstOrNull { it.id == AVIS_FIN }?.notification
        return montre?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
    }

    private suspend fun annoncer(
        cause: CauseFin,
        gardee: Boolean = false,
    ) = annoncerFin(contexte, donnees, Fin(1, cause, gardee))

    private suspend fun attendre(voulu: String) {
        repeat(100) { if (texte() != voulu) delay(50) }
        assertEquals(voulu, texte())
    }

    @Test
    fun laRaisonEtCeQuiResteSeDisentSaufSiQuelquUnLADemande() =
        runBlocking {
            annoncer(CauseFin.ARRETE, gardee = true)
            delay(500)
            assertNull(texte())
            annoncer(CauseFin.SUPPORT, gardee = true)
            attendre(contexte.getString(R.string.fin_support) + " " + contexte.getString(R.string.enregistrement_garde))
            annoncer(CauseFin.PLACE)
            attendre(contexte.getString(R.string.fin_place))
        }

    /** Une base abîmée ou pleine : la raison se dit quand même, et la suivante aussi. */
    @Test
    fun uneBaseQuiNeRepondPlusNEmpecheAucuneRaison() =
        runBlocking {
            // La base ne naît qu'à la première lecture.
            donnees.listes()
            executer("DROP TABLE reglage")
            annoncer(CauseFin.PLACE)
            attendre(contexte.getString(R.string.fin_place))
            annoncer(CauseFin.CONNEXION)
            attendre(contexte.getString(R.string.fin_connexion))
        }
}
