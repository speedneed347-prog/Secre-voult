package com.example

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read English and Bengali localized strings from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("PhotoVault", context.getString(R.string.app_name))
        assertEquals("Photos", context.getString(R.string.nav_photos))

        val bnConfig = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("bn"))
        }
        val bnContext = context.createConfigurationContext(bnConfig)
        assertEquals("ছবি", bnContext.getString(R.string.nav_photos))
        assertEquals("ব্যাকআপ", bnContext.getString(R.string.nav_backup))
    }
}
