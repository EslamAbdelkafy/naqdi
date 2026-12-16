package com.example

import android.app.Application
import android.content.res.Configuration
import android.os.Looper
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.ui.MoreSubScreen
import com.example.ui.NaqdiTab
import com.example.ui.NaqdiViewModel
import com.example.ui.i18n.Strings
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.EmeraldPrimaryDark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ExampleRobolectricTest {

    @Test
    fun `verify native compose emerald theme bilingual branding and package`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertEquals("com.naqdi.app", app.packageName)

        // Verify string resources in default (English) and Arabic (values-ar/strings.xml)
        val enConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.ENGLISH) }
        val arConfig = Configuration(app.resources.configuration).apply { setLocale(Locale("ar")) }
        assertEquals("Naqdi", app.createConfigurationContext(enConfig).getString(R.string.app_name))
        assertEquals("نقدي", app.createConfigurationContext(arConfig).getString(R.string.app_name))

        // Verify Compose UI bilingual strings and Emerald theme tokens
        assertEquals("نقدي", Strings.appName("ar"))
        assertEquals("Naqdi", Strings.appName("en"))
        assertEquals("ج.م", Strings.cur("ar"))
        assertEquals("EGP", Strings.cur("en"))
        assertEquals(Color(0xFF16865A), EmeraldPrimary)
        assertEquals(Color(0xFF1E9D6A), EmeraldPrimaryDark)
    }

    @Test
    fun `verify native viewmodel back press navigation hierarchy`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = NaqdiViewModel(app)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        vm.openMoreSub(MoreSubScreen.BACKUP_JSON)
        assertEquals(NaqdiTab.MORE, vm.selectedTab.value)
        assertEquals(MoreSubScreen.BACKUP_JSON, vm.moreSub.value)

        assertTrue("First back press should return from JSON backup screen to More hub", vm.handleBackPress())
        assertEquals(NaqdiTab.MORE, vm.selectedTab.value)
        assertEquals(MoreSubScreen.HUB, vm.moreSub.value)

        assertTrue("Second back press should return from More hub to Home tab", vm.handleBackPress())
        assertEquals(NaqdiTab.HOME, vm.selectedTab.value)
    }
}
