package app.zapea.tv.donnees

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Films et séries, d'où venait chaque liste, combien de vidéos elle permet, enregistrements, recherche dans les films
 * et favoris. Noms et ordre attendus par Room : à comparer avec `app/schemas` avant de publier.
 */
private val CREATIONS_2 =
    listOf(
        "ALTER TABLE `liste` ADD COLUMN `maison` INTEGER",
        "ALTER TABLE `liste` ADD COLUMN `connexions` INTEGER",
        "CREATE TABLE IF NOT EXISTS `catalogue` (`liste` INTEGER NOT NULL, `sorte` TEXT NOT NULL, " +
            "`importee` INTEGER, `tentative` INTEGER, `echec` TEXT, `surplus` INTEGER NOT NULL, " +
            "PRIMARY KEY(`liste`, `sorte`), " +
            "FOREIGN KEY(`liste`) REFERENCES `liste`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `categorie` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`liste` INTEGER NOT NULL, `sorte` TEXT NOT NULL, `cle` TEXT NOT NULL, `nom` TEXT NOT NULL, " +
            "`verrou` TEXT NOT NULL, `ordre` INTEGER NOT NULL, `generation` INTEGER NOT NULL, " +
            "`titres` INTEGER NOT NULL, `complete` INTEGER NOT NULL, `importee` INTEGER, `tentative` INTEGER, " +
            "`echec` TEXT, `ouverte` INTEGER NOT NULL, `indexee` INTEGER, " +
            "FOREIGN KEY(`liste`) REFERENCES `liste`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_categorie_liste_sorte_cle` " +
            "ON `categorie` (`liste`, `sorte`, `cle`)",
        "CREATE TABLE IF NOT EXISTS `titre` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`liste` INTEGER NOT NULL, `categorie` INTEGER NOT NULL, `generation` INTEGER NOT NULL, " +
            "`ordre` INTEGER NOT NULL, `cle` TEXT NOT NULL, `empreinte` TEXT NOT NULL, `nom` TEXT NOT NULL, " +
            "`conteneur` TEXT NOT NULL, `adulte` INTEGER NOT NULL, `verrous` TEXT NOT NULL, `annee` TEXT, " +
            "`note` TEXT, `serie` TEXT NOT NULL, `saison` INTEGER, `episode` INTEGER, `affiche` BLOB, " +
            "`adresse` BLOB, " +
            "FOREIGN KEY(`categorie`) REFERENCES `categorie`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_titre_categorie_generation_serie_ordre` " +
            "ON `titre` (`categorie`, `generation`, `serie`, `ordre`)",
        "CREATE INDEX IF NOT EXISTS `index_titre_liste_cle` ON `titre` (`liste`, `cle`)",
        "CREATE INDEX IF NOT EXISTS `index_titre_liste_empreinte` ON `titre` (`liste`, `empreinte`)",
        "CREATE TABLE IF NOT EXISTS `position` (`liste` INTEGER NOT NULL, `cle` TEXT NOT NULL, " +
            "`empreinte` TEXT NOT NULL, `titre` TEXT NOT NULL, `nom` TEXT NOT NULL, `conteneur` TEXT NOT NULL, " +
            "`adulte` INTEGER NOT NULL, `verrous` TEXT NOT NULL, `affiche` BLOB, `saison` INTEGER, " +
            "`episode` INTEGER, `position` INTEGER NOT NULL, `duree` INTEGER NOT NULL, `vu` INTEGER NOT NULL, " +
            "`quand` INTEGER NOT NULL, PRIMARY KEY(`liste`, `cle`, `empreinte`), " +
            "FOREIGN KEY(`liste`) REFERENCES `liste`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `enregistrement` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`liste` INTEGER NOT NULL, `cle` TEXT NOT NULL, `empreinte` TEXT NOT NULL, `chaine` TEXT NOT NULL, " +
            "`titre` TEXT, `verrouille` INTEGER NOT NULL, `debut` INTEGER NOT NULL, `fin` INTEGER NOT NULL, " +
            "`cause` TEXT, `dossier` TEXT NOT NULL, `nom` TEXT NOT NULL, `parties` INTEGER NOT NULL, " +
            "`octets` INTEGER NOT NULL, `coutures` TEXT NOT NULL)",
        "CREATE TABLE IF NOT EXISTS `repertoire` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`liste` INTEGER NOT NULL, `categorie` INTEGER NOT NULL, `cle` TEXT NOT NULL, " +
            "`empreinte` TEXT NOT NULL, `nom` TEXT NOT NULL, `adulte` INTEGER NOT NULL, `verrous` TEXT NOT NULL, " +
            "FOREIGN KEY(`categorie`) REFERENCES `categorie`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_repertoire_categorie` ON `repertoire` (`categorie`)",
        "CREATE INDEX IF NOT EXISTS `index_repertoire_liste_cle` ON `repertoire` (`liste`, `cle`)",
        // Room pose lui-même, après la migration, les déclencheurs qui tiennent cet index à jour.
        "CREATE VIRTUAL TABLE IF NOT EXISTS `repertoire_index` " +
            "USING FTS4(`nom` TEXT NOT NULL, tokenize=unicode61, content=`repertoire`, prefix=`2`)",
        "CREATE TABLE IF NOT EXISTS `favori_titre` (`liste` INTEGER NOT NULL, `cle` TEXT NOT NULL, " +
            "`empreinte` TEXT NOT NULL, `nom` TEXT NOT NULL, `conteneur` TEXT NOT NULL, `adulte` INTEGER NOT NULL, " +
            "`verrous` TEXT NOT NULL, `annee` TEXT, `note` TEXT, `affiche` BLOB, `quand` INTEGER NOT NULL, " +
            "PRIMARY KEY(`liste`, `cle`, `empreinte`), " +
            "FOREIGN KEY(`liste`) REFERENCES `liste`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )

/** Ajoute seulement : rien de la version 0.2.0 n'est touché. */
internal val MIGRATION_1_2 =
    object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) = CREATIONS_2.forEach { db.execSQL(it) }
    }
