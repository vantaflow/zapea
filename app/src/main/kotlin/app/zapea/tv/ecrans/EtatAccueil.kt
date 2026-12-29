package app.zapea.tv.ecrans

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zapea.coeur.guide.Fiche
import app.zapea.coeur.guide.Programme
import app.zapea.coeur.lecture.Fenetre
import app.zapea.coeur.lecture.Vue
import app.zapea.coeur.lecture.Vues
import app.zapea.tv.donnees.Chaine
import app.zapea.tv.donnees.Commence
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.VUES
import app.zapea.tv.lecture.Regard
import app.zapea.tv.lecture.regard

const val CARTES_MAX = 20

/** La chaîne montrée en grand ne se répète pas dans la rangée : une de plus est lue. */
private const val LUES = CARTES_MAX + 1
private const val RELIRE_MIN_MS = 1_000L
private const val RELIRE_MAX_MS = 600_000L

/** [enCours] nul : rien de communiqué, ou chaîne verrouillée. */
data class CarteChaine(
    val regard: Regard,
    val enCours: Programme?,
)

/**
 * Ce que montre l'accueil. Tout vient de la base : rien n'est demandé au fournisseur, aucune vidéo n'est ouverte, et un
 * nom verrouillé n'en sort jamais. Ne s'utilise que sur le fil de l'écran.
 */
@Stable
class EtatAccueil(
    private val donnees: Donnees,
    chainesEntieres: Int = 4,
    filmsEntiers: Int = 6,
    private val horloge: () -> Long = System::currentTimeMillis,
) {
    /** Faux : rien n'est montré, pas même « Aucune liste ». */
    var pret by mutableStateOf(false)
        private set

    /** Listes montrées, puis toutes, désactivées comprises. */
    var montrees by mutableIntStateOf(0)
        private set
    var listes by mutableIntStateOf(0)
        private set

    /** Dernière chaîne regardée, sinon la première ; nulle s'il n'y en a aucune. */
    var vedette by mutableStateOf<Regard?>(null)
        private set
    var fiche by mutableStateOf<Fiche?>(null)
        private set
    var chaines by mutableStateOf(emptyList<CarteChaine>())
        private set
    var films by mutableStateOf(emptyList<Commence>())
        private set
    var placeChaines by mutableStateOf(Fenetre(0, chainesEntieres))
        private set
    var placeFilms by mutableStateOf(Fenetre(0, filmsEntiers))
        private set

    /** Dernières vues déjà retrouvées : les chercher de nouveau relirait toute la liste, à chaque retour ici. */
    private var connues = emptyMap<Vue, Chaine?>()
    private var version = 0 to 0

    val chaine: CarteChaine? get() = chaines.getOrNull(placeChaines.choisie)
    val film: Commence? get() = films.getOrNull(placeFilms.choisie)

    /** [regardee] : la chaîne ouverte derrière l'accueil. Les cartes choisies le restent, même déplacées. */
    suspend fun rafraichir(regardee: Regard?) {
        oublierSiChange()
        val actives = donnees.listesMontrees()
        val toutes = donnees.nombreListes()
        val vues = Vues.depuis(donnees.reglage(VUES)).toutes
        val favorites = donnees.pageFavoris(0, LUES)
        // Même partie de la liste, c'est elle que l'on voit derrière : aucun autre nom ne doit s'y poser.
        val ouverte = regardee?.let { it.copy(chaine = donnees.actuelle(it.chaine) ?: it.chaine) }
        val derniere = vues.firstOrNull()
        var grande = ouverte ?: derniere?.let { vue -> favorites.firstOrNull { vue.designe(it) }?.let(vue::regard) }
        if (grande == null) grande = retrouver(vues).firstOrNull() ?: premieres(actives).firstOrNull()
        // Une fois la grande connue seulement : la rangée ne doit pas la répéter.
        var rangee = favorites.map { Regard(it, null, favoris = true) }.sans(grande)
        if (rangee.isEmpty()) rangee = retrouver(vues).sans(grande)
        if (rangee.isEmpty()) rangee = premieres(actives).sans(grande)
        val instant = horloge()
        val lue = grande?.let { donnees.guides.fiche(it.chaine.id, instant) }
        val passent = donnees.guides.enCours(rangee.map { it.chaine.id }, instant)
        val commences = donnees.positions.commences(CARTES_MAX)

        val choisie = chaine?.regard?.enVue()
        val filmChoisi = film
        montrees = actives.size
        listes = toutes
        vedette = grande
        fiche = lue
        chaines = rangee.map { CarteChaine(it, passent[it.chaine.id]) }
        films = commences
        placeChaines = placeChaines.retrouver(rangee.size, rangee.indexOfFirst { it.enVue().memeChaine(choisie) })
        placeFilms = placeFilms.retrouver(commences.size, commences.indexOfFirst { it.memeQue(filmChoisi) })
        pret = true
    }

    /** L'heure a tourné : seuls les programmes sont relus. */
    suspend fun relireProgrammes() {
        val instant = horloge()
        val lue = vedette?.let { donnees.guides.fiche(it.chaine.id, instant) }
        val passent = donnees.guides.enCours(chaines.map { it.regard.chaine.id }, instant)
        fiche = lue
        chaines = chaines.map { it.copy(enCours = passent[it.regard.chaine.id]) }
    }

    /** Temps avant que le premier programme montré se termine. */
    fun attente(): Long {
        val fins = chaines.mapNotNull { it.enCours?.fin } + listOfNotNull(fiche?.finit)
        val premiere = fins.minOrNull() ?: return RELIRE_MAX_MS
        return (premiere - horloge()).coerceIn(RELIRE_MIN_MS, RELIRE_MAX_MS)
    }

    /** Faux quand le bord est atteint. */
    fun deplacerChaines(ecart: Int): Boolean {
        val avant = placeChaines
        placeChaines = avant.deplacer(ecart)
        return placeChaines != avant
    }

    fun deplacerFilms(ecart: Int): Boolean {
        val avant = placeFilms
        placeFilms = avant.deplacer(ecart)
        return placeFilms != avant
    }

    fun viserChaine(rang: Int) {
        placeChaines = placeChaines.viser(rang)
    }

    fun viserFilm(rang: Int) {
        placeFilms = placeFilms.viser(rang)
    }

    /** Vrai si ce film est encore dans la rangée. */
    fun viserFilm(voulu: Commence): Boolean {
        val rang = films.indexOfFirst { it.memeQue(voulu) }
        if (rang >= 0) viserFilm(rang)
        return rang >= 0
    }

    private fun oublierSiChange() {
        val maintenant = donnees.changements.value to donnees.marquages.value
        if (maintenant != version) connues = emptyMap()
        version = maintenant
    }

    /** Dans l'ordre où elles ont été vues, sans celles qui ont disparu. */
    private suspend fun retrouver(vues: List<Vue>): List<Regard> {
        val nouvelles = vues.filter { it !in connues }
        if (nouvelles.isNotEmpty()) connues = connues + donnees.retrouver(nouvelles)
        return vues.mapNotNull { vue -> connues[vue]?.let(vue::regard) }
    }

    /** De la première liste active qui en montre. */
    private suspend fun premieres(actives: List<Long>): List<Regard> {
        for (liste in actives) {
            val lues = donnees.chaines(liste, 0, LUES)
            if (lues.isNotEmpty()) return lues.map { Regard(it, null) }
        }
        return emptyList()
    }
}

private fun Vue.designe(chaine: Chaine) = liste == chaine.liste && trace == chaine.trace

private fun List<Regard>.sans(grande: Regard?): List<Regard> =
    filterNot { it.enVue().memeChaine(grande?.enVue()) }.take(CARTES_MAX)

/** Jamais par son numéro de ligne, qui change à chaque mise à jour (D-6). */
private fun Commence.memeQue(autre: Commence?) =
    autre != null && liste == autre.liste && cle == autre.cle && empreinte == autre.empreinte

/** [rang] : nouvelle place de la carte choisie ; négatif, elle a disparu, et sa voisine la remplace. */
private fun Fenetre.retrouver(
    nombre: Int,
    rang: Int,
): Fenetre = suivre(nombre, if (rang >= 0) rang else choisie)
