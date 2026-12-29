package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zapea.coeur.listes.CauseEchec
import app.zapea.tv.R
import app.zapea.tv.listes.EtatIndex
import app.zapea.tv.listes.Marche
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.NumberFormat

/** Début du nom de chaque bouton de la bande. */
internal const val INDEX = "index-"
private const val PREPARER = "${INDEX}preparer"
private const val COMMENCER = "${INDEX}commencer"
private const val ANNULER = "${INDEX}annuler"
private const val ARRETER = "${INDEX}arreter"

/** Le temps que la préparation parte : le bouton ne revient pas à son ancien nom entre-temps. */
private const val DEPART_MS = 2_000L

/**
 * Où en est la recherche dans tout le catalogue, et de quoi la préparer, l'arrêter ou la reprendre. Avant de commencer,
 * ce que cela coûte est dit. L'écran reste allumé pendant ce temps : sa mise en veille l'arrêterait.
 */
@Composable
internal fun BandeIndex(
    services: Services,
    selection: Selection,
) {
    val indexeur = services.indexeur
    val films = services.donnees.films
    val portee = rememberPortee()
    val etat by indexeur.etat.observer()
    val catalogue by films.changements.observer()
    var confirmer by remember { mutableStateOf(false) }
    Effet(catalogue) { indexeur.relire() }
    val enMarche = etat.marche != Marche.ARRETEE
    val bouton =
        when {
            enMarche -> ARRETER
            confirmer -> COMMENCER
            else -> PREPARER
        }
    // Le bouton choisi vient d'en devenir un autre : la sélection le suit.
    Effet(bouton) { if (selection.courant.startsWith(INDEX)) selection.viser(bouton) }
    if (etat.marche == Marche.EN_COURS) EcranAllume()

    val lancer: () -> Unit = {
        portee.launch {
            indexeur.preparer()
            withTimeoutOrNull(DEPART_MS) { indexeur.etat.first { it.marche != Marche.ARRETEE || it.cause != null } }
            confirmer = false
        }
    }
    val agir: () -> Unit = {
        when {
            enMarche -> portee.launch { indexeur.arreter() }
            // Le coût a déjà été dit, et une partie est faite.
            etat.complet || etat.interrompue || etat.cause != null || etat.illisibles -> lancer()
            else -> confirmer = true
        }
    }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = LesMesures.contour)
                .clip(Forme)
                .background(LesCouleurs.panneau)
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("index-bande"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val sien: @Composable () -> Unit = {
            key(bouton) { Bouton(stringResource(etat.action()), selection.de(bouton), taille = 15, action = agir) }
        }
        if (confirmer && !enMarche) {
            Texte(
                stringResource(R.string.index_avant),
                Modifier.padding(start = 3.dp, top = 4.dp).testTag("index-avant"),
                taille = 16,
                couleur = LesCouleurs.texteDoux,
                interligne = 1.35f,
            )
            Boutons {
                val commencer = stringResource(R.string.index_commencer)
                Bouton(commencer, selection.de(COMMENCER), 16, principal = true, action = lancer)
                Bouton(stringResource(R.string.annuler), selection.de(ANNULER), 16) { confirmer = false }
            }
        } else if (LesMesures.large) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Avancement(etat, Modifier.weight(1f))
                sien()
            }
        } else {
            Avancement(etat, Modifier)
            sien()
        }
    }
}

/** Ce qui se dit de la préparation, et une barre pendant qu'elle avance. */
@Composable
private fun Avancement(
    etat: EtatIndex,
    modifier: Modifier,
) {
    Column(modifier.padding(start = 3.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Texte(etat.enClair(), Modifier.testTag("index-etat"), taille = 15, lignes = 3, couleur = LesCouleurs.texteDoux)
        if (etat.marche != Marche.ARRETEE && etat.categories > 0) {
            Barre(etat.faites.toFloat() / etat.categories)
        }
    }
}

/** Tout a été lu, sauf ce que le fournisseur n'a pas su donner. */
private val EtatIndex.illisibles: Boolean
    get() = marche == Marche.ARRETEE && cause == null && sautees > 0 && connues + sautees >= categories

private fun EtatIndex.action(): Int =
    when {
        marche != Marche.ARRETEE -> R.string.suite_arreter
        cause == CauseEchec.ENREGISTREMENT || illisibles -> R.string.reessayer
        complet -> R.string.mettre_a_jour
        interrompue -> R.string.index_reprendre
        else -> R.string.index_preparer
    }

@Composable
private fun EtatIndex.enClair(): String =
    when {
        marche == Marche.EN_COURS && categories == 0 -> stringResource(R.string.chargement)
        marche == Marche.EN_COURS -> stringResource(R.string.index_avance, faites, categories)
        marche == Marche.EN_PAUSE -> stringResource(R.string.index_pause, faites, categories)
        marche == Marche.HORS_LIGNE -> stringResource(R.string.index_attente, faites, categories)
        cause == CauseEchec.ENREGISTREMENT -> stringResource(R.string.index_place)
        illisibles -> stringResource(R.string.index_sauf, sautees)
        complet -> avecCause(stringResource(R.string.index_complete, jour(date ?: 0), titres.enClair()))
        interrompue -> avecCause(stringResource(R.string.index_avance, connues, categories))
        categories == 0 -> stringResource(R.string.index_limite_vide)
        else -> stringResource(R.string.index_limite, connues, categories)
    }

@Composable
private fun EtatIndex.avecCause(texte: String): String =
    cause?.let { stringResource(R.string.etat_echec_cause, texte, stringResource(texteEchecFilms(it))) } ?: texte

/** « 237 743 », ou « 237,743 ». */
@Composable
private fun Int.enClair(): String = NumberFormat.getIntegerInstance(langueCourante()).format(this)
