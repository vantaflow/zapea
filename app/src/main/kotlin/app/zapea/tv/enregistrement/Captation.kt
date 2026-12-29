package app.zapea.tv.enregistrement

import app.zapea.coeur.enregistrement.CauseFin
import app.zapea.coeur.enregistrement.CleHls
import app.zapea.coeur.enregistrement.DEBUT_MAX
import app.zapea.coeur.enregistrement.FluxDechiffre
import app.zapea.coeur.enregistrement.GenreFlux
import app.zapea.coeur.enregistrement.ListeHls
import app.zapea.coeur.enregistrement.ListeMorceaux
import app.zapea.coeur.enregistrement.ListeVariantes
import app.zapea.coeur.enregistrement.MORCEAU_MAX
import app.zapea.coeur.enregistrement.PATIENCE_MS
import app.zapea.coeur.enregistrement.Paquets
import app.zapea.coeur.enregistrement.Prise
import app.zapea.coeur.enregistrement.RELANCE_MS
import app.zapea.coeur.enregistrement.RefusEnregistrement
import app.zapea.coeur.enregistrement.SuiviHls
import app.zapea.coeur.enregistrement.attenteListe
import app.zapea.coeur.enregistrement.estFmp4
import app.zapea.coeur.enregistrement.genreDe
import app.zapea.coeur.enregistrement.lireListeHls
import app.zapea.coeur.enregistrement.vecteurDe
import app.zapea.coeur.lecture.Essais
import app.zapea.coeur.lecture.Panne
import app.zapea.coeur.lecture.Rythme
import app.zapea.coeur.lecture.panneLecture
import app.zapea.coeur.listes.PROTOCOLES
import app.zapea.coeur.listes.certificatRefuse
import app.zapea.coeur.listes.lireUn
import app.zapea.tv.donnees.Passage
import app.zapea.tv.lecture.SourcesVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.MalformedURLException
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

private const val COUPEE = "Enregistrement : connexion coupée"
private const val FINIE = "Enregistrement fini : "
private const val LECTURE = 64 * 1024
private const val CLE = 16

/** Octets reçus sans un seul paquet valable, avant de dire que ce n'est pas de la vidéo. */
private const val SANS_PAQUET_MAX = 1_000_000L

/** Entre deux contrôles d'une réponse qui n'avance plus. */
private const val GARDE_MS = 1_000L

/** Octets à recevoir en plus avant de chercher de nouveau le genre : un par un, ce serait sans fin. */
private const val PAS_GENRE = 1_024

/** Réponses qui disent qu'un morceau n'est plus proposé, ou pas encore. */
private val MORCEAU_ABSENT = setOf(404, 410)

/** Une nouvelle connexion peut arranger les choses : coupure, refus passager, page à la place de la vidéo. */
private class EssaiRate(
    val panne: Panne,
) : IOException()

/** Réponse ouverte. [debut] : ses premiers octets, assez pour connaître son [genre]. */
private class Contenu(
    val genre: GenreFlux,
    val debut: ByteArray,
    val suite: InputStream,
)

/** [adresse] : celle où la liste a vraiment été trouvée. Ses liens partent de là. */
private class ListeRecue(
    val liste: ListeHls,
    val adresse: String,
    val demandeeA: Long,
)

/**
 * Reçoit une chaîne et l'écrit, pendant que l'appelant tient sa place chez le gardien : une seule demande à la fois.
 * Ne sert qu'une fois. [adresse] est relue à chaque nouvel essai : le verrou a pu changer, le numéro de la chaîne
 * aussi. Rien de ce qui vient d'elle n'entre dans le journal.
 */
class Captation(
    private val adresse: suspend () -> Passage,
    private val ecriture: Ecriture,
    private val enLigne: StateFlow<Boolean>,
    private val rythme: Rythme = Rythme(),
    private val patienceMs: Long = PATIENCE_MS,
    private val noter: (String, Throwable?) -> Unit,
    private val relanceMs: Long = RELANCE_MS,
    private val morceauMax: Long = MORCEAU_MAX,
    private val resoudre: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    private val interrompue = MutableStateFlow(false)
    private val perdue = MutableStateFlow(false)
    private val recue = MutableStateFlow(false)
    private val lancee = AtomicBoolean()
    private val terminee = CompletableDeferred<Unit>()
    private val paquets = Paquets(::ecrire)
    private var suivi = SuiviHls()

    /** La dernière clé reçue sert d'ordinaire à beaucoup de morceaux. */
    private var cle: Pair<String, ByteArray>? = null

    /** Numéro du dernier morceau que le serveur n'avait pas. */
    private var manquant: Long? = null

    /** Dernier octet écrit, ou début. */
    @Volatile
    private var ecritA = maintenant()

    /** Début de la demande en cours, ou son dernier octet écrit. Nul entre deux demandes. */
    @Volatile
    private var avanceA: Long? = null

    /** Neuves à chaque essai. */
    @Volatile
    private var sources: SourcesVideo? = null

    /** Vrai tant que la connexion est perdue et que l'on essaie de la retrouver. */
    val coupee: StateFlow<Boolean> = perdue.asStateFlow()

    /** Vrai dès le premier paquet écrit : il y a quelque chose à regarder. */
    val commencee: StateFlow<Boolean> = recue.asStateFlow()

    /** Ne rend la main qu'à la fin, connexion coupée, et dit pourquoi. */
    suspend fun capter(): CauseFin {
        check(lancee.compareAndSet(false, true))
        try {
            val cause =
                coroutineScope {
                    val garde = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { garder() }
                    try {
                        withContext(Dispatchers.IO) { enchainer() }
                    } finally {
                        garde.cancel()
                    }
                }
            noter(FINIE + cause.name, null)
            return cause
        } finally {
            terminee.complete(Unit)
        }
    }

    /** Coupe la connexion et attend que plus rien ne s'écrive. [capter] rend alors [CauseFin.ARRETE]. */
    suspend fun couper() {
        interrompue.value = true
        withContext(Dispatchers.IO) { sources?.fermer() }
        if (lancee.get()) terminee.await()
    }

    /**
     * Une lecture bloquée n'entend pas l'annulation : on ferme la connexion à sa place. De même pour une réponse qui
     * n'avance plus : quelques octets de temps en temps suffiraient sinon à la faire durer sans fin.
     */
    private suspend fun garder() {
        try {
            while (true) {
                delay(minOf(GARDE_MS, rythme.silenceMs))
                val depuis = avanceA ?: continue
                if (maintenant() - depuis > rythme.silenceMs) sources?.fermer()
            }
        } finally {
            // Dans cet ordre : des sources neuves, pas encore vues ici, le verront avant de servir.
            interrompue.value = true
            sources?.fermer()
        }
    }

    /** Un essai après l'autre, jusqu'à une fin définitive. */
    private suspend fun enchainer(): CauseFin {
        var essais = Essais()
        ecritA = maintenant()
        while (true) {
            if (!enLigne.value) {
                perdue.value = true
                if (!attendreReseau()) return CauseFin.CONNEXION
                essais = Essais()
            }
            if (interrompue.value) return CauseFin.ARRETE
            val debut = maintenant()
            val erreur =
                try {
                    return recevoir()
                } catch (e: ArretEcriture) {
                    return e.raison
                } catch (e: RefusEnregistrement) {
                    return e.raison
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    e
                } catch (e: RuntimeException) {
                    // Certains Android en laissent sortir de la connexion.
                    e
                }
            currentCoroutineContext().ensureActive()
            if (interrompue.value) return CauseFin.ARRETE
            if (!perdue.value) noter(COUPEE, erreur)
            perdue.value = true
            if (ecritA - debut >= rythme.stableMs) essais = Essais()
            val panne = panneDe(erreur)
            val suite = essais.suivant(panne, recue.value, rythme)
            val reste = ecritA + patienceMs - maintenant()
            if (recue.value && reste <= 0) return CauseFin.CONNEXION
            if (suite == null && !recue.value) return causeDe(panne)
            if (suite != null) essais = suite.first
            attendre(suite?.second?.attenteMs ?: minOf(relanceMs, reste))
        }
    }

    /** Un essai entier. Ne finit normalement que si la chaîne annonce sa fin, ou si elle ne doit plus être lue. */
    private suspend fun recevoir(): CauseFin {
        val passage = adresse()
        if (passage == Passage.Verrouille) return CauseFin.VERROUILLEE
        // Certaines listes ajoutent des options après « | », inconnues ici.
        val depart = (passage as? Passage.Libre)?.adresse?.substringBefore('|')?.trim() ?: return CauseFin.ABSENTE
        if (depart.substringBefore(':').lowercase() !in PROTOCOLES) return CauseFin.FORMAT
        val nouvelles = SourcesVideo(depart, resoudre)
        sources = nouvelles
        // Après les avoir gardées : une interruption les ferme, ou se voit ici.
        if (interrompue.value) return CauseFin.ARRETE
        cle = null
        var recue = ouvrirChaine(nouvelles, depart)
        val variante = recue.liste as? ListeVariantes
        if (variante != null) recue = lireListe(nouvelles, resoudreLien(recue.adresse, variante.lien))
        return suivre(nouvelles, recue)
    }

    /** Rend la liste d'une chaîne en HLS. En MPEG-TS, l'écrit tout de suite, et ne finit que par une coupure. */
    private fun ouvrirChaine(
        sources: SourcesVideo,
        depart: String,
    ): ListeRecue {
        val demandeeA = maintenant()
        return demander(sources, depart) { lien ->
            val contenu = contenu(corps(lien))
            when (contenu.genre) {
                GenreFlux.HLS -> ListeRecue(contenu.liste(), lien.url.toString(), demandeeA)
                GenreFlux.AUTRE -> throw EssaiRate(Panne.FORMAT)
                GenreFlux.MPEG_TS -> {
                    suivi = SuiviHls()
                    coudre()
                    paquetsDe(contenu) { octets, debut, longueur -> passer(octets, debut, longueur) }
                    throw EssaiRate(Panne.RESEAU)
                }
            }
        }
    }

    private fun lireListe(
        sources: SourcesVideo,
        adresse: String,
    ): ListeRecue {
        val demandeeA = maintenant()
        return demander(sources, adresse) { lien ->
            val contenu = contenu(corps(lien))
            // Une page à la place de la liste : elle reviendra peut-être.
            if (contenu.genre != GenreFlux.HLS) throw EssaiRate(Panne.FORMAT)
            ListeRecue(contenu.liste(), lien.url.toString(), demandeeA)
        }
    }

    /** Prend les morceaux de chaque liste, puis la relit à son adresse finale. */
    private suspend fun suivre(
        sources: SourcesVideo,
        premiere: ListeRecue,
    ): CauseFin {
        val debut = maintenant()
        var recue = premiere
        while (true) {
            val liste = recue.liste as? ListeMorceaux ?: throw RefusEnregistrement(CauseFin.FORMAT)
            suivi.recevoir(liste)
            val attente = prendreTout(sources, recue.adresse, liste, debut)
            if (liste.finie) return CauseFin.TERMINEE
            controlerSilence(liste, debut)
            attendre(recue.demandeeA + attente - maintenant())
            if (interrompue.value) return CauseFin.ARRETE
            recue = lireListe(sources, recue.adresse)
        }
    }

    /** Rien de neuf depuis trop longtemps : l'adresse de départ mènera peut-être ailleurs. */
    private fun controlerSilence(
        liste: ListeMorceaux,
        debut: Long,
    ) {
        val limite = maxOf(rythme.silenceMs, 3 * attenteListe(liste.dureeMs, neuve = true))
        if (maintenant() - maxOf(debut, ecritA) > limite) throw EssaiRate(Panne.RESEAU)
    }

    /** Rend le temps à laisser entre cette liste et la suivante. [debut] : celui de l'essai en cours. */
    private suspend fun prendreTout(
        sources: SourcesVideo,
        adresse: String,
        liste: ListeMorceaux,
        debut: Long,
    ): Long {
        var neuve = false
        while (true) {
            val prise = suivi.prochaine() ?: return attenteListe(liste.dureeMs, neuve)
            if (prendre(sources, adresse, prise)) {
                neuve = true
                suivi.finie()
            } else {
                // Déjà retiré, ou annoncé un peu trop tôt : la liste suivante le dira. Une seule fois par morceau.
                if (liste.finie || manquant == prise.numero) suivi.absente()
                manquant = prise.numero
                val pause = attenteListe(0, neuve = true)
                if (!liste.finie) return pause
                // Cette liste ne changera plus, et tous ses morceaux peuvent manquer : ni rafale, ni place gardée.
                controlerSilence(liste, debut)
                attendre(pause)
            }
        }
    }

    /** Faux si le serveur n'a pas, ou plus, ce morceau. */
    private fun prendre(
        sources: SourcesVideo,
        liste: String,
        prise: Prise,
    ): Boolean {
        val secret = prise.morceau.cle?.let { it to cleDe(sources, liste, it) }
        if (prise.couture) coudre()
        val lien = resoudreLien(liste, prise.morceau.lien)
        return demander(sources, lien) { reponse ->
            if (reponse.responseCode in MORCEAU_ABSENT) return@demander false
            val recu = corps(reponse, morceauMax)
            val vecteur = secret?.first?.vecteur ?: vecteurDe(prise.numero)
            val contenu = contenu(secret?.let { FluxDechiffre(recu, it.second, vecteur) } ?: recu)
            if (estFmp4(contenu.debut, contenu.debut.size)) throw RefusEnregistrement(CauseFin.FMP4)
            if (contenu.genre != GenreFlux.MPEG_TS) throw EssaiRate(Panne.FORMAT)
            var aSauter = prise.dejaPris
            paquetsDe(contenu) { octets, debut, longueur ->
                val saut = minOf(aSauter, longueur.toLong()).toInt()
                aSauter -= saut
                passer(octets, debut + saut, longueur - saut)
                suivi.prendre(longueur - saut)
            }
            // Le morceau suivant commence toujours par un paquet entier.
            paquets.oublierReste()
            true
        }
    }

    /** Clé de 16 octets exactement : le reste est une page d'erreur, ou un contenu que l'on ne doit pas lire. */
    private fun cleDe(
        sources: SourcesVideo,
        liste: String,
        annonce: CleHls,
    ): ByteArray {
        val lien = resoudreLien(liste, annonce.lien)
        cle?.let { (connue, octets) -> if (connue == lien) return octets }
        val octets = demander(sources, lien) { corps(it).lireAuPlus(CLE + 1) }
        if (octets.size != CLE) throw EssaiRate(Panne.PROTEGE)
        cle = lien to octets
        return octets
    }

    /** Une demande, toujours coupée avant de rendre la main : la suivante peut partir. */
    private fun <T> demander(
        sources: SourcesVideo,
        adresse: String,
        lire: (HttpURLConnection) -> T,
    ): T {
        var ouverte: HttpURLConnection? = null
        avanceA = maintenant()
        try {
            return lire(sources.connecter(adresse) { ouverte = it })
        } finally {
            avanceA = null
            ouverte?.let {
                it.disconnect()
                sources.oublier(it)
            }
        }
    }

    private fun corps(
        lien: HttpURLConnection,
        limite: Long = Long.MAX_VALUE,
    ): InputStream {
        val code = lien.responseCode
        if (code !in 200..299) throw EssaiRate(panneLecture(0, code))
        val annonce = lien.contentLengthLong
        if (annonce > limite) throw RefusEnregistrement(CauseFin.FORMAT)
        return FluxCompte(lien.inputStream, annonce, limite)
    }

    /** Donne à [usage] le début déjà lu, puis tout le reste. */
    private fun paquetsDe(
        contenu: Contenu,
        usage: (ByteArray, Int, Int) -> Unit,
    ) {
        usage(contenu.debut, 0, contenu.debut.size)
        val tampon = ByteArray(LECTURE)
        while (true) {
            val lus = contenu.suite.read(tampon)
            if (lus < 0) return
            usage(tampon, 0, lus)
        }
    }

    private fun passer(
        octets: ByteArray,
        debut: Int,
        longueur: Int,
    ) {
        paquets.passer(octets, debut, longueur)
        if (paquets.brouille) throw RefusEnregistrement(CauseFin.PROTEGE)
        if (paquets.perdus >= SANS_PAQUET_MAX) throw EssaiRate(Panne.FORMAT)
    }

    private fun coudre() {
        paquets.oublierReste()
        ecriture.coudre()
    }

    private fun ecrire(
        octets: ByteArray,
        debut: Int,
        longueur: Int,
    ) {
        ecriture.ecrire(octets, debut, longueur)
        val heure = maintenant()
        ecritA = heure
        avanceA = heure
        recue.value = true
        perdue.value = false
    }

    /** Ou jusqu'à [couper]. */
    private suspend fun attendre(ms: Long) {
        withTimeoutOrNull(ms) { interrompue.first { it } }
    }

    /** Faux si le réseau n'est pas revenu à temps. */
    private suspend fun attendreReseau(): Boolean {
        val reste = ecritA + patienceMs - maintenant()
        val suite = combine(enLigne, interrompue) { reseau, fin -> reseau || fin }
        return withTimeoutOrNull(reste) { suite.first { it } } == true
    }
}

/** Compte ce qui arrive : une réponse plus courte qu'annoncée est une coupure. */
private class FluxCompte(
    flux: InputStream,
    private val annonce: Long,
    private val limite: Long,
) : FilterInputStream(flux) {
    private var recus = 0L

    override fun read(): Int = lireUn()

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        val lus = super.read(b, off, len)
        if (lus < 0 && recus < annonce) throw EOFException()
        recus += maxOf(lus, 0)
        if (recus > limite) throw RefusEnregistrement(CauseFin.FORMAT)
        return lus
    }
}

/** Lit juste assez pour connaître le genre. */
private fun contenu(flux: InputStream): Contenu {
    var debut = ByteArray(DEBUT_MAX)
    var taille = 0
    var assez = PAS_GENRE
    while (true) {
        val lus = flux.read(debut, taille, debut.size - taille)
        taille += maxOf(lus, 0)
        // Rien du tout : une connexion coupée, pas un mauvais format.
        if (lus < 0 && taille == 0) throw EOFException()
        if (lus >= 0 && taille < assez) continue
        assez = minOf(taille + PAS_GENRE, DEBUT_MAX)
        val genre = genreDe(debut, taille, complet = lus < 0) ?: continue
        debut = debut.copyOf(taille)
        return Contenu(genre, debut, flux)
    }
}

private fun Contenu.liste(): ListeHls = lireListeHls(SequenceInputStream(debut.inputStream(), suite))

private fun InputStream.lireAuPlus(nombre: Int): ByteArray {
    val octets = ByteArray(nombre)
    var taille = 0
    while (taille < nombre) {
        val lus = read(octets, taille, nombre - taille)
        if (lus < 0) break
        taille += lus
    }
    return octets.copyOf(taille)
}

private fun resoudreLien(
    liste: String,
    lien: String,
): String =
    try {
        URL(URL(liste), lien).toString()
    } catch (_: MalformedURLException) {
        throw RefusEnregistrement(CauseFin.FORMAT)
    }

private fun panneDe(erreur: Exception): Panne =
    when {
        erreur is EssaiRate -> erreur.panne
        certificatRefuse(erreur) -> Panne.CERTIFICAT
        else -> Panne.RESEAU
    }

/** Raison à dire quand rien n'est jamais arrivé. */
private fun causeDe(panne: Panne): CauseFin =
    when (panne) {
        Panne.FORMAT -> CauseFin.FORMAT
        Panne.PROTEGE -> CauseFin.PROTEGE
        Panne.CERTIFICAT -> CauseFin.CERTIFICAT
        Panne.REFUS, Panne.COMPLET -> CauseFin.REFUS
        Panne.RESEAU, Panne.AUTRE -> CauseFin.CONNEXION
    }

/** Temps écoulé, insensible aux changements d'heure. */
private fun maintenant(): Long = System.nanoTime() / 1_000_000
