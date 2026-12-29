package app.zapea.tv.ecrans

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.accesM3u
import app.zapea.coeur.listes.accesXtream
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.listes.Bilan
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.InputStream

private const val TESTER = "tester"
private const val ENREGISTRER = "enregistrer"
private const val ADRESSE = "adresse"
private const val SERVEUR = "serveur"
private const val UTILISATEUR = "utilisateur"
private const val CODE = "code"
private const val NOM = "nom"

private sealed interface Etat {
    data object Repos : Etat

    data object Incomplet : Etat

    data object SansFichier : Etat

    data class EnCours(
        val chaines: Int,
    ) : Etat

    data class Teste(
        val bilan: Bilan.Reussi,
    ) : Etat

    data class Echec(
        val raison: CauseEchec,
    ) : Etat
}

/** Nouvelle liste, ou nouveaux identifiants d'une liste existante. Les secrets ne sont gardés qu'en mémoire. */
@Composable
fun EcranSaisie(
    route: Route,
    depart: Acces?,
    services: Services,
    accord: Accord?,
    changerType: (TypeListe) -> Unit,
    versTelephone: () -> Unit,
    retour: () -> Unit,
    fini: () -> Unit,
) {
    val contexte = LocalContext.current
    val portee = rememberPortee()
    val nouvelle = route.liste == 0L
    val champs = champs(route.type, nouvelle)
    val selection = rememberSelection(if (route.type == TypeListe.FICHIER) "fichier" else champs.first().nom)
    val valeurs = remember { mutableStateMapOf(*depart.enChamps()) }
    var fichier by remember { mutableStateOf<Uri?>(null) }
    var etat by remember { mutableStateOf<Etat>(Etat.Repos) }
    var travail by remember { mutableStateOf<Job?>(null) }
    var rang by remember { mutableStateOf(1) }
    val nomPropose = stringResource(R.string.nom_propose, rang)
    EcranProtege()
    Effet(Unit) { rang = services.donnees.listes().size + 1 }

    fun acces(): Acces? =
        when (route.type) {
            TypeListe.M3U -> accesM3u(valeurs[ADRESSE].orEmpty())
            TypeListe.XTREAM ->
                accesXtream(valeurs[SERVEUR].orEmpty(), valeurs[UTILISATEUR].orEmpty(), valeurs[CODE].orEmpty())
            TypeListe.FICHIER -> fichier?.let { Acces.Fichier }
        }

    fun lancer(action: suspend (Acces, (() -> InputStream)?) -> Etat) {
        val acces = acces()
        if (acces == null) {
            etat = Etat.Incomplet
            return
        }
        val contenu = fichier?.let { uri -> { ouvrirFichier(contexte, uri) } }
        etat = Etat.EnCours(0)
        selection.viser("annuler")
        travail =
            portee.launch {
                etat = action(acces, contenu)
                if (etat !is Etat.Repos) selection.viser(ENREGISTRER)
            }
    }

    val avancement: (Int) -> Unit = { n -> portee.launch { if (etat is Etat.EnCours) etat = Etat.EnCours(n) } }
    Page(stringResource(titre(route.type)), selection, retour) {
        val encours = etat as? Etat.EnCours
        if (encours != null) {
            MessageDePage(stringResource(R.string.lecture_en_cours, encours.chaines))
            Bouton(stringResource(R.string.annuler), selection.de("annuler")) {
                // Réponse immédiate : la connexion se ferme derrière.
                travail?.cancel()
                etat = Etat.Repos
                selection.viser(TESTER)
            }
        } else {
            if (route.type == TypeListe.FICHIER) {
                ChoixFichier(fichier != null, selection) {
                    fichier = it
                    etat = if (it == null) Etat.SansFichier else Etat.Repos
                }
            }
            champs.forEach { reglage ->
                val defaut = if (reglage.nom == NOM) nomPropose else ""
                Champ(reglage, valeurs[reglage.nom] ?: defaut, selection) { valeurs[reglage.nom] = it }
            }
            Message(etat)
            if (etat is Etat.SansFichier) {
                Bouton(stringResource(R.string.avec_telephone), selection.de("vers-telephone"), action = versTelephone)
                Bouton(stringResource(R.string.type_m3u), selection.de("vers-adresse")) { changerType(TypeListe.M3U) }
            }
            Bouton(stringResource(R.string.tester), selection.de(TESTER)) {
                lancer { acces, contenu -> services.importateur.tester(acces, contenu, avancement).enEtat() }
            }
            Bouton(stringResource(R.string.enregistrer), selection.de(ENREGISTRER), principal = true) {
                lancer { acces, contenu ->
                    if (nouvelle) {
                        val nom = valeurs[NOM]?.ifBlank { null } ?: nomPropose
                        val bilan = services.importateur.ajouter(nom, acces, contenu, avancement)
                        if (bilan is Bilan.Reussi) fini()
                        bilan.enEtat()
                    } else {
                        val garde = services.misesAJour.ressaisir(route.liste, acces, contenu, accord)
                        if (garde) fini()
                        if (garde) Etat.Repos else Etat.Echec(CauseEchec.ENREGISTREMENT)
                    }
                }
            }
        }
    }
}

private fun Acces?.enChamps(): Array<Pair<String, String>> =
    when (this) {
        is Acces.M3u -> arrayOf(ADRESSE to adresse)
        is Acces.Xtream -> arrayOf(SERVEUR to serveur, UTILISATEUR to utilisateur, CODE to motDePasse)
        else -> emptyArray()
    }

private fun Bilan.enEtat(): Etat =
    when (this) {
        is Bilan.Reussi -> Etat.Teste(this)
        is Bilan.Echec -> Etat.Echec(raison)
    }

private fun titre(type: TypeListe) =
    when (type) {
        TypeListe.M3U -> R.string.type_m3u
        TypeListe.FICHIER -> R.string.type_fichier
        TypeListe.XTREAM -> R.string.type_xtream
    }

private fun champs(
    type: TypeListe,
    nouvelle: Boolean,
): List<ReglageChamp> {
    val apres = if (nouvelle) NOM else TESTER
    val propres =
        when (type) {
            TypeListe.M3U ->
                listOf(ReglageChamp(ADRESSE, R.string.champ_adresse, apres, R.string.exemple_adresse, KeyboardType.Uri))
            TypeListe.XTREAM ->
                listOf(
                    ReglageChamp(
                        nom = SERVEUR,
                        titre = R.string.champ_serveur,
                        suivant = UTILISATEUR,
                        exemple = R.string.exemple_serveur,
                        genre = KeyboardType.Uri,
                    ),
                    ReglageChamp(UTILISATEUR, R.string.champ_utilisateur, CODE),
                    ReglageChamp(CODE, R.string.champ_code, apres, genre = KeyboardType.Password),
                )
            TypeListe.FICHIER -> emptyList()
        }
    return if (nouvelle) propres + ReglageChamp(NOM, R.string.champ_nom, TESTER) else propres
}

@Composable
private fun Message(etat: Etat) {
    val texte =
        when (etat) {
            Etat.Repos, is Etat.EnCours -> return
            Etat.Incomplet -> stringResource(R.string.champs_vides)
            Etat.SansFichier -> stringResource(R.string.sans_fichier)
            is Etat.Teste -> stringResource(R.string.liste_valide, etat.bilan.chaines, etat.bilan.ignorees)
            is Etat.Echec -> stringResource(texteEchec(etat.raison))
        }
    MessageDePage(texte, Modifier.testTag("message"))
}

/** Le sélecteur de fichiers passe devant l'application, mais la même personne est toujours là. */
internal class EtatSelecteur {
    var ouvert = false
}

internal val LocalSelecteur = staticCompositionLocalOf { EtatSelecteur() }

/** Sans sélecteur, ou s'il se referme sans rien rendre comme sur certaines télés, l'adresse est proposée. */
@Composable
internal fun ChoixFichier(
    choisi: Boolean,
    selection: Selection,
    rendre: (Uri?) -> Unit,
) {
    val selecteur = LocalSelecteur.current
    val lanceur =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            selecteur.ouvert = false
            rendre(it)
        }
    val texte = if (choisi) R.string.fichier_choisi else R.string.choisir_fichier
    val dossier: @Composable (Color) -> Unit = { Dessin(Icone.FICHIER, it, cote = 20.dp) }
    Ligne(stringResource(texte), selection.de("fichier"), avant = dossier) {
        selecteur.ouvert = true
        try {
            lanceur.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            selecteur.ouvert = false
            rendre(null)
        }
    }
}
