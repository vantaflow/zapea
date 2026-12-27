package app.zapea.tv.donnees

import android.database.SQLException
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Historique
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.nettoyerNom
import app.zapea.coeur.secrets.Acces
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.coeur.secrets.Chiffre
import app.zapea.coeur.secrets.TypeListe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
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

/** Aucune génération à garder. */
private const val AUCUNE = -1

/** [aRessaisir] : les identifiants ne se lisent plus, mais favoris et réglages sont intacts. */
data class Liste(
    val id: Long,
    val nom: String,
    val type: TypeListe,
    val aRessaisir: Boolean,
    /** Fausse tant que le premier import n'a pas réussi, ou pendant une suppression. */
    val prete: Boolean,
    val active: Boolean,
    val chaines: Int,
    val ignorees: Int,
    val historique: Historique,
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
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val requetes = base.requetes()
    private val coffre = Coffre(requetes, enveloppe)
    private val unSeulImport = Mutex()
    private val ecritures = MutableStateFlow(0)

    /** Change à chaque écriture qui touche les listes : à observer pour rafraîchir un écran. */
    val changements: StateFlow<Int> = ecritures

    suspend fun ajouterListe(
        nom: String,
        acces: Acces,
    ): Long =
        withContext(Dispatchers.IO) {
            val secret = coffre.ecrire().chiffrer(ACCES, acces.enTexte())
            val ligne = LigneListe(0, nettoyerNom(nom), acces.type, secret, generation = 0)
            requetes.ajouterListe(ligne).also { signaler() }
        }

    suspend fun renommer(
        liste: Long,
        nom: String,
    ) {
        val propre = nettoyerNom(nom)
        if (propre.isNotEmpty()) requetes.renommer(liste, propre)
        signaler()
    }

    suspend fun activer(
        liste: Long,
        active: Boolean,
    ) {
        requetes.activer(liste, active)
        signaler()
    }

    /** Invisible tout de suite, puis effacée par lots avec ses favoris. */
    suspend fun supprimer(liste: Long) {
        withContext(Dispatchers.IO + NonCancellable) {
            requetes.retirer(liste)
            signaler()
            unSeulImport.withLock { purger(liste, AUCUNE) }
            requetes.effacer(liste)
            signaler()
        }
    }

    /** Finit ce qu'une coupure a interrompu : premier import jamais réussi, ou suppression à moitié faite. */
    suspend fun retirerInachevees() {
        requetes.listes().filter { it.generation == 0 }.forEach { supprimer(it.id) }
    }

    suspend fun noterEchec(
        liste: Long,
        raison: CauseEchec,
    ) {
        try {
            requetes.noterEchec(liste, horloge(), raison)
        } catch (_: SQLException) {
            // Mémoire pleine : l'échec est déjà rendu à l'appelant.
        }
        signaler()
    }

    suspend fun listes(): List<Liste> =
        withContext(Dispatchers.IO) {
            val lignes = requetes.listes()
            val chiffre = if (lignes.isEmpty()) null else coffre.lire()
            lignes.map { it.enListe(aRessaisir = chiffre?.acces(it) == null) }
        }

    suspend fun acces(liste: Long): Acces? =
        withContext(Dispatchers.IO) { requetes.liste(liste)?.let { coffre.lire()?.acces(it) } }

    suspend fun remplacerAcces(
        liste: Long,
        acces: Acces,
    ) {
        withContext(Dispatchers.IO) {
            // Choisir un fichier ne redonne aucun identifiant : la clé des autres listes doit survivre.
            val chiffre = coffre.ecrire(ressaisie = acces !is Acces.Fichier)
            requetes.changerAcces(liste, acces.type, chiffre.chiffrer(ACCES, acces.enTexte()))
            signaler()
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
                val active = checkNotNull(requetes.liste(liste)) { "liste absente" }.generation
                purger(liste, active)
                try {
                    val nombre = ecrire(liste, active + 1, chaines)
                    if (nombre > 0) basculer(liste, active + 1, nombre, infos())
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
        groupe: String? = null,
    ): List<Chaine> = requetes.chaines(liste, depuis, nombre, groupe)

    suspend fun groupes(liste: Long): List<Groupe> = requetes.groupes(liste)

    /** Place de la chaîne dans son groupe, ou dans toute la liste si [groupe] est nul. */
    suspend fun rang(
        chaine: Chaine,
        groupe: String?,
    ): Int = requetes.rang(chaine.liste, groupe, chaine.ordre)

    /** Suivante ou précédente du groupe, en boucle. */
    suspend fun voisine(
        chaine: Chaine,
        groupe: String?,
        suivante: Boolean,
    ): Chaine? =
        if (suivante) {
            requetes.apres(chaine.liste, groupe, chaine.ordre) ?: requetes.apres(chaine.liste, groupe, -1)
        } else {
            requetes.avant(chaine.liste, groupe, chaine.ordre) ?: requetes.avant(chaine.liste, groupe, Int.MAX_VALUE)
        }

    /** La même chaîne telle qu'elle est maintenant, même après une mise à jour de la liste. */
    suspend fun actuelle(chaine: Chaine): Chaine? = requetes.visible(chaine.id) ?: retrouver(chaine.liste, chaine.trace)

    /** Nul si la chaîne n'existe plus, ou si sa liste est supprimée ou désactivée. */
    suspend fun retrouver(
        liste: Long,
        trace: Trace,
    ): Chaine? = requetes.retrouver(liste, trace.cle, trace.empreinte)

    suspend fun parNumero(numero: Int): List<Chaine> = requetes.parNumero(numero)

    suspend fun auHasard(nombre: Int): List<Long> = requetes.auHasard(nombre)

    /** Adresse de lecture, demandée au moment d'ouvrir. Celle d'un compte Xtream est construite, jamais enregistrée. */
    suspend fun adresse(chaine: Long): String? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.adresse(chaine)
            val chiffre = coffre.lire()
            when {
                ligne == null || chiffre == null -> null
                ligne.adresse != null -> chiffre.dechiffrer(ADRESSE, ligne.adresse)
                else -> {
                    val compte = requetes.liste(ligne.liste)?.let { chiffre.acces(it) } as? Acces.Xtream
                    compte?.let { CompteXtream(it).direct(ligne.cle) }
                }
            }
        }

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

    suspend fun formatImage(chaine: Long): FormatImage = FormatImage.depuis(requetes.genres(chaine))

    suspend fun reglerFormat(
        chaine: Long,
        format: FormatImage,
    ) = requetes.reglerFormat(chaine, format.genre)

    suspend fun marquerFavori(
        chaine: Long,
        favori: Boolean,
    ) = marquer(chaine, Genre.FAVORI, favori)

    suspend fun favoris(liste: Long): List<Chaine> = marquees(liste, Genre.FAVORI)

    suspend fun marquer(
        chaine: Long,
        genre: Genre,
        oui: Boolean,
    ) = if (oui) requetes.marquer(chaine, genre) else requetes.demarquer(chaine, genre)

    suspend fun marquees(
        liste: Long,
        genre: Genre,
    ): List<Chaine> = requetes.marquees(liste, genre)

    suspend fun reglage(cle: String): String? = requetes.reglage(cle)

    /** [valeur] nulle : le réglage revient à sa valeur de départ. */
    suspend fun regler(
        cle: String,
        valeur: String?,
    ) = if (valeur == null) requetes.oublierReglage(cle) else requetes.regler(LigneReglage(cle, valeur))

    fun fermer() = base.close()

    private fun signaler() = ecritures.update { it + 1 }

    private suspend fun basculer(
        liste: Long,
        generation: Int,
        nombre: Int,
        infos: InfosListe,
    ) {
        val adresses = infos.guides.joinToString("\n").ifEmpty { null }
        val guide = adresses?.let { coffre.ecrire().chiffrer(GUIDE, it) }
        val faite = requetes.basculer(liste, generation, guide, infos.fuseau, horloge(), nombre, infos.ignorees)
        check(faite) { "liste supprimée" }
        signaler()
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

private fun LigneListe.enListe(aRessaisir: Boolean) =
    Liste(
        id = id,
        nom = nom,
        type = type,
        aRessaisir = aRessaisir,
        prete = generation > 0,
        active = active,
        chaines = chaines,
        ignorees = ignorees,
        historique = Historique(importee, tentative, echec),
    )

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
