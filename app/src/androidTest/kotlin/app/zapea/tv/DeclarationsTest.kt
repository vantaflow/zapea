package app.zapea.tv

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeclarationsTest {
    private val contexte = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun lesDeuxAccueilsMontrentLApplication() {
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).forEach { categorie ->
            val intention = Intent(Intent.ACTION_MAIN).addCategory(categorie).setPackage(contexte.packageName)
            assertEquals(categorie, 1, contexte.packageManager.queryIntentActivities(intention, 0).size)
        }
    }

    @Test
    fun laBanniereEstDeclaree() {
        assertNotEquals(0, contexte.applicationInfo.banner)
    }

    @Test
    fun laSauvegardeAutomatiqueEstRefusee() {
        assertEquals(0, contexte.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
