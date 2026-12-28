package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.essai.FluxFabrique
import app.zapea.coeur.essai.guideXmltv
import app.zapea.coeur.guide.Cadre
import app.zapea.coeur.guide.Connues
import app.zapea.coeur.guide.JOUR_MS
import app.zapea.coeur.guide.LecteurXmltv
import app.zapea.coeur.guide.Sens
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.ecrans.Etendue
import app.zapea.tv.ecrans.SourceGuideBase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** La vraie base, avec autant de chaînes qu'un vrai fournisseur. */
@RunWith(AndroidJUnit4::class)
class GuideBaseDureeTest : EssaiBase() {
    @Test
    fun soixanteMilleChainesSeParcourentSansAttendre() =
        runBlocking {
            val depart = System.currentTimeMillis() / 1_800_000 * 1_800_000
            val liste = donnees.ajouterListe("Grande", Acces.Fichier)
            val chaines =
                (0 until 60_000).asSequence().map {
                    ChaineImportee("C$it", "G${it / 67}", "m:|$it", "r$it", "a", it, tvg = "t${it % 1_000}")
                }
            donnees.importer(liste, chaines) { InfosListe() }
            val guide = donnees.guides.ajouter("http://x.invalid/g")
            val flux = FluxFabrique(guideXmltv(List(1_000) { "t$it" }, depart - JOUR_MS, 48))
            val lecteur = LecteurXmltv(flux, Connues(donnees.guides.connues(null), depart))
            val nombre = donnees.guides.importer(guide, 100_000_000, lecteur.programmes(), lecteur::bilan)
            assertTrue("$nombre", nombre > 40_000)

            val cadre = Cadre(depart - JOUR_MS, depart + JOUR_MS)
            val source = SourceGuideBase(donnees, Etendue(liste, null), 60_000, "")
            var position = cadre.ouvrir(60_000, 30_000, depart)
            source.charger(position, cadre)
            assertEquals("Émission 24 de t0", cadre.caseChoisie(source, position).programme!!.titre)
            val durees = mutableListOf<Long>()
            repeat(120) {
                position = cadre.deplacer(source, position, if (it % 10 == 9) Sens.DROITE else Sens.BAS)
                val debut = System.nanoTime()
                source.charger(position, cadre)
                durees += (System.nanoTime() - debut) / 1_000_000
            }
            val chaine = source.chaine(position.ligne)!!
            val debut = System.nanoTime()
            assertTrue(donnees.guides.fiche(chaine.id, depart).actuel != null)
            val fiche = (System.nanoTime() - debut) / 1_000_000
            assertTrue("fiche $fiche ms, lectures ${durees.sortedDescending().take(5)}", fiche <= 200)
            assertTrue("lectures ${durees.sortedDescending().take(5)}", durees.count { it > 200 } <= 2)
        }
}
