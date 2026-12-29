package app.zapea.tv.ecrans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.tv.R
import app.zapea.tv.donnees.Titre
import kotlinx.coroutines.launch

private val LARGEUR = 340.dp

/** Actions d'une affiche, sans passer par sa fiche. Un verrou posé pendant ce temps ferme le panneau, et son nom. */
@Composable
internal fun PanneauTitre(
    titre: Titre,
    services: Services,
    ouvrirLaFiche: () -> Unit,
    fini: () -> Unit,
) {
    val donnees = services.donnees
    val portee = rememberPortee()
    val marquages by donnees.marquages.observer()
    val changements by donnees.films.changements.observer()
    Effet(marquages, changements) { if (donnees.films.ferme(titre.liste, titre.trace)) fini() }
    // Lu avant d'être montré : le bouton ne change pas de nom sous le doigt.
    val favori by rememberLu<Boolean?>(null, titre) { value = donnees.favoris.est(titre) }
    val selection = rememberSelection("action-favori")
    val pret = favori != null
    Effet(pret) { if (pret) selection.viser("action-favori") }
    Panneau(Modifier.width(LARGEUR)) {
        TitreDePanneau(titre.enClair(), Modifier.testTag("actions-titre"))
        val large = Modifier.fillMaxWidth()
        Column(Modifier.testTag("actions"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            favori?.let { oui ->
                val texte = if (oui) R.string.favori_retirer else R.string.favori_ajouter
                Bouton(stringResource(texte), selection.de("action-favori").then(large)) {
                    portee.launch {
                        if (oui) donnees.favoris.retirer(titre) else donnees.favoris.poser(titre)
                        fini()
                    }
                }
            }
            val fiche = selection.de("action-fiche").then(large)
            Bouton(stringResource(R.string.voir_la_fiche), fiche, action = ouvrirLaFiche)
            Bouton(stringResource(R.string.annuler), selection.de("action-annuler").then(large), action = fini)
        }
    }
}
