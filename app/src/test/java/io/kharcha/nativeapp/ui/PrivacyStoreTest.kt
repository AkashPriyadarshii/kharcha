package io.kharcha.nativeapp.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PrivacyStoreTest {

    @Test
    fun memoryFallbackStartsVisibleAndTogglesBothWays() = runBlocking {
        val store = PrivacyStore(settingsStore = null)
        assertEquals(false, store.stealthFlow().first())
        store.setStealth(true)
        assertEquals(true, store.stealthFlow().first())
        store.setStealth(false)
        assertEquals(false, store.stealthFlow().first())
    }
}
