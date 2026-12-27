package app.zapea.tv.essai

import android.os.Debug
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import app.zapea.coeur.guide.Position

private const val LENT_MS = 200
private const val DERNIERS = 60

/** Délai entre une touche et l'image qui montre son effet, et mémoire de l'application. */
class MesuresGuide {
    private var appuiA = 0L
    private var positionAppui: Position? = null
    private val derniers = ArrayDeque<Long>()
    private var memoireDepart = 0L

    var nombre by mutableIntStateOf(0)
        private set
    var pire by mutableLongStateOf(0)
        private set
    var lents by mutableIntStateOf(0)
        private set
    var hausseMemoire by mutableIntStateOf(0)
        private set

    val mediane: Long get() = if (derniers.isEmpty()) 0 else derniers.sorted()[derniers.size / 2]

    /** Si plusieurs touches attendent la même image, la plus ancienne compte. */
    fun appui(
        a: Long,
        position: Position,
    ) {
        if (appuiA == 0L || position == positionAppui) {
            appuiA = a
            positionAppui = position
        }
    }

    fun image(a: Long) {
        if (appuiA == 0L) return
        val delai = a - appuiA
        appuiA = 0
        nombre++
        pire = maxOf(pire, delai)
        if (delai > LENT_MS) lents++
        derniers.addLast(delai)
        if (derniers.size > DERNIERS) derniers.removeFirst()
    }

    /** Hausse en pour cent depuis le premier relevé, après ramasse-miettes. */
    fun releverMemoire() {
        val memoire = memoireUtilisee()
        if (memoireDepart == 0L) memoireDepart = memoire
        hausseMemoire = maxOf(hausseMemoire, ((memoire - memoireDepart) * 100 / memoireDepart).toInt())
    }

    fun recommencerMemoire() {
        memoireDepart = 0
        hausseMemoire = 0
    }
}

private fun memoireUtilisee(): Long {
    val java = Runtime.getRuntime()
    repeat(2) {
        java.gc()
        System.runFinalization()
    }
    return java.totalMemory() - java.freeMemory() + Debug.getNativeHeapAllocatedSize()
}
