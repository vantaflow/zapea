package app.zapea.tv.ecrans

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val COTE = 24f
private const val TRAIT = 2f

/** Icônes dessinées pour Zapéa, au trait, dans un carré de 24 (maquettes du chantier). */
internal enum class Icone(
    val trace: String,
) {
    ACCUEIL("M4 11L12 4l8 7v9h-5v-6H9v6H4z"),
    CHAINES("M3 6h18v11H3zM8 21h8M12 17v4"),
    GUIDE("M4 5h16v14H4zM4 10h16M10 10v9M15 10v9"),
    FILMS("M4 5h16v14H4zM8 5v14M16 5v14M4 9.5h4M4 14.5h4M16 9.5h4M16 14.5h4"),
    SERIES("M6 4h14v10H6zM4 8v10h13M10 7.5v3l3-1.5z"),
    RECHERCHE("M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16.2 16.2L21 21"),
    REGLAGES(
        "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1" +
            "M18.4 5.6l-2.1 2.1M7.7 16.3l-2.1 2.1",
    ),
    CADENAS("M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3M12 14.5v2"),
    LISTE("M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01"),
    DEPUIS_LE_DEBUT("M4 12a8 8 0 1 0 3-6.2M4 4v4h4"),
    SON("M4 6h16v10H9l-5 4zM8 11h.01M12 11h.01M16 11h.01"),
    FAVORI("M12 20S4 15 4 9.2A4.2 4.2 0 0 1 12 7a4.2 4.2 0 0 1 8 2.2C20 15 12 20 12 20z"),
    PLUS("M5 12h.01M12 12h.01M19 12h.01"),
    LECTURE("M8 5l11 7-11 7z"),
    PAUSE("M9 5v14M15 5v14"),
    RECULER("M11 6l-7 6 7 6zM20 6l-7 6 7 6z"),
    AVANCER("M4 6l7 6-7 6zM13 6l7 6-7 6z"),
    DIRECT(
        "M12 12h.01M8.5 15.5a5 5 0 0 1 0-7M15.5 8.5a5 5 0 0 1 0 7M5.6 18.4a9 9 0 0 1 0-12.8" +
            "M18.4 5.6a9 9 0 0 1 0 12.8",
    ),
    FERMER("M6 6l12 12M18 6L6 18"),
    SUITE("M9.5 6l6 6-6 6"),
    MASQUEES("M3 12s3.3-6 9-6 9 6 9 6-3.3 6-9 6-9-6-9-6zM5 19L19 5"),
    SAUVEGARDE("M12 4v10M8 10.5l4 4 4-4M4 17v3h16v-3"),
    LANGUE(
        "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM3.5 9.5h17M3.5 14.5h17M12 3c-5 5.5-5 12.5 0 18" +
            "M12 3c5 5.5 5 12.5 0 18",
    ),
    INFOS("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 11v5M12 7.6h.01"),
    TELEPHONE("M7 3h10v18H7zM11 18h2"),
    FICHIER("M6 3h8l4 4v14H6zM14 3v4h4"),
    SUIVANT("M6 5l9 7-9 7zM18.5 5v14"),
    VU("M5 12.5l4.5 4.5L19 7.5"),
    COMPTE("M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4.5 20c1-4 4-5.5 7.5-5.5s6.5 1.5 7.5 5.5"),
    ;

    /** Lu une seule fois, au premier dessin. */
    val image: ImageVector by lazy { dessiner(plein = false) }
    val pleine: ImageVector by lazy { dessiner(plein = true) }

    private fun dessiner(plein: Boolean): ImageVector {
        val dessin = ImageVector.Builder(name, COTE.dp, COTE.dp, COTE, COTE)
        dessin.addPath(
            pathData = addPathNodes(trace),
            fill = if (plein) SolidColor(Color.Black) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = TRAIT,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        return dessin.build()
    }
}

/** Sans nom à elle : celui de l'élément qui la porte est lu. [plein] : remplie, pour ce qui est déjà choisi. */
@Composable
internal fun Dessin(
    icone: Icone,
    couleur: Color,
    modifier: Modifier = Modifier,
    cote: Dp = 22.dp,
    plein: Boolean = false,
) = Image(
    rememberVectorPainter(if (plein) icone.pleine else icone.image),
    contentDescription = null,
    modifier = modifier.size(cote),
    colorFilter = ColorFilter.tint(couleur),
)
