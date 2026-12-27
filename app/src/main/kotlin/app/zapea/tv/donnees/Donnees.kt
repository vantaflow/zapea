package app.zapea.tv.donnees

import android.database.SQLException
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Chiffre
import app.zapea.coeur.secrets.TypeListe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val ACCES = "acces"
private const val ADRESSE = "adresse"
private const val LOGO = "logo"
private const val GUIDE = "guide"
private const val RELECTURE = "relecture"
private const val LOT_AJOUT = 200
private const val LOT_PURGE = 500

/** [aRessaisir] : les identifiants ne se lisent plus, mais favoris et réglages sont intacts. */
data class Liste(
    val id: Long,
    val nom: String,
    val type: TypeListe,
    val aRessaisir: Boolean,
)

/** Adresses à ne demander qu'au moment de s'en servir. */
class Details(
    val logo: String?,
    val tvg: String,
    val relectureSource: String?,
)

class Guide(
    val adresses: List<String>,
    val fuseau: String?,
)

/** Seul accès aux données gardées sur la box. Aucune adresse n'en sort sans être demandée. */
class Donnees(
    private val base: Base,
    enveloppe: Enveloppe,
) {
    private val requetes = base.requetes()
    private val coffre = Coffre(requetes, enveloppe)
    private val unSeulImport = Mutex()

    suspend fun ajouterListe(
        nom: String,
        acces: Acces,
    ): Long =
        withContext(Dispatchers.IO) {
            val secret = coffre.ecrire().chiffrer(ACCES, acces.enTexte())
            requetes.ajouterListe(LigneListe(0, nom, acces.type, secret, generation = 0))
        }

    suspend fun listes(): List<Liste> =
        withContext(Dispatchers.IO) {
            val lignes = requetes.listes()
            val chiffre = if (lignes.isEmpty()) null else coffre.lire()
            lignes.map { Liste(it.id, it.nom, it.type, aRessaisir = chiffre?.acces(it) == null) }
        }

    suspend fun acces(liste: Long): Acces? =
        withContext(Dispatchers.IO) { requetes.liste(liste)?.let { coffre.lire()?.acces(it) } }

    suspend fun remplacerAcces(
        liste: Long,
        acces: Acces,
    ) {
        withContext(Dispatchers.IO) {
            requetes.changerAcces(liste, acces.type, coffre.ecrire(ressaisie = true).chiffrer(ACCES, acces.enTexte()))
        }
    }

    /**
     * Importe par petits lots dans une nouvelle génération, puis bascule d'un coup.
     * Erreur, annulation ou liste vide : l'ancienne reste en place. Rend le nombre de chaînes.
     * [infos] est lu une fois toutes les chaînes passées.
     */
    suspend fun importer(
        liste: Long,
        chaines: Sequence<ChaineImportee>,
        infos: () -> InfosListe = { InfosListe() },
    ): Int =
        withContext(Dispatchers.IO) {
            unSeulImport.withLock {
                val active = requireNotNull(requetes.liste(liste)) { "liste absente" }.generation
                purger(liste, active)
                try {
                    val nombre = ecrire(liste, active + 1, chaines)
                    if (nombre > 0) basculer(liste, active + 1, infos())
                    nombre
                } finally {
                    withContext(NonCancellable) { nettoyer(liste) }
                }
            }
        }

    suspend fun chaines(
        liste: Long,
        depuis: Int,
        nombre: Int,
    ): List<Chaine> = requetes.chaines(liste, depuis, nombre)

    suspend fun adresse(chaine: Long): String? =
        withContext(Dispatchers.IO) { requetes.adresse(chaine)?.let { coffre.lire()?.dechiffrer(ADRESSE, it) } }

    suspend fun details(chaine: Long): Details? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.details(chaine)
            val chiffre = coffre.lire()
            ligne?.let {
                val logo = it.logo?.let { secret -> chiffre?.dechiffrer(LOGO, secret) }
                val source = it.relectureSource?.let { secret -> chiffre?.dechiffrer(RELECTURE, secret) }
                Details(logo, it.tvg, source)
            }
        }

    suspend fun guide(liste: Long): Guide? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.liste(liste)
            val texte = ligne?.guide?.let { coffre.lire()?.dechiffrer(GUIDE, it) }
            ligne?.let { Guide(texte?.lines().orEmpty(), it.fuseau) }
        }

    suspend fun marquerFavori(
        chaine: Long,
        favori: Boolean,
    ) = if (favori) requetes.ajouterFavori(chaine) else requetes.retirerFavori(chaine)

    suspend fun favoris(liste: Long): List<Chaine> = requetes.favoris(liste)

    suspend fun reglage(cle: String): String? = requetes.reglage(cle)

    /** [valeur] nulle : le réglage revient à sa valeur de départ. */
    suspend fun regler(
        cle: String,
        valeur: String?,
    ) = if (valeur == null) requetes.oublierReglage(cle) else requetes.regler(LigneReglage(cle, valeur))

    fun fermer() = base.close()

    private suspend fun basculer(
        liste: Long,
        generation: Int,
        infos: InfosListe,
    ) {
        val adresses = infos.guides.joinToString("\n").ifEmpty { null }
        val guide = adresses?.let { coffre.ecrire().chiffrer(GUIDE, it) }
        check(requetes.basculer(liste, generation, guide, infos.fuseau) == 1) { "liste supprimée" }
    }

    private suspend fun ecrire(
        liste: Long,
        generation: Int,
        chaines: Sequence<ChaineImportee>,
    ): Int {
        val chiffre = coffre.ecrire()
        var ordre = 0
        for (lot in chaines.chunked(LOT_AJOUT)) {
            currentCoroutineContext().ensureActive()
            // Chiffré hors de la transaction, pour qu'elle reste très courte.
            val lignes = lot.map { it.enLigne(liste, generation, ordre++, chiffre) }
            requetes.ajouterChaines(lignes)
        }
        return ordre
    }

    /** Un échec ici ne doit pas masquer le résultat de l'import : le suivant nettoiera. */
    private suspend fun nettoyer(liste: Long) {
        try {
            requetes.liste(liste)?.let { purger(liste, it.generation) }
        } catch (_: SQLException) {
            Unit
        }
    }

    private suspend fun purger(
        liste: Long,
        garder: Int,
    ) {
        while (requetes.purger(liste, garder, LOT_PURGE) == LOT_PURGE) Unit
    }
}

private fun Chiffre.acces(ligne: LigneListe): Acces? = dechiffrer(ACCES, ligne.acces)?.let(Acces::depuis)

private fun ChaineImportee.enLigne(
    liste: Long,
    generation: Int,
    ordre: Int,
    chiffre: Chiffre,
) = LigneChaine(
    id = 0,
    liste = liste,
    generation = generation,
    ordre = ordre,
    nom = nom,
    groupe = groupe,
    cle = cle,
    empreinte = repere?.let(chiffre::empreinte).orEmpty(),
    adresse = adresse?.let { chiffre.chiffrer(ADRESSE, it) },
    numero = numero,
    logo = logo?.let { chiffre.chiffrer(LOGO, it) },
    tvg = tvg,
    relecture = relecture?.mode,
    relectureJours = relecture?.jours ?: 0,
    relectureSource = relecture?.source?.let { chiffre.chiffrer(RELECTURE, it) },
)
