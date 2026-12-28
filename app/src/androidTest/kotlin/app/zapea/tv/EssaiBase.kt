package app.zapea.tv

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import app.zapea.coeur.secrets.ChaineImportee
import app.zapea.tv.donnees.Donnees
import app.zapea.tv.donnees.Enveloppe
import app.zapea.tv.donnees.EnveloppeKeystore
import app.zapea.tv.donnees.ouvrirBase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import java.security.KeyStore

private const val NOM = "essai.db"

/** Base et clé réservées aux essais, neuves à chaque test. */
abstract class EssaiBase {
    protected val alias = "zapea-essai"
    protected val contexte = InstrumentationRegistry.getInstrumentation().targetContext
    protected lateinit var donnees: Donnees

    @Before
    fun ouvrirNeuve() {
        contexte.deleteDatabase(NOM)
        oublierCle()
        rouvrir()
    }

    @After
    fun fermer() {
        donnees.fermer()
        contexte.deleteDatabase(NOM)
    }

    /** Une requête encore en route lèverait une erreur sur une base déjà fermée. */
    protected fun finir(portee: CoroutineScope) = runBlocking { portee.coroutineContext.job.cancelAndJoin() }

    protected fun ouvrir(enveloppe: Enveloppe) {
        donnees = Donnees(ouvrirBase(contexte, NOM), enveloppe)
    }

    /** Comme une nouvelle ouverture de l'application. */
    protected fun rouvrir(enveloppe: Enveloppe = EnveloppeKeystore(alias)) {
        if (::donnees.isInitialized) donnees.fermer()
        ouvrir(enveloppe)
    }

    protected fun oublierCle() {
        val magasin = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (magasin.containsAlias(alias)) magasin.deleteEntry(alias)
    }

    protected fun chaines(
        nombre: Int,
        prefixe: String = "Chaîne",
        serveur: String = "http://localhost:1",
    ): Sequence<ChaineImportee> =
        generateSequence(1) { it + 1 }.take(nombre).map {
            ChaineImportee("$prefixe $it", "Groupe ${it % 5}", "m:$it", "$serveur/$it", "$serveur/moi/code/$it.ts")
        }

    /** Par une autre connexion, à côté de l'application. */
    protected fun executer(sql: String) {
        val chemin = contexte.getDatabasePath(NOM).path
        SQLiteDatabase.openDatabase(chemin, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL(sql) }
    }

    /** Comme une mémoire pleine : la base refuse d'écrire dans [table]. */
    protected fun refuserLesEcritures(table: String) =
        executer("CREATE TRIGGER plein BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'plein'); END")
}
