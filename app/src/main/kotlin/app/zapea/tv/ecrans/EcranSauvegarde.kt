package app.zapea.tv.ecrans

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.zapea.coeur.sauvegarde.CauseSauvegarde
import app.zapea.coeur.sauvegarde.MOT_DE_PASSE_MIN
import app.zapea.coeur.secrets.TypeListe
import app.zapea.tv.R
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Contenu
import app.zapea.tv.saisie.EtatServeur
import app.zapea.tv.saisie.Usage
import app.zapea.tv.sauvegarde.Derniere
import app.zapea.tv.sauvegarde.Issue
import app.zapea.tv.sauvegarde.Lecture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TYPE = "application/octet-stream"
private const val MOT = "mot"
private const val CONFIRMATION = "mot-confirmation"

private enum class Sens { SAUVER, RESTAURER }

private sealed interface EtapeSauvegarde {
    class Accueil(
        val message: Int? = null,
    ) : EtapeSauvegarde

    /** Le fichier contiendra l'empreinte du code : seul un adulte le crée. */
    data object CodeAvant : EtapeSauvegarde

    class Voie(
        val sens: Sens,
        val message: Int? = null,
    ) : EtapeSauvegarde

    /** [source] : fichier à restaurer ; nul s'il viendra du téléphone, ou pour sauvegarder. */
    class MotDePasse(
        val sens: Sens,
        val parTelephone: Boolean,
        val source: Uri? = null,
        val message: Int? = null,
    ) : EtapeSauvegarde

    /** Le fichier choisi contient déjà quelque chose : l'écriture commence par le vider. */
    class Ecraser(
        val adresse: Uri,
    ) : EtapeSauvegarde

    data object EnCours : EtapeSauvegarde

    /** Ne s'annule plus : tout change d'un coup. */
    data object Bascule : EtapeSauvegarde

    class ParTelephone(
        val sens: Sens,
    ) : EtapeSauvegarde

    class Confirmer(
        val actuel: Contenu,
    ) : EtapeSauvegarde

    data object QuelCode : EtapeSauvegarde

    data object NouveauCode : EtapeSauvegarde

    data object CodeDeLaBox : EtapeSauvegarde
}

private val CODES = setOf(EtapeSauvegarde.CodeAvant, EtapeSauvegarde.CodeDeLaBox, EtapeSauvegarde.NouveauCode)

/** Sauvegarde et restauration, étape par étape. Le mot de passe ne quitte jamais la mémoire de cet écran. */
@Composable
fun EcranSauvegarde(
    services: Services,
    retour: () -> Unit,
    fini: () -> Unit,
) {
    val contexte = LocalContext.current
    val portee = rememberPortee()
    val sauvegardes = services.sauvegardes
    var etape by remember { mutableStateOf<EtapeSauvegarde>(EtapeSauvegarde.Accueil()) }
    var mot by remember { mutableStateOf("") }
    var chaines by remember { mutableIntStateOf(0) }

    // Appelé depuis la lecture ou l'écriture du fichier : l'écran, lui, ne se touche que sur son propre fil.
    val avancer: (Int) -> Unit = { n -> portee.launch { chaines = n } }
    var travail by remember { mutableStateOf<Job?>(null) }
    var prete by remember { mutableStateOf<Lecture.Prete?>(null) }

    // Le code vient d'ouvrir la sauvegarde ; il ne vaut plus si la télé reste seule.
    var codeDonne by remember { mutableStateOf(false) }
    var selecteurOuvert by remember { mutableStateOf(false) }
    EcranProtege()
    EcranAllume()

    val quitter: (Int?) -> Unit = { message ->
        travail?.cancel()
        prete?.let(sauvegardes::abandonner)
        prete = null
        mot = ""
        codeDonne = false
        etape = EtapeSauvegarde.Accueil(message)
    }
    DisposableEffect(Unit) { onDispose { prete?.let(sauvegardes::abandonner) } }

    fun remplacer(
        accord: Accord?,
        nouveauCode: String? = null,
    ) {
        val lue = prete ?: return
        etape = EtapeSauvegarde.Bascule
        travail =
            portee.launch {
                when (sauvegardes.remplacer(lue, accord, nouveauCode)) {
                    Issue.FAITE -> {
                        prete = null
                        fini()
                    }
                    Issue.CODE_DEMANDE -> etape = EtapeSauvegarde.CodeDeLaBox
                    Issue.ECHEC -> quitter(R.string.sauvegarde_enregistrement)
                }
            }
    }

    suspend fun apresConfirmation() {
        val actuel = sauvegardes.contenu()
        val lue = prete ?: return
        when {
            actuel.protege -> etape = EtapeSauvegarde.CodeDeLaBox
            lue.preparee.contenu.code -> etape = EtapeSauvegarde.QuelCode
            else -> remplacer(null)
        }
    }

    suspend fun recevoir(
        lecture: Lecture,
        reessayer: (Int) -> EtapeSauvegarde,
    ) {
        when (lecture) {
            is Lecture.Refusee -> etape = reessayer(texteRefus(lecture.raison))
            is Lecture.Prete -> {
                prete = lecture
                mot = ""
                val actuel = sauvegardes.contenu()
                if (actuel.vide) apresConfirmation() else etape = EtapeSauvegarde.Confirmer(actuel)
            }
        }
    }

    suspend fun sauverDans(
        adresse: Uri,
        neuf: Boolean,
    ) {
        var reussi = false
        try {
            val raison =
                sauvegardes.sauvegarder(
                    motDePasse = mot,
                    lieu = nomFichier(contexte, adresse),
                    sortie = { ouvrirSortie(contexte, adresse) },
                    relire = { ouvrirFichier(contexte, adresse) },
                    avancement = avancer,
                )
            reussi = raison == null
            quitter(raison?.let(::texteRefus) ?: texteReussite(services, parTelephone = false))
        } finally {
            // Un document qui existait appartient à l'utilisateur : il n'est jamais effacé.
            if (neuf && !reussi) withContext(Dispatchers.IO + NonCancellable) { effacerFichier(contexte, adresse) }
        }
    }

    val ecrireDans: (Uri, Boolean) -> Unit = { adresse, neuf ->
        chaines = 0
        etape = EtapeSauvegarde.EnCours
        travail = portee.launch { sauverDans(adresse, neuf) }
    }
    val creer =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(TYPE)) { adresse ->
            selecteurOuvert = false
            if (adresse == null) {
                etape = EtapeSauvegarde.Voie(Sens.SAUVER, R.string.sauvegarde_sans_fichier)
            } else {
                // Rattachée au travail en cours : quitter maintenant doit l'arrêter aussi.
                travail =
                    portee.launch {
                        val neuf = withContext(Dispatchers.IO) { estVide(contexte, adresse) }
                        if (neuf) ecrireDans(adresse, true) else etape = EtapeSauvegarde.Ecraser(adresse)
                    }
            }
        }
    val choisir =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { adresse ->
            selecteurOuvert = false
            etape =
                if (adresse == null) {
                    EtapeSauvegarde.Voie(Sens.RESTAURER, R.string.sauvegarde_sans_fichier)
                } else {
                    EtapeSauvegarde.MotDePasse(Sens.RESTAURER, parTelephone = false, source = adresse)
                }
        }

    fun versSelecteur(sens: Sens) {
        selecteurOuvert = true
        try {
            if (sens == Sens.SAUVER) creer.launch(nomPropose()) else choisir.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            selecteurOuvert = false
            etape = EtapeSauvegarde.Voie(sens, R.string.sauvegarde_sans_fichier)
        }
    }

    fun valider(demande: EtapeSauvegarde.MotDePasse) {
        when {
            demande.parTelephone -> etape = EtapeSauvegarde.ParTelephone(demande.sens)
            demande.source == null -> versSelecteur(Sens.SAUVER)
            else -> {
                chaines = 0
                etape = EtapeSauvegarde.EnCours
                travail =
                    portee.launch {
                        val lecture = sauvegardes.preparer(mot, { ouvrirFichier(contexte, demande.source) }, avancer)
                        recevoir(lecture) { EtapeSauvegarde.MotDePasse(demande.sens, false, demande.source, it) }
                    }
            }
        }
    }

    BackHandler(enabled = etape !is EtapeSauvegarde.Accueil) { if (etape != EtapeSauvegarde.Bascule) quitter(null) }
    // Le code donné ne vaut que tant que quelqu'un est devant l'écran.
    EnArrierePlan {
        val ouverte = codeDonne && !selecteurOuvert && etape.prepareUneSauvegarde()
        if (etape in CODES || ouverte) quitter(null)
    }
    key(etape) {
        when (val ici = etape) {
            is EtapeSauvegarde.Accueil ->
                Accueil(services, ici.message, retour, restaurer = { etape = EtapeSauvegarde.Voie(Sens.RESTAURER) }) {
                    portee.launch {
                        val protege = sauvegardes.contenu().protege
                        etape = if (protege) EtapeSauvegarde.CodeAvant else EtapeSauvegarde.Voie(Sens.SAUVER)
                    }
                }
            EtapeSauvegarde.CodeAvant ->
                PageCode({ quitter(null) }) { annuler ->
                    DemanderCode(services.parental, annuler) {
                        codeDonne = true
                        etape = EtapeSauvegarde.Voie(Sens.SAUVER)
                    }
                }
            is EtapeSauvegarde.Voie ->
                ChoixVoie(
                    message = ici.message,
                    retour = { quitter(null) },
                    fichier = {
                        val sauver = ici.sens == Sens.SAUVER
                        if (sauver) etape = EtapeSauvegarde.MotDePasse(ici.sens, false) else versSelecteur(ici.sens)
                    },
                    telephone = { etape = EtapeSauvegarde.MotDePasse(ici.sens, true) },
                )
            is EtapeSauvegarde.MotDePasse ->
                SaisieMotDePasse(ici, mot, { mot = it }, { quitter(null) }) { valider(ici) }
            is EtapeSauvegarde.Ecraser ->
                Ecraser({ quitter(null) }, autre = { versSelecteur(Sens.SAUVER) }) { ecrireDans(ici.adresse, false) }
            EtapeSauvegarde.EnCours -> EnCours(chaines) { quitter(null) }
            EtapeSauvegarde.Bascule -> Bascule()
            is EtapeSauvegarde.ParTelephone ->
                ParTelephone(
                    services = services,
                    sens = ici.sens,
                    mot = mot,
                    chaines = chaines,
                    avancer = avancer,
                    retour = { quitter(null) },
                    sauvee = quitter,
                    lue = { lecture ->
                        // Retenue tout de suite : quitter maintenant doit encore l'effacer.
                        prete = lecture as? Lecture.Prete
                        portee.launch { recevoir(lecture) { EtapeSauvegarde.MotDePasse(ici.sens, true, null, it) } }
                    },
                )
            is EtapeSauvegarde.Confirmer ->
                Confirmation(prete, ici.actuel, { quitter(null) }) { portee.launch { apresConfirmation() } }
            EtapeSauvegarde.QuelCode ->
                QuelCode({ quitter(null) }, nouveau = { etape = EtapeSauvegarde.NouveauCode }) { remplacer(null) }
            EtapeSauvegarde.NouveauCode ->
                PageCode({ quitter(null) }) { annuler -> SaisirDeuxFois(annuler) { remplacer(null, it) } }
            EtapeSauvegarde.CodeDeLaBox ->
                PageCode({ quitter(null) }) { annuler ->
                    DemanderCode(services.parental, annuler) { remplacer(it) }
                }
        }
    }
}

private fun EtapeSauvegarde.prepareUneSauvegarde(): Boolean =
    when (this) {
        is EtapeSauvegarde.Voie -> sens == Sens.SAUVER
        is EtapeSauvegarde.MotDePasse -> sens == Sens.SAUVER
        is EtapeSauvegarde.Ecraser -> true
        else -> false
    }

private fun nomPropose() = "zapea-${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())}.zapea"

/** Les chaînes d'un fichier que cette télé ne sait plus lire n'ont pas pu partir : le dire. */
private suspend fun texteReussite(
    services: Services,
    parTelephone: Boolean,
): Int {
    val perdues = services.donnees.listes().any { it.prete && it.aRessaisir && it.type == TypeListe.FICHIER }
    return when {
        perdues && parTelephone -> R.string.sauvegarde_incomplete_telephone
        perdues -> R.string.sauvegarde_incomplete
        parTelephone -> R.string.sauvegarde_faite_telephone
        else -> R.string.sauvegarde_faite
    }
}

private fun texteRefus(raison: CauseSauvegarde): Int =
    when (raison) {
        CauseSauvegarde.ETRANGER -> R.string.sauvegarde_etranger
        CauseSauvegarde.PLUS_RECENT -> R.string.sauvegarde_plus_recent
        CauseSauvegarde.REFUSE -> R.string.sauvegarde_refuse
        CauseSauvegarde.TROP_GROS -> R.string.sauvegarde_trop_gros
        CauseSauvegarde.COUPE -> R.string.sauvegarde_coupe
        CauseSauvegarde.EMPLACEMENT -> R.string.sauvegarde_emplacement
        CauseSauvegarde.ENREGISTREMENT -> R.string.sauvegarde_enregistrement
    }

@Composable
private fun Accueil(
    services: Services,
    message: Int?,
    retour: () -> Unit,
    restaurer: () -> Unit,
    sauver: () -> Unit,
) {
    val selection = rememberSelection("sauvegarder")
    val enLigne by services.enLigne.observer()
    val derniere by rememberLu<Result<Derniere?>?>(null) {
        value = Result.success(services.sauvegardes.derniere())
    }
    Page(stringResource(R.string.sauvegarde), selection, retour) {
        if (message != null) MessageDePage(stringResource(message), Modifier.testTag("message"))
        if (!enLigne) TexteDePage(stringResource(R.string.hors_ligne), Modifier.testTag("hors-ligne"))
        derniere?.let { TexteDePage(etatDerniere(it.getOrNull()), Modifier.testTag("derniere")) }
        Bouton(stringResource(R.string.sauvegarder), selection.de("sauvegarder"), principal = true, action = sauver)
        Bouton(stringResource(R.string.restaurer), selection.de("restaurer"), action = restaurer)
        TexteDePage(stringResource(R.string.sauvegarde_avis), Modifier.testTag("avis"))
    }
}

@Composable
private fun etatDerniere(derniere: Derniere?): String {
    if (derniere == null) return stringResource(R.string.sauvegarde_aucune)
    val lieu = derniere.lieu ?: stringResource(R.string.sauvegarde_lieu_telephone)
    return stringResource(R.string.sauvegarde_derniere, jour(derniere.quand), lieu)
}

@Composable
private fun PageCode(
    annuler: () -> Unit,
    contenu: @Composable (() -> Unit) -> Unit,
) = Page(stringResource(R.string.sauvegarde), rememberSelection("code-1")) { contenu(annuler) }

@Composable
private fun ChoixVoie(
    message: Int?,
    retour: () -> Unit,
    fichier: () -> Unit,
    telephone: () -> Unit,
) {
    val selection = rememberSelection(if (message == null) "voie-fichier" else "voie-telephone")
    Page(stringResource(R.string.sauvegarde), selection, retour) {
        if (message != null) MessageDePage(stringResource(message), Modifier.testTag("message"))
        val parFichier = stringResource(R.string.voie_fichier)
        LigneDeReglage(Icone.FICHIER, parFichier, selection.de("voie-fichier"), ouvrir = fichier)
        val parTelephone = stringResource(R.string.avec_telephone)
        LigneDeReglage(Icone.TELEPHONE, parTelephone, selection.de("voie-telephone"), ouvrir = telephone)
    }
}

/** Saisi deux fois pour sauvegarder : une faute de frappe rendrait le fichier illisible pour toujours. */
@Composable
private fun SaisieMotDePasse(
    demande: EtapeSauvegarde.MotDePasse,
    mot: String,
    changer: (String) -> Unit,
    retour: () -> Unit,
    valider: () -> Unit,
) {
    val selection = rememberSelection(MOT)
    val deuxFois = demande.sens == Sens.SAUVER
    var confirmation by remember { mutableStateOf("") }
    var message by remember { mutableStateOf(demande.message) }
    Page(stringResource(R.string.sauvegarde), selection, retour) {
        val suivant = if (deuxFois) CONFIRMATION else "continuer"
        val secret = KeyboardType.Password
        Champ(ReglageChamp(MOT, R.string.sauvegarde_mot, suivant, genre = secret), mot, selection, changer = changer)
        if (deuxFois) {
            val encore = ReglageChamp(CONFIRMATION, R.string.sauvegarde_mot_encore, "continuer", genre = secret)
            Champ(encore, confirmation, selection) { confirmation = it }
        }
        message?.let { MessageDePage(stringResource(it), Modifier.testTag("message")) }
        Bouton(stringResource(R.string.continuer), selection.de("continuer"), principal = true) {
            message =
                when {
                    mot.length < MOT_DE_PASSE_MIN -> R.string.sauvegarde_mot_court
                    deuxFois && mot != confirmation -> R.string.sauvegarde_mots_differents
                    else -> null
                }
            if (message == null) valider()
        }
        if (deuxFois) TexteDePage(stringResource(R.string.sauvegarde_avis), Modifier.testTag("avis"))
    }
}

/** Aucun appareil ne permet d'écrire à côté puis d'échanger : le risque se dit avant. */
@Composable
private fun Ecraser(
    retour: () -> Unit,
    autre: () -> Unit,
    ecraser: () -> Unit,
) {
    val selection = rememberSelection("autre-fichier")
    Page(stringResource(R.string.sauvegarde), selection, retour) {
        MessageDePage(stringResource(R.string.sauvegarde_existe), Modifier.testTag("existe"))
        Bouton(stringResource(R.string.sauvegarde_autre_nom), selection.de("autre-fichier"), action = autre)
        Bouton(stringResource(R.string.sauvegarde_ecraser), selection.de("ecraser"), action = ecraser)
    }
}

@Composable
private fun EnCours(
    chaines: Int,
    annuler: () -> Unit,
) {
    val selection = rememberSelection("annuler")
    Page(stringResource(R.string.sauvegarde), selection) {
        Avancement(chaines)
        Bouton(stringResource(R.string.annuler), selection.de("annuler"), action = annuler)
    }
}

@Composable
private fun Bascule() {
    val selection = rememberSelection("bascule")
    Page(stringResource(R.string.restaurer), selection) {
        MessageDePage(stringResource(R.string.sauvegarde_bascule), Modifier.testTag("bascule"))
    }
}

@Composable
private fun Avancement(chaines: Int) {
    val texte =
        if (chaines == 0) {
            stringResource(R.string.sauvegarde_preparation)
        } else {
            stringResource(R.string.sauvegarde_avancement, chaines)
        }
    MessageDePage(texte, Modifier.testTag("avancement"))
}

@Composable
private fun ParTelephone(
    services: Services,
    sens: Sens,
    mot: String,
    chaines: Int,
    avancer: (Int) -> Unit,
    retour: () -> Unit,
    sauvee: (Int) -> Unit,
    lue: (Lecture) -> Unit,
) {
    val selection = rememberSelection("retour")
    val usage = if (sens == Sens.SAUVER) Usage.SAUVEGARDER else Usage.RESTAURER
    val titre = if (sens == Sens.SAUVER) R.string.sauvegarder else R.string.restaurer
    Page(stringResource(titre), selection, retour, large = true) {
        PageDuTelephone(services, usage, selection) { _, etat, _ ->
            Avancement(chaines)
            Effet(etat) {
                avancer(0)
                if (etat is EtatServeur.Remet) {
                    // Lu avant l'envoi : sa fin ferme cette page.
                    val reussite = texteReussite(services, parTelephone = true)
                    sauvee(services.sauvegardes.remettre(mot, etat.remise, avancer)?.let(::texteRefus) ?: reussite)
                } else if (etat is EtatServeur.Recu) {
                    lue(services.sauvegardes.recevoir(mot, etat.envoi, avancer))
                }
            }
        }
    }
}

@Composable
private fun Confirmation(
    prete: Lecture.Prete?,
    actuel: Contenu,
    retour: () -> Unit,
    confirmer: () -> Unit,
) {
    val selection = rememberSelection("retour")
    Page(stringResource(R.string.restaurer), selection, retour) {
        if (prete != null) {
            val lu = prete.preparee
            MessageDePage(stringResource(R.string.sauvegarde_du, jour(lu.quand), resume(lu.contenu)))
        }
        MessageDePage(stringResource(R.string.sauvegarde_remplace, resume(actuel)), Modifier.testTag("remplace"))
        Bouton(stringResource(R.string.sauvegarde_remplacer), selection.de("remplacer"), action = confirmer)
    }
}

@Composable
private fun resume(contenu: Contenu): String =
    stringResource(
        R.string.sauvegarde_contenu,
        contenu.listes,
        contenu.favoris,
        contenu.masques,
        contenu.verrous,
        contenu.guides,
        contenu.titres,
        contenu.commences,
    )

/** Box neuve : un code oublié ne doit pas revenir de force avec la sauvegarde. */
@Composable
private fun QuelCode(
    retour: () -> Unit,
    nouveau: () -> Unit,
    garder: () -> Unit,
) {
    val selection = rememberSelection("garder-code")
    Page(stringResource(R.string.controle_parental), selection, retour) {
        MessageDePage(stringResource(R.string.sauvegarde_avec_code))
        Bouton(stringResource(R.string.sauvegarde_garder_code), selection.de("garder-code"), action = garder)
        Bouton(stringResource(R.string.sauvegarde_nouveau_code), selection.de("choisir-code"), action = nouveau)
    }
}
