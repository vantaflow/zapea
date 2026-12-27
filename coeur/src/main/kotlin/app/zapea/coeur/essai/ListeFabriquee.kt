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
                        "group-title=\"Groupe ${i % 40}\" catchup=\"default\" catchup-days=\"3\"," +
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
