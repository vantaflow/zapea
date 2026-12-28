package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.lecture.Numero
import app.zapea.tv.R
import app.zapea.tv.donnees.Liste
import app.zapea.tv.lecture.Regard

/** Actions possibles pendant la lecture, pour la télécommande comme pour la souris. */
class Commandes(
    val zapper: (suivante: Boolean) -> Unit,
    val derniereVue: () -> Unit,
    val numero: () -> Unit,
    val sonEtImage: () -> Unit,
    val options: () -> Unit,
    val guide: () -> Unit,
    val recherche: () -> Unit,
    val liste: () -> Unit,
)

@Composable
internal fun Bandeau(
    titre: String,
    fiche: Fiche?,
    verrouillee: Boolean,
    selection: Selection,
    commandes: Commandes?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(FondVoile)
                .padding(horizontal = 48.dp, vertical = 20.dp)
                .testTag("bandeau"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Texte(titre, taille = 26)
        FicheProgramme(fiche, verrouillee, lignes = 2)
        if (commandes != null) {
            Boutons {
                Bouton(stringResource(R.string.suivante), selection.de("suivante")) { commandes.zapper(true) }
                Bouton(stringResource(R.string.precedente), selection.de("precedente")) { commandes.zapper(false) }
                Bouton(stringResource(R.string.derniere_vue), selection.de("derniere"), action = commandes.derniereVue)
                Bouton(stringResource(R.string.numero), selection.de("numero"), action = commandes.numero)
                Bouton(stringResource(R.string.son_et_image), selection.de("reglages"), action = commandes.sonEtImage)
                Bouton(stringResource(R.string.chaines_titre), selection.de("liste"), action = commandes.liste)
                Bouton(stringResource(R.string.guide_titre), selection.de("guide"), action = commandes.guide)
                Bouton(stringResource(R.string.recherche), selection.de("chercher"), action = commandes.recherche)
                Bouton(stringResource(R.string.options), selection.de("options"), action = commandes.options)
            }
        }
    }
}

/** Pour les télécommandes sans chiffres. */
@Composable
internal fun Pave(
    numero: Numero,
    selection: Selection,
    changer: (Numero) -> Unit,
    fermer: () -> Unit,
    valider: () -> Unit,
) {
    Column(
        modifier = Modifier.background(FondVoile).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Texte(numero.chiffres.ifEmpty { "–" }, Modifier.testTag("numero-tape"), taille = 32)
        (1..9).chunked(3).forEach { ligne ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ligne.forEach { c -> Bouton("$c", selection.de("chiffre-$c")) { changer(numero.ajouter(c)) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Bouton(stringResource(R.string.effacer), selection.de("effacer")) { changer(numero.effacer()) }
            Bouton("0", selection.de("chiffre-0")) { changer(numero.ajouter(0)) }
            Bouton(stringResource(R.string.valider), selection.de("valider"), action = valider)
        }
        Bouton(stringResource(R.string.retour), selection.de("fermer"), action = fermer)
    }
}

@Composable
internal fun Choix(
    numero: Int,
    regards: List<Regard>,
    listes: List<Liste>,
    selection: Selection,
    fermer: () -> Unit,
    choisir: (Regard) -> Unit,
) {
    Column(
        modifier = Modifier.background(FondVoile).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Texte(stringResource(R.string.numero_double, numero), taille = 22)
        regards.forEachIndexed { i, regard ->
            val chaine = regard.chaine
            val liste = listes.firstOrNull { it.id == chaine.liste }?.nom.orEmpty()
            val texte = stringResource(R.string.choix_chaine, chaine.titre(), chaine.groupe, liste)
            Bouton(texte, selection.de("choix-$i")) { choisir(regard) }
        }
        Bouton(stringResource(R.string.retour), selection.de("fermer"), action = fermer)
    }
}
