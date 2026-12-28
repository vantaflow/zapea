package app.zapea.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.Sorte
import app.zapea.coeur.listes.TitreImporte
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Relecture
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
            val chaine =
                ChaineImportee(
                    nom = "Chaîne témoin visible",
                    groupe = "Groupe",
                    cle = "m:1",
                    repere = "$serveur/1?",
                    adresse = adresse,
                    logo = "http://$serveur/$code.png",
                    relecture = Relecture("append", 3, "http://$serveur/$code/{utc}"),
                )
            val infos = InfosListe(listOf("http://$serveur/$code.xml"), "Europe/Paris")
            donnees.importer(m3u, sequenceOf(chaine)) { infos }

            val film =
                TitreImporte(
                    cle = "m:|Film",
                    nom = "Film témoin visible",
                    affiche = "http://$serveur/$code.jpg",
                    repere = "$serveur/film?",
                    adresse = "http://$serveur/movie/quelquun/$code/1.mkv",
                )
            donnees.films.remplacerM3u(m3u, listOf(film), 0)
            donnees.films.ranger(xtream, Sorte.FILM, mapOf("5" to "Drames"))
            val drames = donnees.films.categories(xtream, Sorte.FILM).single()
            val affiche = "http://$serveur/$code-2.jpg"
            donnees.films.remplir(drames.id, sequenceOf(TitreImporte("f:1", "Autre film", affiche = affiche)))

            assertEquals(code, (donnees.acces(xtream) as Acces.Xtream).motDePasse)
            assertEquals(adresse, donnees.adresse(donnees.chaines(m3u, 0, 10).single().id))
            // Le nom, lui, est en clair : la recherche sait donc trouver ce qui est écrit.
            assertNotNull(trace(contexte, "Chaîne témoin visible"))
            assertNotNull(trace(contexte, "Film témoin visible"))
            verifierAucuneTrace(contexte, code, serveur, "quelquun")

            rouvrir()
            assertEquals(code, (donnees.acces(xtream) as Acces.Xtream).motDePasse)
        }
}
