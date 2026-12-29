package app.zapea.tv.sauvegarde

import android.database.SQLException
import app.zapea.coeur.sauvegarde.CauseSauvegarde
import app.zapea.coeur.sauvegarde.EchecSauvegarde
import app.zapea.coeur.sauvegarde.EcrivainSauvegarde
import app.zapea.coeur.sauvegarde.Element
import app.zapea.coeur.sauvegarde.ITERATIONS
import app.zapea.coeur.sauvegarde.LecteurSauvegarde
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.CoffreIndisponible
import app.zapea.tv.donnees.Contenu
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Preparee
import app.zapea.tv.lecture.Gardien
import app.zapea.tv.listes.Catalogues
import app.zapea.tv.listes.Guides
import app.zapea.tv.listes.Importateur
import app.zapea.tv.listes.MisesAJour
import app.zapea.tv.saisie.Envoi
import app.zapea.tv.saisie.Remise
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val DERNIERE = "derniere_sauvegarde"
private const val PAS_AVANCEMENT = 200

/** Dernière sauvegarde réussie. [lieu] : nom du fichier, ou nul pour le téléphone. */
class Derniere(
    val quand: Long,
    val lieu: String?,
)

sealed interface Lecture {
    class Prete(
        val preparee: Preparee,
    ) : Lecture

    class Refusee(
        val raison: CauseSauvegarde,
    ) : Lecture
}

enum class Issue { FAITE, CODE_DEMANDE, ECHEC }

/** Enchaîne une sauvegarde ou une restauration. Ne lève jamais d'erreur : tout échec a sa cause. */
class Sauvegardes(
    private val donnees: Donnees,
    private val importateur: Importateur,
    private val misesAJour: MisesAJour,
    private val guides: Guides,
    private val films: Catalogues,
    private val gardien: Gardien,
    private val enLigne: StateFlow<Boolean>,
    private val portee: CoroutineScope,
    private val noter: (String, Throwable?) -> Unit,
    private val iterations: Int = ITERATIONS,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    suspend fun contenu(): Contenu = donnees.sauvegarde.contenu()

    suspend fun derniere(): Derniere? {
        val (quand, lieu) = donnees.reglage(DERNIERE)?.split('|', limit = 2) ?: return null
        return quand.toLongOrNull()?.let { Derniere(it, lieu.ifEmpty { null }) }
    }

    /**
     * Nul si tout est écrit. [relire] : relit le fichier en entier avant de le dire bon. [avancement] reçoit
     * le nombre de chaînes traitées ; rien ne vient pendant le calcul de la clé. [conclure] finit la remise.
     */
    suspend fun sauvegarder(
        motDePasse: String,
        lieu: String?,
        sortie: () -> OutputStream,
        relire: (() -> InputStream)?,
        conclure: () -> Unit = {},
        avancement: (Int) -> Unit = {},
    ): CauseSauvegarde? =
        cause("Sauvegarde", CauseSauvegarde.EMPLACEMENT) {
            val arret = arretDemande()
            // Une mise à jour en cours finit d'abord : la sienne resterait sinon bloquée, connexion ouverte.
            donnees.sauvegarde.verifierCoffre()
            importateur.enExclusivite {
                SortieTardive(sortie).use { flux ->
                    EcrivainSauvegarde(motDePasse, flux, iterations, arret).use { ecrivain ->
                        val compteur = Compteur(avancement)
                        donnees.sauvegarde.exporter {
                            ecrivain.ecrire(it)
                            compteur.voir(it)
                        }
                        ecrivain.terminer()
                    }
                }
            }
            relire?.let { ouvrir ->
                ouvrir().buffered().use { flux ->
                    LecteurSauvegarde(motDePasse, flux, arret).use { lecteur -> lecteur.elements().forEach { arret() } }
                }
            }
            conclure()
            donnees.regler(DERNIERE, "${horloge()}|${lieu.orEmpty()}")
        }

    /** Vers le téléphone, à mesure. Un échec ou une annulation coupe l'envoi : il ne passera pas pour complet. */
    suspend fun remettre(
        motDePasse: String,
        remise: Remise,
        avancement: (Int) -> Unit,
    ): CauseSauvegarde? =
        try {
            sauvegarder(motDePasse, null, remise::sortie, null, { remise.terminer(true) }, avancement)
        } finally {
            // Sans effet après une réussite.
            remise.terminer(false)
        }

    /** Depuis le téléphone, sans fichier sur la télé. */
    suspend fun recevoir(
        motDePasse: String,
        envoi: Envoi,
        avancement: (Int) -> Unit,
    ): Lecture {
        var lecture: Lecture? = null
        try {
            return preparer(motDePasse, { checkNotNull(envoi.flux) }, avancement).also { lecture = it }
        } finally {
            envoi.terminer(lecture is Lecture.Prete)
        }
    }

    /** Lit et contrôle tout le fichier, sans rien changer de visible. */
    suspend fun preparer(
        motDePasse: String,
        entree: () -> InputStream,
        avancement: (Int) -> Unit = {},
    ): Lecture {
        var preparee: Preparee? = null
        val raison =
            try {
                cause("Restauration", CauseSauvegarde.COUPE) {
                    val arret = arretDemande()
                    val compteur = Compteur(avancement)
                    entree().buffered().use { flux ->
                        LecteurSauvegarde(motDePasse, flux, arret).use { lecteur ->
                            preparee = donnees.sauvegarde.preparer(lecteur.elements().onEach(compteur::voir))
                        }
                    }
                }
            } catch (e: CancellationException) {
                // Annulé juste après la fin : personne ne confirmera plus.
                preparee?.let(::abandonner)
                throw e
            }
        return raison?.let { Lecture.Refusee(it) } ?: Lecture.Prete(checkNotNull(preparee))
    }

    /** L'écran s'est fermé sans confirmer : l'effacement continue sans lui. */
    fun abandonner(prete: Lecture.Prete): Job = abandonner(prete.preparee)

    private fun abandonner(preparee: Preparee): Job = portee.launch { donnees.sauvegarde.abandonner(preparee) }

    suspend fun remplacer(
        prete: Lecture.Prete,
        accord: Accord?,
        nouveauCode: String? = null,
    ): Issue {
        // Hors de la portée de l'écran : le quitter ne coupe ni la bascule, ni ce qui doit la suivre.
        val travail =
            portee.async {
                var faite = false
                val raison =
                    cause("Remplacement", CauseSauvegarde.ENREGISTREMENT) {
                        misesAJour.arreterTout()
                        guides.arreterTout()
                        // Une position en retard s'écrirait parmi celles qui viennent de revenir.
                        gardien.arreterLectures()
                        films.finirEcritures()
                        faite = donnees.sauvegarde.remplacer(prete.preparee, accord, nouveauCode)
                    }
                if (faite) portee.launch { poursuivre() }
                when {
                    raison != null -> Issue.ECHEC
                    faite -> Issue.FAITE
                    else -> Issue.CODE_DEMANDE
                }
            }
        return travail.await()
    }

    private suspend fun poursuivre() {
        donnees.retirerInachevees()
        donnees.guides.nettoyer()
        enLigne.first { it }
        misesAJour.rattraper()
    }

    /** Un calcul ou une lecture n'entend pas l'annulation tout seul : il la demande régulièrement. */
    private suspend fun arretDemande(): () -> Unit {
        val contexte = currentCoroutineContext()
        return { contexte.ensureActive() }
    }

    private suspend fun cause(
        quoi: String,
        panne: CauseSauvegarde,
        action: suspend () -> Unit,
    ): CauseSauvegarde? {
        val erreur =
            try {
                withContext(Dispatchers.IO) { action() }
                noter("$quoi : terminé", null)
                return null
            } catch (e: IOException) {
                e
            } catch (e: SecurityException) {
                // Droit d'écrire ou de lire retiré par l'appareil.
                e
            } catch (e: SQLException) {
                e
            } catch (e: CoffreIndisponible) {
                e
            } catch (e: IllegalStateException) {
                e
            }
        // Une annulation est aussi une IllegalStateException : elle doit remonter.
        currentCoroutineContext().ensureActive()
        val raison =
            when (erreur) {
                is EchecSauvegarde -> erreur.raison
                is IOException, is SecurityException -> panne
                else -> CauseSauvegarde.ENREGISTREMENT
            }
        noter("$quoi : échec $raison", erreur.takeIf { it !is EchecSauvegarde })
        return raison
    }
}

/** Annonce l'avancement de temps en temps, pas à chaque chaîne. */
private class Compteur(
    private val annoncer: (Int) -> Unit,
) {
    private var chaines = 0

    fun voir(element: Element) {
        if (element is Element.Chaine && ++chaines % PAS_AVANCEMENT == 0) annoncer(chaines)
    }
}

/** N'ouvre, donc ne vide, le fichier de l'utilisateur qu'au premier octet : la clé est alors prête. */
private class SortieTardive(
    private val ouvrir: () -> OutputStream,
) : OutputStream() {
    private var ouverte: OutputStream? = null

    private fun flux() = ouverte ?: ouvrir().buffered().also { ouverte = it }

    override fun write(b: Int) = flux().write(b)

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) = flux().write(b, off, len)

    override fun close() {
        ouverte?.close()
    }
}
