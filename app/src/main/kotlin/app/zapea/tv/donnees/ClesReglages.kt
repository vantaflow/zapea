package app.zapea.tv.donnees

/*
 * Clés des réglages gardés en base. Une nouvelle clé se range ici, et se décide : emportée par la sauvegarde,
 * ou propre à cette télé.
 */
const val LANGUE = "langue"
const val DELAI_LISTES = "delai_listes"

/** Rouvrir la dernière chaîne au lancement : [OUI], ou rien. */
const val REPRISE = "reprise"
const val OUI = "oui"

/** Dernières chaînes vues : propre à cette télé, et sans objet une fois les listes remplacées. */
const val VUES = "vues"

/** Compte changé sous des verrous de catégorie : propre à cette télé, et sans objet une fois les listes remplacées. */
const val VERROUS_A_REVOIR = "verrous_a_revoir"

/** Début de la préparation en cours de la recherche complète : propre à cette télé, et à ses listes d'aujourd'hui. */
const val INDEX_DEPUIS = "index_depuis"

/** Un réglage inconnu d'une sauvegarde est ignoré. */
internal val EMPORTES = listOf(LANGUE, DELAI_LISTES, REPRISE)
