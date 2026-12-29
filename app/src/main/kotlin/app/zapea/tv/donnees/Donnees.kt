package app.zapea.tv.donnees

import android.database.SQLException
import app.zapea.coeur.guide.Recherche
import app.zapea.coeur.guide.cleGuide
import app.zapea.coeur.guide.simplifier
import app.zapea.coeur.lecture.FormatImage
import app.zapea.coeur.lecture.Vue
import app.zapea.coeur.listes.Abonnement
import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.CompteXtream
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Historique
import app.zapea.coeur.listes.InfosListe
import app.zapea.coeur.listes.Moment
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.cleGroupe
import app.zapea.coeur.listes.famille
import app.zapea.coeur.listes.nettoyerNom
import app.zapea.coeur.listes.relectureM3u
import app.zapea.coeur.listes.repereAbonnement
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
import java.security.SecureRandom
import java.util.TimeZone

internal const val ACCES = "acces"
internal const val ADRESSE = "adresse"
internal const val LOGO = "logo"
internal const val GUIDE = "guide"
internal const val RELECTURE = "relecture"

/** Adresse réservée aux exemples : elle n'est pas de la maison, et rien n'y est jamais demandé. */
private const val ORIGINE_INCONNUE = "http://192.0.2.1/"
private const val LOT_AJOUT = 200
private const val MOTS_CHAINE = 4
internal const val RESULTATS_MAX = 60
private const val LOT_PURGE = 500
private const val OCTETS_REPERE = 32

/** Début de la clé d'un groupe, écrite par [cleGroupe]. */
private const val GROUPE = "g:"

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
)

class Guide(
    val adresses: List<String>,
    val fuseau: String?,
)

sealed interface Passage {
    /**
     * [origine] : pour un film ou un épisode, adresse de la liste d'où il vient. Venue d'internet, elle ne peut pas
     * viser la maison (D-29). Nulle pour une chaîne, ou pour une liste donnée en fichier.
     */
    class Libre(
        val adresse: String,
        val origine: String? = null,
    ) : Passage

    data object Verrouille : Passage

    /** Chaîne disparue, ou identifiants à saisir de nouveau. */
    data object Illisible : Passage

    data object SansRelecture : Passage

    /** Fichiers d'un enregistrement, à relire. [dossier] : repère à retrouver parmi les dossiers présents. */
    class Enregistre(
        val dossier: String,
        val nom: String,
        val parties: Int,
        val coutures: List<Long>,
    ) : Passage
}

data class Verrou(
    val liste: Long,
    val nomListe: String,
    val trace: Trace,
    val nom: String,
    /** Ne protège plus aucune chaîne, ni aucune catégorie de films ou de séries. */
    val sansChaine: Boolean,
) {
    val groupe: Boolean get() = trace.cle == cleGroupe(nom)
}

/** Seul accès aux données gardées sur la box. Aucune adresse n'en sort sans être demandée. */
class Donnees(
    private val base: Base,
    enveloppe: Enveloppe,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    private val requetes = base.requetes()
    private val requetesCatalogue = base.requetesCatalogue()
    private val coffre = Coffre(requetes, enveloppe)
    private val unSeulImport = Mutex()

    /**
     * Reconnaît deux listes du même abonnement. Clé neuve à chaque ouverture de l'application : ses empreintes ne sont
     * ni écrites ni journalisées. Celle du coffre change avec une restauration, et une place tenue se perdrait.
     */
    private val reperes = Chiffre(ByteArray(OCTETS_REPERE).also(SecureRandom()::nextBytes))
    val guides = DonneesGuide(base.requetesGuide(), coffre, this, horloge)
    val films = DonneesCatalogue(requetesCatalogue, coffre, this, horloge)
    val repertoire = DonneesRepertoire(base.requetesRepertoire(), horloge)
    val positions = DonneesPositions(base.requetesPositions(), coffre, horloge)
    val favoris = DonneesFavoris(base.requetesPositions(), coffre, horloge)
    val enregistrements = DonneesEnregistrements(base.requetesEnregistrements(), horloge)
    val sauvegarde = DonneesSauvegarde(base, coffre, unSeulImport, this, horloge)
    private val ecritures = MutableStateFlow(0)

    /** Change à chaque écriture qui touche les listes : à observer pour rafraîchir un écran. */
    val changements: StateFlow<Int> = ecritures
    private val marques = MutableStateFlow(0)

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
        // Les guides ajoutés n'ont rien gardé pour elle pendant son absence.
        if (active) guides.perimerAjoutes()
        signaler()
    }

    /** Invisible tout de suite, puis effacée par lots avec ses favoris. */
    suspend fun supprimer(liste: Long) {
        withContext(Dispatchers.IO + NonCancellable) {
            requetes.retirer(liste)
            signaler()
            unSeulImport.withLock { purger(liste, AUCUNE) }
            films.purgerListe(liste)
            requetes.effacer(liste)
            guides.nettoyer()
            signaler()
        }
    }

    /** Finit ce qu'une coupure a interrompu : premier import jamais réussi, suppression ou restauration. */
    suspend fun retirerInachevees() {
        requetes.listes().filter { it.generation <= 0 }.forEach { supprimer(it.id) }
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

    /** Listes actives qui ont des chaînes, sans lire leurs identifiants : l'accueil n'attend pas le coffre. */
    suspend fun listesMontrees(): List<Long> = requetes.listesMontrees()

    /** Désactivées comprises. */
    suspend fun nombreListes(): Int = requetes.nombreListes()

    suspend fun acces(liste: Long): Acces? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.liste(liste)?.takeIf { it.generation >= 0 }
            ligne?.let { coffre.lire()?.acces(it) }
        }

    /**
     * Adresse d'où vient la liste : ce qu'elle annonce ne peut pas viser la maison si elle est sur internet.
     * D'un fichier, ou si elle ne se lit plus, on ne sait rien : elle est traitée comme venant d'internet. De même si
     * son import venait d'internet : le propriétaire d'un nom peut ensuite le faire désigner un appareil de la maison.
     */
    suspend fun origine(liste: Long): String {
        if (requetes.liste(liste)?.maison == false) return ORIGINE_INCONNUE
        return when (val acces = acces(liste)) {
            is Acces.M3u -> acces.adresse
            is Acces.Xtream -> CompteXtream(acces).compte
            else -> ORIGINE_INCONNUE
        }
    }

    /** Abonnement de cette liste, et vidéos qu'il permet à la fois : une seule si aucune de ses listes ne le dit. */
    suspend fun abonnement(liste: Long): Abonnement =
        withContext(Dispatchers.IO) {
            val cles = clesAbonnement()
            // Un fichier, ou une liste qui ne se lit plus : elle ne ressemble qu'à elle-même.
            val cle = cles.entries.firstOrNull { it.key.id == liste }?.value ?: "liste $liste"
            Abonnement(cle, cles.filterValues { it == cle }.keys.firstNotNullOfOrNull { it.connexions } ?: 1)
        }

    /**
     * Ce que le fournisseur vient de dire du compte [acces], écrit sur toutes ses listes : elles ne se contredisent
     * jamais. Une réponse arrivée après un changement d'identifiants ne touche pas le nouveau compte.
     */
    suspend fun noterConnexions(
        acces: Acces,
        nombre: Int?,
    ) {
        try {
            withContext(Dispatchers.IO) {
                val cle = repereAbonnement(acces)?.let(reperes::empreinte)
                val siennes = clesAbonnement().filterValues { it == cle }.keys
                requetes.noterConnexions(siennes.map { it.id }, nombre)
            }
        } catch (_: SQLException) {
            // Mémoire pleine : le dernier nombre connu reste.
        }
    }

    /** Listes dont l'abonnement se reconnaît, avec son empreinte. */
    private suspend fun clesAbonnement(): Map<LigneListe, String> {
        val chiffre = coffre.lire() ?: return emptyMap()
        val lues = requetes.listes().map { it to chiffre.acces(it)?.let(::repereAbonnement) }
        return lues.mapNotNull { (ligne, repere) -> repere?.let { ligne to reperes.empreinte(it) } }.toMap()
    }

    /** Nulle si la chaîne n'existe plus. */
    suspend fun listeDe(chaine: Long): Long? = requetes.presente(chaine)?.liste

    suspend fun remplacerAcces(
        liste: Long,
        acces: Acces,
    ) {
        withContext(Dispatchers.IO) {
            // Avant le changement : une coupure entre les deux ne coûte qu'un rechargement.
            if (!memeCatalogue(requetes.liste(liste)?.type, acces(liste), acces)) {
                films.oublier(liste)
                // Les mêmes numéros désignent maintenant d'autres catégories.
                if (requetesCatalogue.verrousDeCategories(liste) > 0) regler(VERROUS_A_REVOIR, "oui")
            }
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
                check(active >= 0) { "liste supprimée" }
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

    suspend fun nombreChaines(
        liste: Long,
        groupe: String?,
    ): Int = requetes.nombreChaines(liste, groupe)

    suspend fun groupes(liste: Long): List<Groupe> = requetes.groupes(liste)

    /** Place de la chaîne dans ses favoris, son groupe, ou toute la liste si [groupe] est nul. */
    suspend fun rang(
        chaine: Chaine,
        groupe: String?,
        favoris: Boolean = false,
    ): Int =
        if (favoris) {
            requetes.rangFavori(chaine.liste, chaine.ordre)
        } else {
            requetes.rang(chaine.liste, groupe, chaine.ordre)
        }

    /** Suivante ou précédente des favoris, du groupe ou de la liste, en boucle. */
    suspend fun voisine(
        chaine: Chaine,
        groupe: String?,
        suivante: Boolean,
        favoris: Boolean = false,
    ): Chaine? {
        val liste = chaine.liste
        return when {
            favoris && suivante -> requetes.favoriApres(liste, chaine.ordre) ?: requetes.favoriApres(0, -1)
            favoris ->
                requetes.favoriAvant(liste, chaine.ordre) ?: requetes.favoriAvant(Long.MAX_VALUE, Int.MAX_VALUE)
            suivante -> requetes.apres(liste, groupe, chaine.ordre) ?: requetes.apres(liste, groupe, -1)
            else -> requetes.avant(liste, groupe, chaine.ordre) ?: requetes.avant(liste, groupe, Int.MAX_VALUE)
        }
    }

    suspend fun pageFavoris(
        depuis: Int,
        nombre: Int,
    ): List<Chaine> = requetes.pageFavoris(depuis, nombre)

    suspend fun nombreFavoris(): Int = requetes.nombreFavoris()

    /** La même chaîne telle qu'elle est maintenant, même après une mise à jour. [accord] : avec son vrai nom. */
    suspend fun actuelle(
        chaine: Chaine,
        accord: Accord? = null,
    ): Chaine? {
        val trouvee = requetes.visible(chaine.id) ?: retrouver(chaine.liste, chaine.trace) ?: return null
        return if (accord == null) trouvee else trouvee.copy(nom = requetes.vraiNom(trouvee.id) ?: trouvee.nom)
    }

    /** Nul si la chaîne n'existe plus, ou si sa liste est supprimée ou désactivée. */
    suspend fun retrouver(
        liste: Long,
        trace: Trace,
    ): Chaine? = requetes.retrouver(liste, trace.cle, trace.empreinte)

    /** Ces chaînes telles qu'elles sont maintenant, nulles si elles n'existent plus. Chaque liste est lue une fois. */
    suspend fun retrouver(vues: List<Vue>): Map<Vue, Chaine?> {
        val trouvees = mutableMapOf<Vue, Chaine?>()
        for ((liste, siennes) in vues.groupBy { it.liste }) {
            val traces = siennes.map { it.trace }
            val empreintes = traces.map { it.empreinte }.filter { it.isNotEmpty() }
            val lues = requetes.parTraces(liste, traces.map { it.cle }, empreintes)
            siennes.associateWithTo(trouvees) { lues.laMeilleure(it.trace) }
        }
        return trouvees
    }

    /** Une chaîne verrouillée est trouvée, mais sans son nom ni son numéro : elle passe en dernier. */
    suspend fun chercher(recherche: Recherche): List<Chaine> {
        val mots = List(MOTS_CHAINE) { recherche.mots.getOrNull(it).orEmpty() }
        val trouvees = requetes.chercher(mots[0], mots[1], mots[2], mots[3], RESULTATS_MAX)
        return trouvees.map { if (it.verrouillee) it.copy(numero = null, groupe = "") else it }
    }

    suspend fun parNumero(numero: Int): List<Chaine> = requetes.parNumero(numero)

    suspend fun auHasard(nombre: Int): List<Long> = requetes.auHasard(nombre)

    /** Adresse de lecture d'une chaîne libre ; nulle si elle est verrouillée ou illisible. */
    suspend fun adresse(chaine: Long): String? = (passage(chaine) as? Passage.Libre)?.adresse

    /**
     * Seule porte vers l'adresse d'une chaîne : verrouillée, elle ne sort pas sans [accord].
     * Celle d'un compte Xtream est construite ici, jamais enregistrée.
     */
    suspend fun passage(
        chaine: Long,
        accord: Accord? = null,
        moment: Moment? = null,
    ): Passage =
        withContext(Dispatchers.IO) {
            val ligne = requetes.adresse(chaine)
            // Avant toute autre question : une chaîne verrouillée ne dit même pas ce qui peut être revu.
            if (ligne != null && ligne.verrouillee && accord == null) return@withContext Passage.Verrouille
            val adresse = ligne?.let { adresseDe(it, moment) }
            when {
                adresse != null -> Passage.Libre(adresse)
                moment != null -> Passage.SansRelecture
                else -> Passage.Illisible
            }
        }

    /** [moment] : période à revoir ; nul pour le direct. */
    private suspend fun adresseDe(
        ligne: LigneAdresse,
        moment: Moment?,
    ): String? {
        val chiffre = coffre.lire() ?: return null
        val directe = ligne.adresse?.let { chiffre.dechiffrer(ADRESSE, it) }
        if (ligne.adresse == null) {
            val liste = requetes.liste(ligne.liste)
            val acces = liste?.let { chiffre.acces(it) } as? Acces.Xtream ?: return null
            val compte = CompteXtream(acces)
            return if (moment == null) compte.direct(ligne.cle) else compte.relecture(ligne.cle, moment, liste.fuseau)
        }
        if (moment == null || directe == null) return directe
        val source = ligne.relectureSource?.let { chiffre.dechiffrer(RELECTURE, it) }
        return relectureM3u(directe, ligne.relecture.orEmpty(), source, moment, TimeZone.getDefault())
    }

    /** Rien pour une chaîne verrouillée. */
    suspend fun details(chaine: Long): Details? =
        withContext(Dispatchers.IO) {
            val ligne = requetes.details(chaine)?.takeIf { !it.verrouillee }
            val chiffre = coffre.lire()
            ligne?.let {
                val logo = it.logo?.let { secret -> chiffre?.dechiffrer(LOGO, secret) }
                Details(logo, it.tvg)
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

    /** Change à chaque favori, masquage ou verrou : à observer pour rafraîchir un écran. */
    val marquages: StateFlow<Int> = marques

    /** Un verrou se pose ici, mais ne se retire qu'avec [deverrouiller]. Faux si rien n'a été écrit. */
    suspend fun marquer(
        chaine: Long,
        genre: Genre,
        oui: Boolean,
    ): Boolean {
        require(oui || genre != Genre.VERROU)
        val faite = withContext(NonCancellable) { requetes.changerMarque(chaine, genre, oui) }
        marques.update { it + 1 }
        return faite
    }

    /** Une mise à jour a pu changer la liste depuis que [chaine] a été lue. Faux si elle n'existe plus. */
    suspend fun marquer(
        chaine: Chaine,
        genre: Genre,
        oui: Boolean,
    ): Boolean = actuelle(chaine)?.let { marquer(it.id, genre, oui) } ?: false

    /** Vaut aussi pour les chaînes ajoutées plus tard dans ce groupe. */
    suspend fun marquerGroupe(
        liste: Long,
        groupe: String,
        genre: Genre,
        oui: Boolean,
    ) {
        require(genre == Genre.MASQUE || (genre == Genre.VERROU && oui))
        val marque = listOf(LigneMarque(liste, genre, cleGroupe(groupe), ""))
        changerMarques(liste, if (oui) marque else emptyList(), if (oui) emptyList() else marque)
    }

    /** Vrai si la chaîne porte elle-même cette marque, et pas seulement son groupe. */
    suspend fun porte(
        chaine: Long,
        genre: Genre,
    ): Boolean = requetes.porte(chaine, genre)

    /** Libère aussi ses doublons, sinon ils la reverrouilleraient. Faux si son groupe la garde verrouillée. */
    suspend fun deverrouiller(
        chaine: Long,
        @Suppress("UNUSED_PARAMETER") accord: Accord,
    ): Boolean {
        val ligne = requetes.presente(chaine) ?: return false
        retirerVerrous(ligne.liste, setOf(Trace(ligne.cle, ligne.empreinte)))
        return requetes.visible(chaine)?.verrouillee == false
    }

    /** Libère le groupe et chacune de ses chaînes. */
    suspend fun deverrouillerGroupe(
        liste: Long,
        groupe: String,
        @Suppress("UNUSED_PARAMETER") accord: Accord,
    ) {
        val generation = requetes.liste(liste)?.generation ?: return
        val traces = requetes.traces(liste, generation, groupe)
        retirerVerrous(liste, traces.toSet() + Trace(cleGroupe(groupe), ""))
    }

    /** Vaut aussi pour les titres qui y viendront plus tard. Faux si elle n'existe plus. */
    suspend fun verrouillerCategorie(categorie: Long): Boolean {
        val ligne = requetesCatalogue.categorie(categorie) ?: return false
        if (ligne.verrou.startsWith(GROUPE)) {
            marquerGroupe(ligne.liste, ligne.verrou.removePrefix(GROUPE), Genre.VERROU, true)
        } else {
            changerMarques(ligne.liste, listOf(LigneMarque(ligne.liste, Genre.VERROU, ligne.verrou, "")), emptyList())
        }
        return true
    }

    /** Pour une liste M3U, libère aussi les chaînes du même groupe. */
    suspend fun deverrouillerCategorie(
        categorie: Long,
        accord: Accord,
    ) {
        val ligne = requetesCatalogue.categorie(categorie) ?: return
        if (ligne.verrou.startsWith(GROUPE)) {
            deverrouillerGroupe(ligne.liste, ligne.verrou.removePrefix(GROUPE), accord)
        } else {
            retirerVerrous(ligne.liste, setOf(Trace(ligne.verrou, "")))
        }
    }

    private suspend fun retirerVerrous(
        liste: Long,
        depart: Set<Trace>,
    ) {
        val poses = requetes.marques(liste).filter { it.genre == Genre.VERROU }
        val liees = famille(depart, poses.map { Trace(it.cle, it.empreinte) })
        changerMarques(liste, emptyList(), poses.filter { Trace(it.cle, it.empreinte) in liees })
    }

    private suspend fun changerMarques(
        liste: Long,
        ajoutees: List<LigneMarque>,
        retirees: List<LigneMarque>,
    ) {
        withContext(NonCancellable) { requetes.changerMarques(liste, ajoutees, retirees) }
        marques.update { it + 1 }
    }

    suspend fun masquees(
        depuis: Int,
        nombre: Int,
    ): List<Masquee> = requetes.masquees(depuis, nombre)

    suspend fun nombreVerrous(): Int = requetes.nombreVerrous()

    /** Vrai s'il faut le code parental pour ajouter ou supprimer une liste, ou en changer le contenu. */
    suspend fun accordRequis(): Boolean = requetes.accordRequis()

    suspend fun nombreVerrousSansChaine(): Int = requetes.listes().sumOf { sansChaine(it).size }

    private suspend fun sansChaine(liste: LigneListe): List<LigneMarque> =
        if (liste.generation <= 0) emptyList() else requetes.verrousSansChaine(liste.id, liste.generation)

    /** Vrai après un changement de compte, tant que des verrous de catégorie posés avant n'ont pas été revus. */
    suspend fun verrousARevoir(): Boolean =
        requetes.reglage(VERROUS_A_REVOIR) != null && requetesCatalogue.verrousDeCategories(null) > 0

    /** Seulement avec le code : un enfant ne doit pas pouvoir faire taire cet avis. */
    suspend fun verrousRevus(
        @Suppress("UNUSED_PARAMETER") accord: Accord,
    ) {
        regler(VERROUS_A_REVOIR, null)
        marques.update { it + 1 }
    }

    /** Avec leurs vrais noms. */
    suspend fun verrous(
        @Suppress("UNUSED_PARAMETER") accord: Accord,
    ): List<Verrou> =
        requetes.listes().filter { it.generation > 0 }.flatMap { liste ->
            val lus = requetes.nomsVerrouilles(liste.id, liste.generation)
            val noms = lus.associate { Trace(it.cle, it.empreinte) to it.nom }
            val categories = requetesCatalogue.toutesLesCategories(liste.id).associate { it.verrou to it.nom }
            val perdus = sansChaine(liste).map { Trace(it.cle, it.empreinte) }.toSet()
            val poses = requetes.marques(liste.id).filter { it.genre == Genre.VERROU }
            poses.map {
                val trace = Trace(it.cle, it.empreinte)
                val nom = noms[trace] ?: categories[it.cle] ?: nomDeCle(it.cle)
                Verrou(liste.id, liste.nom, trace, nom, trace in perdus)
            }
        }

    /** Verrou de la liste des réglages : chaîne, groupe, ou marque restée sans chaîne. */
    suspend fun retirerVerrou(
        verrou: Verrou,
        accord: Accord,
    ) {
        if (verrou.groupe) {
            deverrouillerGroupe(verrou.liste, verrou.nom, accord)
        } else {
            retirerVerrous(verrou.liste, setOf(verrou.trace))
        }
    }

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

    /** Après une restauration : tous les écrans relisent tout. */
    internal fun toutAChange() {
        signaler()
        marques.update { it + 1 }
    }

    /** Nom retrouvé dans la clé d'une chaîne M3U ou d'un groupe ; pour un compte Xtream, son numéro. */
    private fun nomDeCle(cle: String): String =
        when {
            cle.startsWith("m:") -> cle.substringAfter('|')
            else -> cle.drop(2)
        }

    private suspend fun basculer(
        liste: Long,
        generation: Int,
        nombre: Int,
        infos: InfosListe,
    ) {
        val adresses = infos.guides.joinToString("\n").ifEmpty { null }
        val guide = adresses?.let { coffre.ecrire().chiffrer(GUIDE, it) }
        val premiere = requetes.liste(liste)?.importee == null
        val quand = horloge()
        val faite =
            requetes.basculer(liste, generation, guide, infos.fuseau, quand, nombre, infos.ignorees, infos.maison)
        check(faite) { "liste supprimée" }
        if (premiere) guides.perimerAjoutes()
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

/**
 * Faux si les titres gardés ne valent plus rien : autre serveur, autre utilisateur, ou ancien compte illisible.
 * Les films d'une liste M3U sont remplacés par son import, qui a besoin des anciens pour en suivre les verrous.
 */
private fun memeCatalogue(
    type: TypeListe?,
    avant: Acces?,
    apres: Acces,
): Boolean =
    when {
        avant is Acces.Xtream && apres is Acces.Xtream -> CompteXtream(avant).memeCompte(CompteXtream(apres))
        else -> type != TypeListe.XTREAM && apres !is Acces.Xtream
    }

/** Même ordre que [Requetes.retrouver] : clé et adresse, clé seule, adresse seule, puis le rang. */
private fun List<Chaine>.laMeilleure(trace: Trace): Chaine? {
    val adresse = trace.empreinte.ifEmpty { null }
    val semblables = filter { it.cle == trace.cle || it.empreinte == adresse }
    val ordre =
        compareByDescending<Chaine> { it.trace == trace }
            .thenByDescending { it.cle == trace.cle }
            .thenBy { it.ordre }
    return semblables.minWithOrNull(ordre)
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

internal fun Chiffre.acces(ligne: LigneListe): Acces? = dechiffrer(ACCES, ligne.acces)?.let(Acces::depuis)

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
    nomSimple = simplifier(nom),
    groupe = groupe,
    cle = cle,
    empreinte = repere?.let(chiffre::empreinte).orEmpty(),
    adresse = adresse?.let { chiffre.chiffrer(ADRESSE, it) },
    numero = numero,
    logo = logo?.let { chiffre.chiffrer(LOGO, it) },
    tvg = tvg,
    canal = cleGuide(tvg, nom),
    relecture = relecture?.mode,
    relectureJours = relecture?.jours ?: 0,
    relectureSource = relecture?.source?.let { chiffre.chiffrer(RELECTURE, it) },
)
