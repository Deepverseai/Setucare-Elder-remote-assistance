package com.setucare.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SetuCareAppInstrumentedTest {
    @Test
    fun appContextUsesSetuCarePackageAndStrings() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(BuildConfig.APPLICATION_ID, appContext.packageName)
        assertEquals("com.setucare.app", appContext.packageName)
        assertEquals("SetuCare", appContext.getString(R.string.app_name))
        assertEquals("Helping Loved Ones, From Anywhere.", appContext.getString(R.string.app_tagline))
    }
}
