package app.zapea.coeur.lecture

import app.zapea.coeur.listes.nettoyerNom

/** Au-delà, ce n'est plus un choix : un fichier peut en annoncer des milliers. */
private const val PISTES_MAX = 40
private const val NOM_DE_PISTE_MAX = 40
private const val LIGNES_MAX = 6
private const val LIGNE_MAX = 120

/** Tout ce qui ne se voit pas, y compris ce qui retourne le sens de l'écriture. Le retour à la ligne est lu avant. */
private val INVISIBLES = Regex("[\\p{Cntrl}\\p{Cf}]+")

/** Pistes à proposer pour ce type, dans l'ordre du fichier : le rang de chacune reste le sien. */
fun List<Piste>.proposees(type: TypePiste): List<Piste> = filter { it.type == type }.take(PISTES_MAX)

/** Nom écrit dans la vidéo par son auteur, réduit à ce qui peut s'afficher ; nul s'il n'en reste rien. */
val Piste.nomClair: String? get() = nom?.let { nettoyerNom(it, NOM_DE_PISTE_MAX) }?.ifEmpty { null }

/** Sous-titres venus de la vidéo : quelques lignes courtes, jamais de quoi couvrir l'image. */
fun sousTitresClairs(textes: List<String>): String {
    val lignes = textes.asSequence().flatMap { it.lineSequence() }.map { it.replace(INVISIBLES, " ").trim() }
    return lignes
        .filter { it.isNotEmpty() }
        .take(LIGNES_MAX)
        .joinToString("\n") { it.take(LIGNE_MAX) }
}
