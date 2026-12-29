package app.zapea.tv.ecrans

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zapea.coeur.lecture.Fenetre
import app.zapea.coeur.lecture.Planche
import app.zapea.coeur.listes.Episode
import app.zapea.coeur.listes.Sorte
import app.zapea.tv.donnees.Accord
import app.zapea.tv.donnees.Avancement
import app.zapea.tv.donnees.Categorie
import app.zapea.tv.donnees.Commence
import app.zapea.tv.donnees.DonneesCatalogue
import app.zapea.tv.donnees.DonneesFavoris
import app.zapea.tv.donnees.Titre
import app.zapea.tv.donnees.Video
import app.zapea.tv.donnees.video
import app.zapea.tv.listes.BilanFiche

const val LIGNES_CATEGORIES = 9
private const val PAGE = 100
private const val PAGES_MAX = 5

/** Ce qui suffit à retrouver sa place. Aucun titre : Android garde ces valeurs hors de l'application. */
data class PlaceFilms(
    val sorte: Sorte,
    val categorie: Long,
    val rang: Int,
)

/** Rayon des favoris, en tête des catégories. Aucune catégorie de la base n'a ce numéro. */
private const val RAYON_FAVORIS = -1L

/** Vrai pour le rayon des favoris : rien n'y est demandé au fournisseur, et il ne se verrouille pas. */
internal val Categorie.favoris: Boolean get() = id == RAYON_FAVORIS

/**
 * Catégories à gauche, titres à droite, lus par pages. [favoris] : montrés en tête, s'il y en a ; nul, jamais. Ne
 * s'utilise que sur le fil de l'écran.
 */
@Stable
class EtatFilms(
    private val films: DonneesCatalogue,
    depart: PlaceFilms? = null,
    private val favoris: DonneesFavoris? = null,
) {
    var sorte by mutableStateOf(depart?.sorte ?: Sorte.FILM)
        private set

    /** Nulles tant qu'elles ne sont pas lues. */
    var categories by mutableStateOf<List<Categorie>?>(null)
        private set
    var gauche by mutableStateOf(Fenetre(0, LIGNES_CATEGORIES))
        private set
    var planche by mutableStateOf(Planche(0, 1, 1))
        private set

    /** Vrai quand les flèches agissent sur les titres, faux sur les catégories. */
    var dansTitres by mutableStateOf(false)
        private set
    private val pages = mutableStateMapOf<Int, List<Titre>>()

    /** Change quand les pages sont oubliées : une lecture commencée avant n'est plus bonne. */
    private var version = 0
    private var souvenir = depart

    val categorie: Categorie? get() = categories?.getOrNull(gauche.choisie)
    val choisi: Titre? get() = titre(planche.choisi)
    val place: PlaceFilms? get() = categorie?.let { PlaceFilms(sorte, it.id, planche.choisi) }

    fun titre(rang: Int): Titre? = pages[rang / PAGE]?.getOrNull(rang % PAGE)

    fun changerSorte(voulue: Sorte) {
        if (voulue == sorte) return
        sorte = voulue
        categories = null
        souvenir = null
        gauche = Fenetre(0, LIGNES_CATEGORIES)
        dansTitres = false
        vider(0)
    }

    /** Relit catégories et titres. Garde la catégorie et le titre choisis, même si leur place a changé. */
    suspend fun rafraichir() {
        val demandee = sorte
        val lues = listOfNotNull(rayonFavoris(demandee)) + films.montrees(demandee)
        if (demandee != sorte) return
        val avant = categorie
        val voulue = avant?.id ?: souvenir?.categorie
        val index = lues.indexOfFirst { it.id == voulue }
        val vise = choisi
        val retrouve = if (index >= 0 && vise != null) rang(lues[index], vise) else null
        // L'utilisateur a pu bouger pendant la lecture : son choix l'emporte.
        if (demandee != sorte || categorie?.id != avant?.id) return
        val rang = if (vise != null && choisi === vise) retrouve ?: planche.choisi else planche.choisi
        val meme = lues.map { it.id } == categories?.map { it.id }
        categories = lues
        if (!meme) gauche = Fenetre(lues.size, LIGNES_CATEGORIES).centrer(maxOf(index, 0))
        if (index < 0) {
            // Celle que l'on parcourait est partie : une autre, dessous, n'a pas été choisie.
            dansTitres = false
            vider(categorie?.titres ?: 0)
        } else {
            planche = planche.agrandir(lues[index].titres).viser(souvenir?.rang ?: rang)
            relire()
        }
        if (planche.nombre == 0) dansTitres = false
        souvenir = null
    }

    /** Pendant un chargement : le nombre a grandi, la dernière page aussi. */
    suspend fun suivre() {
        val courante = categorie ?: return
        val nombre = films.categorie(courante.id)?.titres ?: return
        if (categorie?.id != courante.id) return
        planche = planche.agrandir(nombre)
        charger()
    }

    /** Lit les pages visibles, et oublie les plus lointaines. */
    suspend fun charger() {
        val courante = categorie ?: return
        val voulues = voulues()
        for (page in voulues) {
            val entiere = minOf(PAGE, planche.nombre - page * PAGE)
            if (entiere <= 0 || (pages[page]?.size ?: 0) >= entiere) continue
            val demandee = version
            val lus = lire(courante, page)
            if (demandee != version) return
            pages[page] = lus
        }
        if (pages.size > PAGES_MAX) pages.keys.filter { it !in voulues }.forEach(pages::remove)
    }

    /** Les nouvelles pages remplacent les anciennes d'un coup : rien ne clignote. */
    private suspend fun relire() {
        val courante = categorie ?: return
        val demandee = ++version
        val lues = voulues().associateWith { lire(courante, it) }
        if (demandee != version) return
        pages.clear()
        pages.putAll(lues)
    }

    /** Nul s'il n'y a aucun favori de cette [sorte]. */
    private suspend fun rayonFavoris(sorte: Sorte): Categorie? {
        val nombre = favoris?.nombre(serie = sorte == Sorte.SERIE) ?: 0
        if (nombre == 0) return null
        return Categorie(
            id = RAYON_FAVORIS,
            liste = 0,
            nomListe = "",
            nom = "",
            titres = nombre,
            complete = true,
            importee = null,
            echec = null,
            verrouillee = false,
            deCompte = true,
        )
    }

    private suspend fun lire(
        categorie: Categorie,
        page: Int,
    ): List<Titre> {
        if (!categorie.favoris) return films.page(categorie.id, page * PAGE, PAGE)
        return favoris?.page(serie = sorte == Sorte.SERIE, page * PAGE, PAGE).orEmpty()
    }

    private suspend fun rang(
        categorie: Categorie,
        titre: Titre,
    ): Int? = if (categorie.favoris) favoris?.rang(sorte == Sorte.SERIE, titre) else films.rang(categorie.id, titre)

    private fun voulues(): IntRange {
        val visibles = planche.visibles
        return (visibles.first / PAGE)..(maxOf(visibles.first, visibles.last) / PAGE)
    }

    private fun vider(nombre: Int) {
        planche = Planche(nombre, planche.colonnes, planche.lignes)
        pages.clear()
        version++
    }

    fun cadrer(
        colonnes: Int,
        lignes: Int,
    ) {
        planche = planche.cadrer(colonnes, lignes)
    }

    /** Faux quand le bord est atteint. À gauche de la première colonne, revient aux catégories. */
    fun deplacer(
        dx: Int,
        dy: Int,
    ): Boolean {
        if (!dansTitres) {
            if (dx > 0) return entrer()
            val suivante = gauche.deplacer(dy)
            if (suivante == gauche) return false
            gauche = suivante
            vider(categorie?.titres ?: 0)
            return true
        }
        if (dx < 0 && planche.auBordGauche) {
            dansTitres = false
            return true
        }
        val suivante = planche.deplacer(dx, dy)
        if (suivante == planche) return false
        planche = suivante
        return true
    }

    fun entrer(): Boolean {
        val possible = !dansTitres && planche.nombre > 0
        if (possible) dansTitres = true
        return possible
    }

    fun viserCategorie(index: Int) {
        dansTitres = false
        if (index == gauche.choisie) return
        gauche = gauche.viser(index)
        vider(categorie?.titres ?: 0)
    }

    fun viserTitre(rang: Int) {
        planche = planche.viser(rang)
        dansTitres = true
    }
}

internal enum class ModeFilms { GRILLE, FICHE, CODE, ACTIONS, LECTURE }

/** Vidéo à lancer, et de quoi la situer. En mémoire seulement : Android n'en garde rien, et le journal non plus. */
internal class Demande(
    /** Film, ou série de l'épisode : il porte le nom et le verrou. */
    val titre: Titre,
    val video: Video,
    /** Bon code donné pour [titre], et pour lui seul. */
    val accord: Accord?,
    val departMs: Long,
    /** D'après la fiche, sinon la dernière lecture ; 0 : inconnue. Elle démasque un message envoyé à la place. */
    val dureeMs: Long,
    val episode: Episode? = null,
    /** Ceux de la fiche ; vide pour un épisode repris de l'accueil, qui part sans elle. */
    val episodes: List<Episode> = emptyList(),
) {
    fun avec(
        accord: Accord? = this.accord,
        departMs: Long = this.departMs,
        episode: Episode? = this.episode,
        episodes: List<Episode> = this.episodes,
    ) = Demande(titre, video, accord, departMs, dureeMs, episode, episodes)
}

/** [episode] nul : le film lui-même. [avancement] nul : du début. */
internal fun Titre.demande(
    accord: Accord?,
    fiche: BilanFiche?,
    avancement: Avancement?,
    episode: Episode? = null,
): Demande {
    val annoncee = if (episode == null) (fiche as? BilanFiche.Film)?.fiche?.dureeMs else episode.dureeMs
    return Demande(
        titre = this,
        video = video(episode),
        accord = accord,
        departMs = avancement?.takeIf { it.aReprendre }?.positionMs ?: 0,
        dureeMs = annoncee?.takeIf { it > 0 } ?: avancement?.dureeMs ?: 0,
        episode = episode,
        episodes = (fiche as? BilanFiche.Serie)?.fiche?.episodes.orEmpty(),
    )
}

/** La même vidéo, quel que soit l'écran d'où elle vient. */
internal fun Video.designe(autre: Video) = liste == autre.liste && titre == autre.titre && episode == autre.episode

/** Ce qui est ouvert par-dessus la grille. Lire la base prend un instant : si l'on est parti, rien ne s'ouvre. */
@Stable
internal class PorteFilms(
    private val films: DonneesCatalogue,
) {
    var mode by mutableStateOf(ModeFilms.GRILLE)
        private set
    var titre by mutableStateOf<Titre?>(null)
        private set

    /** Vaut pour [titre] et ses épisodes seulement. */
    var accord by mutableStateOf<Accord?>(null)
        private set

    /** Fiche lue pour [titre]. Gardée ici : au retour d'un film, rien n'est redemandé au fournisseur. */
    var bilan by mutableStateOf<BilanFiche?>(null)

    /** Vidéo à l'écran. */
    var demande by mutableStateOf<Demande?>(null)
        private set

    /** Dernière vidéo lancée : la fiche d'une série se rouvre sur cet épisode. */
    var derniere: Video? = null

    /** Choisi sur l'accueil : il part dès que son titre est ouvert, sans passer par la fiche. */
    private var aReprendre: Commence? = null

    /** Catégorie dont les actions sont ouvertes : celle d'alors, même si la liste change derrière. */
    var visee by mutableStateOf<Categorie?>(null)
        private set

    /** Le catalogue ne garde plus ce titre : sa catégorie est en train d'être redemandée au fournisseur. */
    var enRecherche by mutableStateOf(false)
        private set

    /** Le dernier titre demandé n'existe plus. */
    var absent by mutableStateOf(false)
        private set

    /** De quoi ramener [titre] au catalogue, une fois le bon code donné. */
    private var recharger: (suspend () -> Titre?)? = null

    /** Change à chaque départ : ce qui se cherchait encore n'a plus rien à ouvrir. */
    private var departs = 0

    fun revenir() {
        departs++
        enRecherche = false
        recharger = null
        mode = ModeFilms.GRILLE
        titre = null
        accord = null
        visee = null
        bilan = null
        demande = null
        derniere = null
        aReprendre = null
    }

    fun lire(voulue: Demande) {
        demande = voulue
        derniere = voulue.video
        mode = ModeFilms.LECTURE
    }

    /**
     * Le code vient d'être donné devant la vidéo : il vaut aussi pour la fiche où elle ramène, jusqu'à ce qu'elle se
     * ferme. L'écran sait alors aussi qu'il ne doit pas la laisser derrière une autre application.
     */
    fun accorder(donne: Accord) {
        if (mode == ModeFilms.LECTURE) accord = donne
    }

    /** Vers la fiche. Sans effet si l'écran est déjà parti ailleurs. */
    fun quitterLaVideo() {
        if (mode != ModeFilms.LECTURE) return
        demande = null
        mode = ModeFilms.FICHE
    }

    fun agir(categorie: Categorie) {
        revenir()
        visee = categorie
        mode = ModeFilms.ACTIONS
    }

    /** Actions d'un titre libre : verrouillé, il faut d'abord l'ouvrir, donc le code. */
    fun agir(voulu: Titre) {
        if (voulu.verrouille) return
        revenir()
        titre = voulu
        mode = ModeFilms.ACTIONS
    }

    /**
     * Le verrou est relu maintenant : celui de l'écran peut dater. Même règle que pour la vidéo : le code se donne une
     * fois, avant la fiche, et non à chaque « Regarder ». Faux si le titre n'existe plus. [verrouille] : l'écran d'où
     * l'on vient le cachait déjà. [commence] : à reprendre aussitôt, là où il en est.
     */
    suspend fun ouvrir(
        voulu: Titre,
        verrouille: Boolean = false,
        commence: Commence? = null,
    ): Boolean {
        absent = false
        val actuel = films.actuel(voulu) ?: return false.also { absent = true }
        val ferme = verrouille || actuel.verrouille || films.ferme(actuel.liste, actuel.trace)
        if (mode != ModeFilms.GRILLE) return true
        titre = actuel
        accord = null
        aReprendre = commence
        if (ferme) mode = ModeFilms.CODE else montrer(actuel)
        return true
    }

    /**
     * Titre choisi ailleurs, que le catalogue ne garde peut-être plus : [recharger] redemande alors sa catégorie au
     * fournisseur, et rend le titre, ou nul. Verrouillé, il attend le bon code avant toute demande. Faux si le titre
     * n'existe plus.
     */
    suspend fun ouvrir(
        vise: Vise,
        recharger: suspend () -> Titre?,
    ): Boolean {
        val commence = (vise as? Vise.Reprise)?.commence
        val depart = departs
        absent = false
        val garde = films.titre(vise.liste, vise.trace)
        if (garde != null) return ouvrir(garde, vise.verrouille, commence)
        val ferme = vise.verrouille || films.ferme(vise.liste, vise.trace)
        if (mode != ModeFilms.GRILLE || departs != depart) return true
        if (ferme) {
            titre = vise.sansNom()
            accord = null
            aReprendre = commence
            this.recharger = recharger
            mode = ModeFilms.CODE
            return true
        }
        enRecherche = true
        val retrouve = recharger()
        // Partie pendant la recherche : rien ne s'ouvre derrière elle.
        if (departs != depart) return true
        val ouvert = retrouve != null && ouvrir(retrouve, commence = commence)
        enRecherche = false
        absent = !ouvert
        return ouvert
    }

    private fun montrer(actuel: Titre) {
        val commence = aReprendre
        aReprendre = null
        if (commence == null) {
            mode = ModeFilms.FICHE
        } else {
            // Un film M3U renommé ou déplacé se lit sous son nouveau nom ; un épisode, lui, a sa propre clé.
            val video = if (commence.serie) commence.video else actuel.video()
            lire(Demande(actuel, video, accord, commence.position, commence.duree))
        }
    }

    /** Le bon code vient d'être donné pour [demande]. Le catalogue ne l'a plus : il peut enfin être cherché. */
    suspend fun autoriser(
        demande: Titre,
        donne: Accord,
    ) {
        var actuel = films.actuel(demande, donne)
        if (mode != ModeFilms.CODE || titre !== demande) return
        val chercher = recharger
        if (actuel == null && chercher != null) {
            enRecherche = true
            actuel = chercher()?.let { films.actuel(it, donne) }
            if (mode != ModeFilms.CODE || titre !== demande) return
        }
        if (actuel == null) {
            revenir()
            absent = true
            return
        }
        titre = actuel
        accord = donne
        montrer(actuel)
        enRecherche = false
    }
}
