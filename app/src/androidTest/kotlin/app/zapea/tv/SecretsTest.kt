package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecretsTest : EssaiBase() {
    @Test
    fun aucunIdentifiantNiAdresseNEstLisibleSurLAppareil() =
        runBlocking {
            val code = "FauxCode é${System.nanoTime()}"
            val serveur = "serveur-invente.invalid"
            val parametres = "?username=quelquun&password=$code"
            val adresse = "http://$serveur/live/quelquun/$code/1.ts"
            val m3u = donnees.ajouterListe("Ma liste", Acces.M3u("http://$serveur/get.php" + parametres))
            val xtream = donnees.ajouterListe("Mon compte", Acces.Xtream("http://$serveur", "quelquun", code))
            val chaine = ChaineImportee("Chaîne témoin visible", "Groupe", "m:1", "http://$serveur/1.ts", adresse)
            donnees.importer(m3u, sequenceOf(chaine))

            assertEquals(code, (donnees.acces(xtream) as Acces.Xtream).motDePasse)
            assertEquals(adresse, donnees.adresse(donnees.chaines(m3u, 0, 10).single().id))
            // Le nom, lui, est en clair : la recherche sait donc trouver ce qui est écrit.
            assertNotNull(trace(contexte, "Chaîne témoin visible"))
            verifierAucuneTrace(contexte, code, serveur, "quelquun")

            rouvrir()
            assertEquals(code, (donnees.acces(xtream) as Acces.Xtream).motDePasse)
        }
}
