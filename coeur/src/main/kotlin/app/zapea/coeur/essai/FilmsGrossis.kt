package app.zapea.coeur.essai

private const val PAQUET = 188
private const val SEGMENT = 0x18538067L
private const val SOMMAIRE = 0x114D9B74L
private const val ENTREE = 0x4DBBL
private const val NOM_ENTREE = 0x53ABL
private const val PLACE_ENTREE = 0x53ACL
private const val INDEX = 0x1C53BB6BL
private const val VIDE = 0xEC
private const val EN_TETE_VIDE = 9
private const val OCTETS_TAILLE = 8

/*
 * Petites vidéos d'essai alourdies de remplissage, que tout lecteur saute : elles dépassent la taille qu'un serveur
 * sans sauts permet de relire, sans mettre de gros fichiers dans le dépôt.
 */

/** Ajoute des paquets vides entre les autres, jusqu'à dépasser [taille]. */
fun grossirTs(
    video: ByteArray,
    taille: Int,
): ByteArray {
    val vides = taille / video.size + 1
    val vide = ByteArray(PAQUET) { 0xFF.toByte() }
    byteArrayOf(0x47, 0x1F, 0xFF.toByte(), 0x10).copyInto(vide)
    val sortie = ByteArray(video.size * (vides + 1))
    for (rang in 0 until video.size / PAQUET) {
        val place = rang * (vides + 1) * PAQUET
        video.copyInto(sortie, place, rang * PAQUET, (rang + 1) * PAQUET)
        for (n in 1..vides) vide.copyInto(sortie, place + n * PAQUET)
    }
    return sortie
}

/** Ajoute une boîte libre à la fin. */
fun grossirMp4(
    video: ByteArray,
    ajout: Int,
): ByteArray = video + entier(ajout.toLong(), 4) + "free".toByteArray() + ByteArray(ajout - 8)

/** Ajoute un bloc vide juste avant l'index, comme dans un vrai film où il est loin du début. */
fun grossirMkv(
    video: ByteArray,
    ajout: Int,
): ByteArray {
    val segment = elements(video, 0, video.size).first { it.id == SEGMENT }
    val enfants = elements(video, segment.contenu, segment.fin)
    val index = enfants.first { it.id == INDEX }
    val sommaire = enfants.first { it.id == SOMMAIRE }
    val entrees = elements(video, sommaire.contenu, sommaire.fin).filter { it.id == ENTREE }
    val champs = entrees.map { elements(video, it.contenu, it.fin) }
    val versIndex = champs.first { lus -> lus.any { it.id == NOM_ENTREE && video.nombre(it.contenu, it.fin) == INDEX } }
    val place = versIndex.first { it.id == PLACE_ENTREE }
    val sortie = video.copyOf()
    val decalee = video.nombre(place.contenu, place.fin) + ajout
    entier(decalee, place.fin - place.contenu).copyInto(sortie, place.contenu)
    require(segment.contenu - segment.debut == 4 + OCTETS_TAILLE) { "taille du segment trop courte" }
    enTaille(segment.fin - segment.contenu + ajout.toLong()).copyInto(sortie, segment.debut + 4)
    val vide = byteArrayOf(VIDE.toByte()) + enTaille((ajout - EN_TETE_VIDE).toLong()) + ByteArray(ajout - EN_TETE_VIDE)
    return sortie.copyOfRange(0, index.debut) + vide + sortie.copyOfRange(index.debut, sortie.size)
}

private class Element(
    val id: Long,
    val debut: Int,
    val contenu: Int,
    val fin: Int,
)

private fun elements(
    video: ByteArray,
    debut: Int,
    fin: Int,
): List<Element> {
    val lus = mutableListOf<Element>()
    var ici = debut
    while (ici < fin) {
        val finId = ici + longueur(video[ici])
        val finTaille = finId + longueur(video[finId])
        val marque = 1L shl (7 * (finTaille - finId))
        val taille = video.nombre(finId, finTaille) - marque
        lus += Element(video.nombre(ici, finId), ici, finTaille, finTaille + taille.toInt())
        ici = lus.last().fin
    }
    return lus
}

/** Un nombre Matroska dit sa longueur par la place de son premier bit. */
private fun longueur(premier: Byte): Int = (premier.toInt() and 0xFF).countLeadingZeroBits() - 24 + 1

private fun ByteArray.nombre(
    debut: Int,
    fin: Int,
): Long = (debut until fin).fold(0L) { lu, i -> (lu shl 8) or (this[i].toLong() and 0xFF) }

private fun entier(
    valeur: Long,
    octets: Int,
): ByteArray {
    require(octets == OCTETS_TAILLE || valeur < 1L shl (8 * octets)) { "nombre trop grand pour sa place" }
    return ByteArray(octets) { (valeur shr (8 * (octets - 1 - it))).toByte() }
}

private fun enTaille(taille: Long): ByteArray = entier(taille or (1L shl 56), OCTETS_TAILLE)
