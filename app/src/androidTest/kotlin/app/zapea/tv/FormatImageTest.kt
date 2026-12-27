package app.zapea.tv

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Chaine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FormatImageTest : EssaiEcrans() {
    private fun chaine(
        nom: String,
        adresse: String?,
        cle: String = "m:|$nom",
    ) = ChaineImportee(nom, "G", cle, adresse, adresse)

    private suspend fun importer(
        liste: Long,
        vararg chaines: ChaineImportee,
    ) = donnees.importer(liste, chaines.asSequence()) { InfosListe() }

    private suspend fun lue(
        liste: Long,
        nom: String,
    ): Chaine = donnees.chaines(liste, 0, 9).first { it.nom == nom }

    private suspend fun format(
        liste: Long,
        nom: String,
    ) = donnees.formatImage(lue(liste, nom).id)

    @Test
    fun leFormatSuitSaChaineEtElleSeule() =
        runBlocking {
            val liste = donnees.ajouterListe("Liste", Acces.Fichier)
            importer(liste, chaine("A", "a:1"), chaine("B", "a:2"))
            donnees.reglerFormat(lue(liste, "A").id, FormatImage.REMPLI)
            donnees.reglerFormat(lue(liste, "A").id, FormatImage.ZOOM)
            rouvrir()
            assertEquals(FormatImage.ZOOM, format(liste, "A"))
            assertEquals(FormatImage.AJUSTE, format(liste, "B"))

            // Renommée, puis adresse changée.
            importer(liste, chaine("B", "a:2"), chaine("A2", "a:1"))
            assertEquals(FormatImage.ZOOM, format(liste, "A2"))
            importer(liste, chaine("A2", "a:9"), chaine("B", "a:2"))
            assertEquals(FormatImage.ZOOM, format(liste, "A2"))
            assertEquals(FormatImage.AJUSTE, format(liste, "B"))

            donnees.reglerFormat(lue(liste, "A2").id, FormatImage.AJUSTE)
            assertEquals(FormatImage.AJUSTE, format(liste, "A2"))
        }

    @Test
    fun unCompteXtreamGardeAussiSonFormat() =
        runBlocking {
            val liste = donnees.ajouterListe("Liste", Acces.Xtream("x.invalid", "a", "b"))
            importer(liste, chaine("A", null, "x:1"), chaine("B", null, "x:2"))
            donnees.reglerFormat(lue(liste, "A").id, FormatImage.ZOOM)
            importer(liste, chaine("Autre nom", null, "x:1"), chaine("B", null, "x:2"))
            assertEquals(FormatImage.ZOOM, format(liste, "Autre nom"))
            assertEquals(FormatImage.AJUSTE, format(liste, "B"))
        }

    @Test
    fun leZoomSeChoisitALEcranEtResteApresUneReouverture() {
        val liste =
            runBlocking {
                donnees.regler("droits_acceptes", "oui")
                val nouvelle = donnees.ajouterListe("Liste", Acces.Fichier)
                importer(nouvelle, chaine("A", "a:1"), chaine("B", "a:2"))
                nouvelle
            }
        rouvrirEcrans()
        regle.attendre("chaine-choisi").performClick()
        regle.attendre("video").performClick()
        regle.cliquer("reglages")
        regle.attendre("image-ajuste").assertIsFocused()

        // La liste a été mise à jour pendant la lecture : le choix ne doit pas se perdre.
        runBlocking { importer(liste, chaine("A", "a:1"), chaine("B", "a:2")) }
        appuyer(KeyEvent.KEYCODE_DPAD_DOWN, fois = 2)
        regle.attendre("image-zoom").assertIsFocused()
        appuyer(KeyEvent.KEYCODE_DPAD_CENTER)
        verifierZoom()
        appuyer(KeyEvent.KEYCODE_BACK)
        regle.attendre("video")
        regle.waitUntil(20_000) { runBlocking { format(liste, "A") } == FormatImage.ZOOM }

        rouvrirEcrans()
        regle.attendre("video").performClick()
        regle.cliquer("reglages")
        verifierZoom()
        appuyer(KeyEvent.KEYCODE_BACK)
        appuyer(KeyEvent.KEYCODE_DPAD_UP)
        regle.waitUntil(20_000) { lecteur.ouvertes.last() == "a:2" }
        regle.attendre("video").performClick()
        regle.cliquer("reglages")
        val ajuste = regle.activity.getString(R.string.format_ajuste)
        regle.attendre("image-ajuste").assertTextContains(regle.activity.getString(R.string.choix_actif, ajuste))
    }

    private fun verifierZoom() {
        val zoom = regle.activity.getString(R.string.format_zoom)
        regle.waitForIdle()
        regle.onNodeWithTag("image-zoom").assertTextContains(regle.activity.getString(R.string.choix_actif, zoom))
    }
}
