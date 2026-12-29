package app.zapea.tv.donnees

import app.zapea.coeur.guide.cleGuide
import app.zapea.coeur.guide.simplifier
import app.zapea.coeur.listes.Genre
import app.zapea.coeur.listes.Marque
import app.zapea.coeur.listes.Trace
import app.zapea.coeur.listes.nettoyerNom
import app.zapea.coeur.sauvegarde.DepuisFichier
import app.zapea.coeur.sauvegarde.Element
import app.zapea.coeur.sauvegarde.verrousAEcrire
import app.zapea.coeur.secrets.Chiffre
import app.zapea.coeur.secrets.Relecture
import app.zapea.coeur.secrets.TypeListe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val PAGE = 200

/** Import visible d'une liste restaurée. */
private const val PREMIERE = 1

/** Ce qu'une sauvegarde contient, ou ce qu'une restauration remplacera. */
data class Contenu(
    val listes: Int = 0,
    val favoris: Int = 0,
    val masques: Int = 0,
    val verrous: Int = 0,
    val guides: Int = 0,
    val code: Boolean = false,
    /** Films et séries favoris, comptés à part de ceux des chaînes. */
    val titres: Int = 0,
    /** Films et épisodes commencés ou vus. */
    val commences: Int = 0,
) {
    val vide: Boolean get() = this == Contenu(code = code)

    /** Un code sans aucun verrou compte aussi : le remplacer en silence livrerait les verrous à venir. */
    val protege: Boolean get() = code || verrous > 0
}

/** Sauvegarde lue en entier et contrôlée. Ses listes sont écrites, mais invisibles. */
class Preparee internal constructor(
    val quand: Long,
    val contenu: Contenu,
    internal val listes: List<Long>,
    internal val guides: List<String>,
    internal val reglages: Map<String, String>,
    internal val code: String?,
    internal val empreintes: ByteArray,
)

/** Tout ce qui part dans une sauvegarde, et son retour en deux temps : à côté, puis d'un coup. */
class DonneesSauvegarde internal constructor(
    base: Base,
    private val coffre: Coffre,
    private val unSeulImport: Mutex,
    private val donnees: Donnees,
    private val horloge: () -> Long,
) {
    private val requetes = base.requetes()
    private val propres = base.requetesSauvegarde()

    suspend fun contenu(): Contenu {
        val genres = propres.compterMarques().associate { it.genre to it.nombre }
        return Contenu(
            listes = donnees.listes().count { it.prete },
            favoris = genres[Genre.FAVORI] ?: 0,
            masques = genres[Genre.MASQUE] ?: 0,
            verrous = genres[Genre.VERROU] ?: 0,
            guides = propres.guidesAjoutes().size,
            code = requetes.reglage(CODE_PARENTAL) != null,
            titres = propres.compterTitres(),
            commences = propres.compterCommences(),
        )
    }

    /** À appeler avant de toucher au fichier de l'utilisateur. Lève [CoffreIndisponible] si rien ne pourra se lire. */
    suspend fun verifierCoffre() {
        withContext(Dispatchers.IO) { coffre.ecrire() }
    }

    /** Aucune mise à jour ne bascule pendant ce temps : la liste lue reste la même du début à la fin. */
    suspend fun exporter(ecrire: (Element) -> Unit) =
        withContext(Dispatchers.IO) {
            unSeulImport.withLock {
                val chiffre = coffre.ecrire()
                ecrire(Element.Debut(horloge()))
                ecrire(Element.CleEmpreintes(chiffre.cleEmpreinte))
                EMPORTES.forEach { cle -> requetes.reglage(cle)?.let { ecrire(Element.Reglage(cle, it)) } }
                requetes.reglage(CODE_PARENTAL)?.let { ecrire(Element.Code(it)) }
                requetes.listes().filter { it.generation > 0 }.forEach { exporterListe(it, chiffre, ecrire) }
                propres.guidesAjoutes().forEach { guide ->
                    val adresse = guide.adresse?.let { chiffre.dechiffrer(ADRESSE_GUIDE, it) }
                    if (adresse != null) ecrire(Element.Guide(adresse))
                }
            }
        }

    private suspend fun exporterListe(
        liste: LigneListe,
        chiffre: Chiffre,
        ecrire: (Element) -> Unit,
    ) {
        val parFichier = liste.type == TypeListe.FICHIER
        val fichier =
            if (parFichier) {
                val guides = liste.guide?.let { chiffre.dechiffrer(GUIDE, it) }
                DepuisFichier(guides?.lines().orEmpty(), liste.fuseau, liste.importee, liste.ignorees)
            } else {
                null
            }
        ecrire(Element.Liste(liste.nom, liste.type, chiffre.acces(liste), liste.active, fichier))
        var apres = 0L
        while (parFichier) {
            currentCoroutineContext().ensureActive()
            val page = propres.page(liste.id, liste.generation, apres, PAGE)
            page.forEach { ligne -> ligne.enElement(chiffre)?.let(ecrire) }
            apres = page.lastOrNull()?.id ?: break
        }
        requetes.marques(liste.id).forEach {
            ecrire(Element.Choix(Marque(it.genre, Trace(it.cle, it.empreinte))))
        }
        // Une version plus ancienne ignore ces lignes, et relit tout le reste.
        propres.favorisTitres(liste.id).forEach { ecrire(it.enElement(chiffre)) }
        currentCoroutineContext().ensureActive()
        propres.positions(liste.id).forEach { ecrire(it.enElement(chiffre)) }
    }

    /**
     * Écrit les listes à côté des autres, invisibles. [elements] ne finit normalement que si la sauvegarde
     * est complète : toute erreur ou annulation efface ce qui a été préparé.
     */
    suspend fun preparer(elements: Sequence<Element>): Preparee =
        withContext(Dispatchers.IO) {
            val travail = Preparation(coffre.ecrire())
            var reussi = false
            try {
                elements.forEach { travail.recevoir(it) }
                travail.finir().also { reussi = true }
            } finally {
                if (!reussi) abandonner(travail.listes)
            }
        }

    suspend fun abandonner(preparee: Preparee) = abandonner(preparee.listes)

    private suspend fun abandonner(listes: List<Long>) =
        withContext(NonCancellable) {
            listes.forEach { if (propres.retirerPreparee(it) == 1) donnees.supprimer(it) }
        }

    /**
     * Remplace tout d'un seul coup. Faux, sans rien changer, s'il faut le code parental de cette box et que
     * [accord] manque. [nouveauCode] : seulement sur une box sans code, à la place de celui de la sauvegarde.
     */
    suspend fun remplacer(
        preparee: Preparee,
        accord: Accord?,
        nouveauCode: String? = null,
    ): Boolean =
        withContext(Dispatchers.IO + NonCancellable) {
            val chiffre = coffre.ecrire()
            val guides =
                preparee.guides.map { LigneGuide(0, null, 0, chiffre.chiffrer(ADRESSE_GUIDE, it)) }
            val code = nouveauCode?.let(::empreinteNeuve) ?: preparee.code
            val reglages = preparee.reglages + listOfNotNull(code?.let { CODE_PARENTAL to it })
            val voulu =
                Remplacement(
                    listes = preparee.listes,
                    guides = guides,
                    reglages = reglages.map { LigneReglage(it.key, it.value) },
                    oublies = EMPORTES + CODE_PARENTAL + VUES + VERROUS_A_REVOIR + INDEX_DEPUIS,
                    permis = accord != null,
                    nouveauCode = nouveauCode != null,
                )
            val faite = coffre.adopter(preparee.empreintes) { propres.remplacer(voulu, it) }
            if (faite) donnees.toutAChange()
            faite
        }

    /** Reçoit les éléments dans l'ordre du fichier. */
    private inner class Preparation(
        private val chiffre: Chiffre,
    ) {
        val listes = mutableListOf<Long>()
        private var quand = 0L
        private var empreintes = ByteArray(0)
        private var code: String? = null
        private val reglages = mutableMapOf<String, String>()
        private val guides = mutableListOf<String>()
        private val genres = mutableMapOf<Genre, Int>()
        private var parFichier = false
        private var ordre = 0
        private val chaines = mutableListOf<LigneChaine>()
        private val marques = mutableListOf<LigneMarque>()
        private val favoris = mutableListOf<LigneFavoriTitre>()
        private val positions = mutableListOf<LignePosition>()
        private var titres = 0
        private var commences = 0

        suspend fun recevoir(element: Element) {
            when (element) {
                is Element.Debut -> quand = element.quand
                is Element.CleEmpreintes -> empreintes = element.cle
                is Element.Reglage -> if (element.cle in EMPORTES) reglages[element.cle] = element.valeur
                is Element.Code -> code = element.empreinte
                is Element.Liste -> commencer(element)
                is Element.Chaine -> {
                    chaines += element.enLigne(listes.last(), ordre++, chiffre)
                    if (chaines.size == PAGE) vider()
                }
                is Element.Choix -> {
                    val (genre, trace) = element.marque
                    marques += LigneMarque(listes.last(), genre, trace.cle, trace.empreinte)
                    genres[genre] = (genres[genre] ?: 0) + 1
                    if (marques.size == PAGE) vider()
                }
                is Element.FilmFavori -> {
                    favoris += element.enLigne(listes.last(), chiffre)
                    titres++
                    if (favoris.size == PAGE) vider()
                }
                is Element.Position -> {
                    positions += element.enLigne(listes.last(), chiffre)
                    commences++
                    if (positions.size == PAGE) vider()
                }
                is Element.Guide -> guides += element.adresse
                is Element.Fin -> Unit
            }
        }

        private suspend fun commencer(element: Element.Liste) {
            terminerListe()
            val fichier = element.fichier
            val adresses = fichier?.guides?.joinToString("\n")?.ifEmpty { null }
            val ligne =
                LigneListe(
                    id = 0,
                    nom = nettoyerNom(element.nom),
                    type = element.type,
                    // Vide : illisible, donc « à ressaisir ».
                    acces = element.acces?.let { chiffre.chiffrer(ACCES, it.enTexte()) } ?: ByteArray(0),
                    generation = 0,
                    guide = adresses?.let { chiffre.chiffrer(GUIDE, it) },
                    fuseau = fichier?.fuseau,
                    active = element.active,
                    importee = fichier?.importee,
                    tentative = fichier?.importee,
                    ignorees = fichier?.ignorees ?: 0,
                )
            // Le numéro est retenu même si l'utilisateur annule pendant l'écriture : il faudra l'effacer.
            withContext(NonCancellable) { listes += requetes.ajouterListe(ligne) }
            parFichier = element.type == TypeListe.FICHIER
            ordre = 0
        }

        private suspend fun vider() {
            currentCoroutineContext().ensureActive()
            if (chaines.isNotEmpty()) requetes.ajouterChaines(chaines.toList())
            if (marques.isNotEmpty()) requetes.garderMarques(marques.toList())
            if (favoris.isNotEmpty()) propres.ajouterFavorisTitres(favoris.toList())
            if (positions.isNotEmpty()) propres.ajouterPositions(positions.toList())
            chaines.clear()
            marques.clear()
            favoris.clear()
            positions.clear()
        }

        /** Les chaînes d'un fichier portent leurs marques avant d'être montrées : aucune ne paraît sans son verrou. */
        private suspend fun terminerListe() {
            vider()
            val liste = listes.lastOrNull() ?: return
            if (parFichier) {
                requetes.appliquer(liste, PREMIERE)
                propres.compterChaines(liste)
            }
        }

        suspend fun finir(): Preparee {
            terminerListe()
            val contenu =
                Contenu(
                    listes = listes.size,
                    favoris = genres[Genre.FAVORI] ?: 0,
                    masques = genres[Genre.MASQUE] ?: 0,
                    verrous = genres[Genre.VERROU] ?: 0,
                    guides = guides.size,
                    code = code != null,
                    titres = titres,
                    commences = commences,
                )
            return Preparee(quand, contenu, listes.toList(), guides.toList(), reglages.toMap(), code, empreintes)
        }
    }
}

/** Nul si l'adresse ne se lit plus : la chaîne ne servirait à rien. */
private fun LigneChaine.enElement(chiffre: Chiffre): Element.Chaine? {
    val claire = adresse?.let { chiffre.dechiffrer(ADRESSE, it) ?: return null }
    return Element.Chaine(
        nom = nom,
        groupe = groupe,
        cle = cle,
        empreinte = empreinte,
        adresse = claire,
        numero = numero,
        logo = logo?.let { chiffre.dechiffrer(LOGO, it) },
        tvg = tvg,
        relecture =
            relecture?.let { mode ->
                Relecture(mode, relectureJours, relectureSource?.let { chiffre.dechiffrer(RELECTURE, it) })
            },
    )
}

/** Chiffrée avec la clé de cette box ; l'empreinte, elle, vient telle quelle de la sauvegarde. */
private fun Element.Chaine.enLigne(
    liste: Long,
    ordre: Int,
    chiffre: Chiffre,
) = LigneChaine(
    id = 0,
    liste = liste,
    generation = PREMIERE,
    ordre = ordre,
    // Le nom seulement : la clé et l'empreinte rattachent les verrous, elles restent intactes.
    nom = nettoyerNom(nom),
    nomSimple = simplifier(nettoyerNom(nom)),
    groupe = groupe,
    cle = cle,
    empreinte = empreinte,
    adresse = adresse?.let { chiffre.chiffrer(ADRESSE, it) },
    numero = numero,
    logo = logo?.let { chiffre.chiffrer(LOGO, it) },
    tvg = tvg,
    canal = cleGuide(tvg, nom),
    relecture = relecture?.mode,
    relectureJours = relecture?.jours ?: 0,
    relectureSource = relecture?.source?.let { chiffre.chiffrer(RELECTURE, it) },
)

/** Une affiche illisible manquera, rien de plus. Des verrous impossibles à écrire partent vides : il restera fermé. */
private fun LigneFavoriTitre.enElement(chiffre: Chiffre) =
    Element.FilmFavori(
        cle = cle,
        empreinte = empreinte,
        nom = nom,
        conteneur = conteneur,
        adulte = adulte,
        verrous = verrousAEcrire(clesDe(verrous)),
        affiche = affiche?.let { chiffre.dechiffrer(AFFICHE, it) },
        annee = annee,
        note = note,
        quand = quand,
    )

private fun LignePosition.enElement(chiffre: Chiffre) =
    Element.Position(
        cle = cle,
        empreinte = empreinte,
        titre = titre,
        nom = nom,
        conteneur = conteneur,
        adulte = adulte,
        verrous = verrousAEcrire(clesDe(verrous)),
        affiche = affiche?.let { chiffre.dechiffrer(AFFICHE, it) },
        saison = saison,
        episode = episode,
        positionMs = position,
        dureeMs = duree,
        vu = vu,
        quand = quand,
    )

private fun verrousLus(verrous: List<String>) = if (verrous.isEmpty()) "" else verrousDe(verrous.distinct())

/** Affiche chiffrée avec la clé de cette box ; clé et empreinte restent intactes : elles rattachent le titre. */
private fun Element.FilmFavori.enLigne(
    liste: Long,
    chiffre: Chiffre,
) = LigneFavoriTitre(
    liste = liste,
    cle = cle,
    empreinte = empreinte,
    nom = nettoyerNom(nom),
    conteneur = conteneur,
    adulte = adulte,
    verrous = verrousLus(verrous),
    annee = annee,
    note = note,
    affiche = affiche?.let { chiffre.chiffrer(AFFICHE, it) },
    quand = quand,
)

private fun Element.Position.enLigne(
    liste: Long,
    chiffre: Chiffre,
) = LignePosition(
    liste = liste,
    cle = cle,
    empreinte = empreinte,
    titre = titre,
    nom = nettoyerNom(nom),
    conteneur = conteneur,
    adulte = adulte,
    verrous = verrousLus(verrous),
    affiche = affiche?.let { chiffre.chiffrer(AFFICHE, it) },
    saison = saison,
    episode = episode,
    position = positionMs,
    duree = dureeMs,
    vu = vu,
    quand = quand,
)
