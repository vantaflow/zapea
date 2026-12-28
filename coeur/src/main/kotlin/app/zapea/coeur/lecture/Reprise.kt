package app.zapea.coeur.lecture

import app.zapea.coeur.listes.EtatCompte

private const val REFUS_MAX = 1

/** Durées des nouveaux essais. [silenceMs] : temps laissé à une chaîne pour montrer quelque chose. */
class Rythme(
    val attentes: List<Long> = listOf(1_000, 3_000, 5_000),
    val refusMs: Long = 2_500,
    val stableMs: Long = 30_000,
    val silenceMs: Long = 20_000,
)

/** Prochain essai, à annoncer puis à lancer après [attenteMs]. */
data class Essai(
    val numero: Int,
    val sur: Int,
    val attenteMs: Long,
    val refus: Boolean,
)

/** Essais déjà faits depuis la dernière lecture stable, dont [refus] après un refus du fournisseur. */
data class Essais(
    val faits: Int = 0,
    val refus: Int = 0,
) {
    /** Nul s'il faut s'arrêter. [commencee] : l'image était arrivée, un format illisible est alors un flux abîmé. */
    fun suivant(
        panne: Panne,
        commencee: Boolean,
        rythme: Rythme,
    ): Pair<Essais, Essai>? {
        val refusee = panne == Panne.REFUS || panne == Panne.COMPLET
        val passagere = panne == Panne.RESEAU || panne == Panne.AUTRE || (panne == Panne.FORMAT && commencee)
        val sur = rythme.attentes.size
        return when {
            faits >= sur -> null
            refusee && refus < REFUS_MAX ->
                Essais(faits + 1, refus + 1) to Essai(refus + 1, REFUS_MAX, rythme.refusMs, refus = true)
            passagere -> copy(faits = faits + 1) to Essai(faits + 1, sur, rythme.attentes[faits], refus = false)
            else -> null
        }
    }
}

/** Genre de panne d'après le code du lecteur vidéo et, s'il y en a une, la réponse du serveur. */
fun panneLecture(
    code: Int,
    http: Int?,
): Panne =
    when {
        http != null -> panneHttp(http)
        code in 2_000..2_999 -> Panne.RESEAU
        code in 3_000..4_999 -> Panne.FORMAT
        code in 6_000..6_999 -> Panne.PROTEGE
        else -> Panne.AUTRE
    }

private val PASSAGERES = setOf(404, 408, 410, 416)
private const val CONNEXION_EXIGEE = 511

private fun panneHttp(http: Int): Panne =
    when {
        http == 429 -> Panne.COMPLET
        http in PASSAGERES -> Panne.RESEAU
        // Des fournisseurs refusent un appareil avec 511, ou avec un code inventé, au-delà de 599.
        http in 400..499 || http == CONNEXION_EXIGEE || http > 599 -> Panne.REFUS
        else -> Panne.RESEAU
    }

/** Pourquoi une chaîne s'est arrêtée pour de bon. */
enum class CauseArret {
    A_RESSAISIR,
    ABSENTE,
    MUETTE,
    REFUS,
    PEUT_ETRE_COMPLET,
    COMPLET,
    EXPIRE,
    FORMAT,
    PROTEGE,
    CERTIFICAT,

    /** Il occupe tout ce que l'abonnement permet : rien n'est demandé au fournisseur. */
    ENREGISTREMENT_EN_COURS,

    /** Relecture : non proposée, programme trop ancien, pas encore fini, ou arrivé au bout. */
    SANS_RELECTURE,
    TROP_ANCIEN,
    PAS_FINI,
    FINIE,
}

/** [compte] : ce que dit le fournisseur, ou nul s'il ne dit rien. */
fun causeArret(
    panne: Panne,
    compte: EtatCompte?,
): CauseArret =
    when (panne) {
        Panne.FORMAT -> CauseArret.FORMAT
        Panne.PROTEGE -> CauseArret.PROTEGE
        Panne.CERTIFICAT -> CauseArret.CERTIFICAT
        Panne.RESEAU, Panne.AUTRE -> CauseArret.MUETTE
        Panne.REFUS, Panne.COMPLET ->
            when (compte) {
                EtatCompte.ACTIF -> CauseArret.REFUS
                EtatCompte.COMPLET -> CauseArret.COMPLET
                EtatCompte.INACTIF -> CauseArret.EXPIRE
                null -> CauseArret.PEUT_ETRE_COMPLET
            }
    }
