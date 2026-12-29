package app.zapea.coeur.essai

/** Liste M3U inventée, aussi bavarde qu'une vraie. */
fun m3uFabriquee(
    nombre: Int,
    serveur: String = "http://exemple.invalid",
): FluxFabrique =
    FluxFabrique(
        sequence {
            yield("#EXTM3U url-tvg=\"$serveur/guide.xml\"\n")
            for (i in 1..nombre) {
                yield(
                    "#EXTINF:-1 tvg-id=\"essai$i.zz\" tvg-chno=\"$i\" tvg-logo=\"$serveur/logos/$i.png\" " +
                        "group-title=\"Groupe ${i % 40}\" catchup=\"shift\" catchup-days=\"3\"," +
                        "Chaîne d'essai $i HD\n" +
                        "$serveur/live/quelquun/invente/$i.ts\n",
                )
            }
        },
    )

/** Réponse Xtream inventée. */
fun xtreamFabrique(nombre: Int): FluxFabrique =
    FluxFabrique(
        sequence {
            yield("[")
            for (i in 1..nombre) {
                val separateur = if (i == 1) "" else ","
                yield(
                    "$separateur{\"num\":$i,\"name\":\"Cha\\u00eene $i\",\"stream_id\":$i,\"stream_icon\":" +
                        "\"http:\\/\\/exemple.invalid\\/$i.png\",\"category_id\":\"${i % 40}\",\"tv_archive\":1," +
                        "\"tv_archive_duration\":\"7\",\"epg_channel_id\":null}",
                )
            }
            yield("]")
        },
    )

/**
 * Une catégorie de films inventée, au poids mesuré chez un vrai fournisseur : environ 400 octets par titre.
 * [resume] : longueur du résumé ajouté à chacun ; 1 100 donne le poids d'une série. [premier] et [categorie] : pour un
 * catalogue entier, où chaque titre a son numéro.
 */
fun titresFabriques(
    nombre: Int,
    resume: Int = 0,
    premier: Int = 1,
    categorie: Int = 1,
): FluxFabrique {
    val texte = "Mot ".repeat(resume / 4)
    return FluxFabrique(
        sequence {
            yield("[")
            for (i in premier until premier + nombre) {
                val separateur = if (i == premier) "" else ","
                yield(
                    "$separateur{\"num\":$i,\"name\":\"Film invent\\u00e9 num\\u00e9ro $i\",\"stream_id\":$i," +
                        "\"stream_icon\":\"http:\\/\\/exemple.invalid\\/affiches\\/$i.jpg\"," +
                        "\"rating\":\"7.${i % 10}\",\"rating_5based\":3.5,\"added\":\"1700000000\"," +
                        "\"is_adult\":\"0\",\"category_id\":\"$categorie\",\"category_ids\":[$categorie]," +
                        "\"container_extension\":\"mkv\",\"custom_sid\":\"\",\"direct_source\":\"\",\"tmdb\":\"$i\"," +
                        "\"stream_type\":\"movie\",\"trailer\":\"\",\"plot\":\"$texte\"}",
                )
            }
            yield("]")
        },
    )
}
