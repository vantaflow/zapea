package app.zapea.coeur.guide

import app.zapea.coeur.listes.CauseEchec
import app.zapea.coeur.listes.EchecLecture
import app.zapea.coeur.listes.decoder
import app.zapea.coeur.listes.nettoyerNom
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

const val LIMITE_GUIDE = 500_000_000L
private const val TITRE_MAX = 200
private const val RESUME_MAX = 600
private const val DUREE_SUPPOSEE = 60 * 60_000L
private const val ENTETE_MAX = 4 * 1024
private const val NOM_MAX = 200
private const val DUREE_MIN = 60_000L

/** Neuf jours de programmes de six minutes : au-delà, le guide est fabriqué. */
private const val PAR_CHAINE_MAX = 2_000

/** Sans retour en arrière : un en-tête fabriqué ne doit pas prendre un temps démesuré. */
private val ATTRIBUT = Regex("(?<![\\w-])([\\w-]++)\\s*+=\\s*+(?:\"([^\"]*+)\"|'([^']*+)')")
private val CODAGE = Regex("encoding\\s*=\\s*[\"']([\\w.:-]{1,40})[\"']")
private val ESPERLUETTE = Regex("&(?!(?:amp|lt|gt|quot|apos|#\\d{1,7}|#x[0-9a-fA-F]{1,6});)")
private val INTERDITS = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")

class ProgrammeLu(
    val canal: Canal,
    val debut: Long,
    val fin: Long,
    val titre: String,
    val resume: String?,
)

/** [ignores] : programmes illisibles, sans compter ceux des chaînes inconnues ou hors période. */
class BilanGuide(
    val gardes: Int,
    val ignores: Int,
    val complet: Boolean,
)

/** Lit un guide XMLTV au fil de l'eau. Seuls les programmes utiles aux [connues] sont analysés. */
class LecteurXmltv(
    flux: InputStream,
    private val connues: Connues,
) {
    private val blocs = Blocs(flux)
    private val analyseur by lazy { Analyseur() }
    private var gardes = 0
    private var illisibles = 0
    private val codage by lazy { CODAGE.find(blocs.prologue)?.groupValues?.get(1) }

    /**
     * Seuls les noms connus des listes sont retenus : un guide aux millions de chaînes ne remplit pas la mémoire.
     * [porteurs] : chaîne de chaque nom, vide si plusieurs le portent ; [noms] : l'inverse.
     */
    private val porteurs = mutableMapOf<String, String>()
    private val noms = mutableMapOf<String, MutableSet<String>>()
    private val canaux = mutableMapOf<String, Canal>()
    private val parCanal = mutableMapOf<Canal, Int>()

    /** Programme sans heure de fin : elle vient du suivant de la même chaîne. */
    private val sansFin = mutableMapOf<String, Brut>()

    private class Brut(
        val canal: Canal,
        val debut: Long,
        val titre: String,
        val resume: String?,
    )

    /** Valable une fois [programmes] entièrement lus. */
    fun bilan() = BilanGuide(gardes, illisibles + blocs.perdus, blocs.complet)

    /** Lève [EchecLecture] si le fichier n'est pas un guide. */
    fun programmes(): Sequence<ProgrammeLu> =
        sequence {
            while (true) {
                val bloc = blocs.suivant() ?: break
                if (bloc.programme) {
                    lireProgramme(bloc).filter(::admis).forEach { yield(garder(it)) }
                } else {
                    lireChaine(bloc)
                }
            }
            if (!blocs.reconnu) throw EchecLecture(CauseEchec.PAS_UNE_LISTE)
            val derniers = sansFin.values.map { it.jusqu(it.debut + DUREE_SUPPOSEE) }
            derniers.filter(::admis).forEach { yield(garder(it)) }
        }

    /** Trop court, ou un de trop pour sa chaîne : compté comme illisible. */
    private fun admis(programme: ProgrammeLu): Boolean {
        val nombre = parCanal[programme.canal] ?: 0
        val admis = programme.fin - programme.debut >= DUREE_MIN && nombre < PAR_CHAINE_MAX
        if (admis) parCanal[programme.canal] = nombre + 1 else illisibles++
        return admis
    }

    private fun garder(programme: ProgrammeLu) = programme.also { gardes++ }

    private fun Brut.jusqu(fin: Long) = ProgrammeLu(canal, debut, minOf(fin, debut + JOUR_MS), titre, resume)

    private fun attributs(bloc: Bloc): Map<String, String> {
        val fin = bloc.octets.indexOf('>'.code.toByte()).coerceIn(0, ENTETE_MAX)
        val entete = decoder(bloc.octets.copyOf(fin), codage)
        return ATTRIBUT.findAll(entete).associate {
            val (nom, double, simple) = it.destructured
            nom to deproteger(double + simple)
        }
    }

    private fun lireChaine(bloc: Bloc) {
        val id = attributs(bloc)["id"]?.let(::simplifier).orEmpty()
        if (id.isEmpty() || id.length > NOM_MAX) return
        val textes = analyseur.lire(texte(bloc)) ?: return
        val simples = textes.noms.map(::simplifier)
        simples.filter { it.isNotEmpty() && connues.periode("n:$it") != null }.forEach { nom -> porter(id, nom) }
    }

    /** Un nom porté par deux chaînes ne désigne plus personne. */
    private fun porter(
        id: String,
        nom: String,
    ) {
        val porteur = porteurs[nom]
        if (porteur == id) return
        porteurs[nom] = if (porteur == null) id else ""
        if (porteur == null) noms.getOrPut(id) { mutableSetOf() } += nom else noms[porteur]?.remove(nom)
    }

    /** Une chaîne inconnue n'est pas retenue : il peut y en avoir sans fin. */
    private fun canal(id: String): Canal? = canaux[id] ?: relier(id)?.also { canaux[id] = it }

    private fun relier(id: String): Canal? {
        val parNom = noms[id].orEmpty().map { "n:$it" }
        val periodes = (parNom + "i:$id").mapNotNull { cle -> connues.periode(cle)?.let { cle to it } }.toMap()
        if (periodes.isEmpty()) return null
        return Canal(periodes.keys, Periode(periodes.values.minOf { it.debut }, periodes.values.maxOf { it.fin }))
    }

    /** Zéro, un ou deux programmes : celui-ci peut donner sa fin au précédent. */
    private fun lireProgramme(bloc: Bloc): List<ProgrammeLu> {
        val attributs = attributs(bloc)
        val id = simplifier(attributs["channel"].orEmpty())
        val canal = canal(id) ?: return emptyList()
        val debut = heureXmltv(attributs["start"].orEmpty())
        val fin = attributs["stop"]?.let { heureXmltv(it) ?: 0 }
        if (debut == null || (fin != null && fin <= debut)) {
            illisibles++
            return emptyList()
        }
        val precedent = sansFin.remove(id)?.takeIf { it.debut < debut }?.jusqu(debut)
        val derniere = minOf(fin ?: Long.MAX_VALUE, debut + JOUR_MS)
        val utile = debut < canal.periode.fin && derniere > canal.periode.debut
        val brut = if (utile) analyser(bloc, canal, debut) else null
        if (brut != null && fin == null) sansFin[id] = brut
        return listOfNotNull(precedent, brut?.takeIf { fin != null }?.jusqu(fin ?: 0))
    }

    private fun analyser(
        bloc: Bloc,
        canal: Canal,
        debut: Long,
    ): Brut? {
        val textes = analyseur.lire(texte(bloc))
        val titre = textes?.titre?.let { nettoyerNom(it, TITRE_MAX) }.orEmpty()
        if (textes == null || titre.isEmpty()) {
            illisibles++
            return null
        }
        val resume = textes.resume.ifBlank { textes.sousTitre }
        return Brut(canal, debut, titre, nettoyerNom(resume, RESUME_MAX).ifEmpty { null })
    }

    private fun texte(bloc: Bloc) = decoder(bloc.octets, codage)
}

private fun deproteger(texte: String): String =
    if ('&' !in texte) {
        texte
    } else {
        val simples = mapOf("&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&apos;" to "'", "&#39;" to "'")
        simples.entries.fold(texte) { t, (code, signe) -> t.replace(code, signe) }.replace("&amp;", "&")
    }

private class Textes {
    val noms = mutableListOf<String>()
    var titre = ""
    var sousTitre = ""
    var resume = ""
}

/** Analyse un bloc à la fois. Aucune entité extérieure n'est jamais ouverte. */
private class Analyseur {
    private val sax = SAXParserFactory.newInstance().newSAXParser()

    /** Nul si le bloc est illisible, même après avoir réparé ses fautes les plus courantes. */
    fun lire(bloc: String): Textes? = essayer(bloc) ?: essayer(reparer(bloc))

    private fun essayer(bloc: String): Textes? {
        val suivi = Suivi()
        return try {
            sax.parse(InputSource(StringReader(bloc)), suivi)
            suivi.textes
        } catch (_: SAXException) {
            null
        }
    }

    /** « Tom & Jerry » écrit tel quel, et caractères interdits. */
    private fun reparer(bloc: String) = bloc.replace(INTERDITS, " ").replace(ESPERLUETTE, "&amp;")

    private class Suivi : DefaultHandler() {
        val textes = Textes()
        private val courant = StringBuilder()

        override fun resolveEntity(
            publicId: String?,
            systemId: String?,
        ): InputSource = throw SAXException("entité extérieure")

        override fun startElement(
            uri: String?,
            localName: String?,
            qName: String?,
            attributes: Attributes?,
        ) = courant.setLength(0)

        override fun characters(
            ch: CharArray,
            start: Int,
            length: Int,
        ) {
            courant.append(ch, start, length)
        }

        override fun endElement(
            uri: String?,
            localName: String?,
            qName: String?,
        ) {
            val texte = courant.toString().trim()
            courant.setLength(0)
            // Plusieurs langues : la première sert.
            when (qName?.ifEmpty { localName } ?: localName) {
                "display-name" -> textes.noms += texte
                "title" -> if (textes.titre.isEmpty()) textes.titre = texte
                "sub-title" -> if (textes.sousTitre.isEmpty()) textes.sousTitre = texte
                "desc" -> if (textes.resume.isEmpty()) textes.resume = texte
            }
        }
    }
}
