package app.zapea.tv.ecrans

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.guide.repere
import app.zapea.coeur.lecture.Numero
import app.zapea.tv.R
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Liste
import app.zapea.tv.lecture.Regard
import java.util.TimeZone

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
    val favori: () -> Unit,
    val depuisLeDebut: (Programme) -> Unit,
    /** Tout ce que le bandeau ne montre pas. Vrai si la touche OK est encore maintenue. */
    val plus: (clavier: Boolean) -> Unit,
)

/** Bouton rond du bandeau. [nom] sert à la sélection. */
internal class ActionRonde(
    val nom: String,
    val icone: Icone,
    val texte: Int,
    val plein: Boolean = false,
    val action: () -> Unit,
)

/** Petite ligne, puis titre ; nul : pas encore lu. [nomTitre] sert aux essais. */
@Immutable
internal class TexteBandeau(
    val dessus: String?,
    val titre: String?,
    val nomTitre: String,
)

/**
 * Bandeau d'une seule ligne, dans le quart bas : en direct, pendant une relecture et pendant un film. [tuile] : logo
 * ou affiche, à cette hauteur. [selection] nulle : rien à choisir, il ne fait qu'informer. [plus] : ouvre le reste, nul
 * s'il n'y en a pas. À la télécommande, c'est un appui long sur OK ; à la [souris], un bouton s'ajoute. [suite] : la
 * ligne du dessous.
 */
@Composable
internal fun BoxScope.CadreBandeau(
    nom: String,
    tuile: @Composable (Dp) -> Unit,
    textes: TexteBandeau,
    actions: List<ActionRonde>,
    selection: Selection?,
    souris: Boolean,
    plus: (() -> Unit)?,
    suite: @Composable RowScope.() -> Unit,
) {
    val mesures = LesMesures
    VoileDuBandeau()
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .testTag(nom)
            .padding(start = mesures.marge, end = mesures.marge - mesures.contour, bottom = mesures.haut),
    ) {
        val bouton = plus?.takeIf { souris }?.let { ActionRonde("plus", Icone.PLUS, R.string.plus, action = it) }
        val ronds: @Composable () -> Unit = {
            if (selection != null) Ronds(actions + listOfNotNull(bouton), selection, direPlus = plus != null && !souris)
        }
        if (mesures.large) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
                EnTete(tuile, textes, 48.dp)
                ronds()
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { EnTete(tuile, textes, 40.dp) }
            ronds()
        }
        Row(
            modifier = Modifier.padding(top = if (mesures.large) 11.dp else 4.dp, end = mesures.contour).height(18.dp),
            horizontalArrangement = Arrangement.spacedBy(13.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = suite,
        )
    }
}

/** Assez sombre sous les textes pour une image toute blanche, et fondu au-dessus : elle reste visible. */
@Composable
private fun VoileDuBandeau() {
    val fond = LesCouleurs.fond
    Spacer(
        Modifier.fillMaxSize().calque().drawWithCache {
            val voile = Brush.verticalGradient(*SOUS_LE_BANDEAU.couleurs(fond))
            onDrawBehind { drawRect(voile) }
        },
    )
}

@Composable
private fun RowScope.EnTete(
    tuile: @Composable (Dp) -> Unit,
    textes: TexteBandeau,
    cote: Dp,
) {
    tuile(cote)
    Column(Modifier.weight(1f).height(cote), verticalArrangement = Arrangement.Center) {
        val dessus = textes.dessus
        if (dessus != null) {
            Texte(dessus, Modifier.testTag("bandeau-dessus"), 14, lignes = 1, couleur = LesCouleurs.texteDoux)
        }
        val titre = textes.titre.orEmpty()
        val taille = if (LesMesures.large) 26 else 20
        Texte(titre, Modifier.testTag(textes.nomTitre), taille, lignes = 1, gras = true, interligne = 1.12f)
    }
}

/** Les boutons, et au-dessus le nom de celui qui est choisi. */
@Composable
private fun Ronds(
    actions: List<ActionRonde>,
    selection: Selection,
    direPlus: Boolean,
) {
    val rang = actions.indexOfFirst { it.nom == selection.courant }
    Column(Modifier.width(IntrinsicSize.Max)) {
        val penche = if (rang < 0 || actions.size < 2) 0f else 2f * rang / (actions.size - 1) - 1f
        Box(Modifier.fillMaxWidth().height(26.dp), contentAlignment = BiasAlignment(penche, -1f)) {
            val choisie = actions.getOrNull(rang)
            if (choisie != null) {
                val nom = stringResource(choisie.texte)
                val texte = if (direPlus) stringResource(R.string.et_plus, nom) else nom
                val muet = Modifier.testTag("bandeau-nom").semantics { hideFromAccessibility() }
                Box(Modifier.clip(FormeRonde).background(LesCouleurs.panneau).padding(horizontal = 10.dp)) {
                    Texte(texte, muet, taille = 13, lignes = 1, interligne = 1.6f)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            actions.forEach {
                // « Depuis le début » arrive avec le programme : la sélection ne doit pas glisser d'un bouton.
                key(it.nom) {
                    BoutonRond(
                        icone = it.icone,
                        nom = stringResource(it.texte),
                        modifier = selection.de(it.nom),
                        surImage = true,
                        plein = it.plein,
                        action = it.action,
                    )
                }
            }
        }
    }
}

/** En direct : la chaîne, ce qui y passe, où il en est, et la suite. [fiche] nulle : pas encore lue. */
@Composable
internal fun BoxScope.Bandeau(
    chaine: Chaine,
    fiche: Fiche?,
    services: Services,
    commandes: Commandes,
    selection: Selection?,
    souris: Boolean,
) {
    val maintenant = rememberMaintenant(services.horloge)
    val passe = fiche?.actuel?.programme
    val textes =
        when {
            passe != null -> TexteBandeau(chaine.numerote(), passe.titre, "fiche-titre")
            fiche == null -> TexteBandeau(chaine.numerote(), null, "fiche-titre")
            else -> TexteBandeau(sansProgramme(chaine), chaine.nomLisible(), "bandeau-chaine")
        }
    val aRevoir = passe?.takeIf { chaine.peutReprendre(it, maintenant) }
    val favori = if (chaine.favorite) R.string.favori_retirer else R.string.favori_ajouter
    val actions =
        listOfNotNull(
            ActionRonde("liste", Icone.LISTE, R.string.chaines_titre, action = commandes.liste),
            ActionRonde("guide", Icone.GUIDE, R.string.guide_titre, action = commandes.guide),
            aRevoir?.let {
                ActionRonde("depuis-debut", Icone.DEPUIS_LE_DEBUT, R.string.depuis_le_debut) {
                    commandes.depuisLeDebut(it)
                }
            },
            ActionRonde("reglages", Icone.SON, R.string.son_et_image, action = commandes.sonEtImage),
            ActionRonde("favori", Icone.FAVORI, favori, plein = chaine.favorite, action = commandes.favori),
        )
    val plus = { commandes.plus(false) }
    val logo: @Composable (Dp) -> Unit = { Tuile(chaine.nom, rememberLogo(chaine, services.logos), it) }
    CadreBandeau("bandeau", logo, textes, actions, selection, souris, plus) {
        Suite(passe, fiche?.suivant, maintenant)
    }
}

@Composable
private fun sansProgramme(chaine: Chaine): String {
    val masque = chaine.verrouillee && chaine.nom.isEmpty()
    val texte = stringResource(if (masque) R.string.programme_masque else R.string.guide_non_communique)
    return chaine.numero?.let { stringResource(R.string.chaine_point, it, texte) } ?: texte
}

@Composable
private fun RowScope.Suite(
    passe: Programme?,
    suivant: Programme?,
    maintenant: Long,
) {
    val fuseau = TimeZone.getDefault()
    val doux = LesCouleurs.texteDoux
    if (passe != null) {
        Texte(repere(passe.debut, fuseau), taille = 14, lignes = 1)
        Barre(passe.part(maintenant), Modifier.weight(1f), hauteur = 5.dp)
        Texte(repere(passe.fin, fuseau), taille = 14, lignes = 1)
        if (suivant != null) {
            val texte = stringResource(R.string.ensuite, suivant.titre)
            val large = if (LesMesures.large) 300.dp else 150.dp
            Texte(texte, Modifier.testTag("fiche-suivant").widthIn(max = large), 14, lignes = 1, couleur = doux)
        }
    } else if (suivant != null) {
        val texte = stringResource(R.string.guide_ensuite, repere(suivant.debut, fuseau), suivant.titre)
        Texte(texte, Modifier.testTag("fiche-suivant"), taille = 14, lignes = 1, couleur = doux)
    }
}

/** Ce que le bandeau ne montre pas. [enRevue] : la liste et le guide y sont aussi, car Gauche y recule. */
@Composable
internal fun BoxScope.PanneauPlus(
    titre: String,
    enRevue: Boolean,
    commandes: Commandes,
    fermer: () -> Unit,
) {
    val selection = rememberSelection("suivante")
    val actions =
        listOfNotNull(
            ActionPlus("suivante", R.string.suivante) { commandes.zapper(true) },
            ActionPlus("precedente", R.string.precedente) { commandes.zapper(false) },
            ActionPlus("derniere", R.string.derniere_vue, commandes.derniereVue),
            ActionPlus("numero", R.string.numero, commandes.numero),
            ActionPlus("liste", R.string.chaines_titre, commandes.liste).takeIf { enRevue },
            ActionPlus("guide", R.string.guide_titre, commandes.guide).takeIf { enRevue },
            ActionPlus("chercher", R.string.recherche, commandes.recherche),
            ActionPlus("options", R.string.options, commandes.options),
            ActionPlus("fermer", R.string.fermer, fermer),
        )
    Panneau(aDroite(LesMesures).width(280.dp).testTag("panneau-plus"), rememberScrollState()) {
        TitreDePanneau(titre)
        actions.forEach {
            Bouton(stringResource(it.texte), selection.de(it.nom).fillMaxWidth(), action = it.action)
        }
    }
}

private class ActionPlus(
    val nom: String,
    val texte: Int,
    val action: () -> Unit,
)

/** Pour les télécommandes sans chiffres. */
@Composable
internal fun BoxScope.Pave(
    numero: Numero,
    selection: Selection,
    changer: (Numero) -> Unit,
    fermer: () -> Unit,
    valider: () -> Unit,
) {
    Panneau(aDroite(LesMesures)) {
        Column(Modifier.width(LARGEUR_PAVE), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val lu = Modifier.fillMaxWidth().testTag("numero-tape")
            Texte(numero.chiffres.ifEmpty { "–" }, lu, taille = 32, gras = true, alignement = TextAlign.Center)
            (1..9).chunked(3).forEach { ligne ->
                Row { ligne.forEach { c -> Touche("$c", "chiffre-$c", selection) { changer(numero.ajouter(c)) } } }
            }
            Row {
                Spacer(Modifier.weight(1f))
                Touche("0", "chiffre-0", selection) { changer(numero.ajouter(0)) }
                Spacer(Modifier.weight(1f))
            }
            Row {
                Touche(stringResource(R.string.effacer), "effacer", selection) { changer(numero.effacer()) }
                Touche(stringResource(R.string.valider), "valider", selection, valider)
            }
            val retour = selection.de("fermer").fillMaxWidth()
            Bouton(stringResource(R.string.retour), retour, alignement = TextAlign.Center, action = fermer)
        }
    }
}

/** Touche d'un pavé : celles d'une ligne ont toutes la même largeur. */
@Composable
internal fun RowScope.Touche(
    texte: String,
    nom: String,
    selection: Selection,
    action: () -> Unit,
) = Bouton(texte, selection.de(nom).weight(1f), alignement = TextAlign.Center, action = action)

/** Place d'un panneau ouvert pendant la vidéo : à droite, là où sont les boutons du bandeau. */
internal fun BoxScope.aDroite(mesures: Mesures): Modifier =
    Modifier.align(Alignment.BottomEnd).padding(horizontal = mesures.marge, vertical = mesures.haut)

/** Largeur d'un pavé de chiffres. */
internal val LARGEUR_PAVE = 234.dp

/** Plusieurs chaînes portent ce numéro : laquelle ? */
@Composable
internal fun Choix(
    numero: Int,
    regards: List<Regard>,
    listes: List<Liste>,
    selection: Selection,
    fermer: () -> Unit,
    choisir: (Regard) -> Unit,
) {
    Panneau(Modifier.padding(LesMesures.haut).width(420.dp), rememberScrollState()) {
        TitreDePanneau(stringResource(R.string.numero_double, numero))
        regards.forEachIndexed { i, regard ->
            val chaine = regard.chaine
            val liste = listes.firstOrNull { it.id == chaine.liste }?.nom.orEmpty()
            val texte = stringResource(R.string.choix_chaine, chaine.titre(), chaine.groupe, liste)
            Bouton(texte, selection.de("choix-$i").fillMaxWidth()) { choisir(regard) }
        }
        Bouton(stringResource(R.string.retour), selection.de("fermer").fillMaxWidth(), action = fermer)
    }
}
