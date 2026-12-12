package com.callscribe.app.payments

import android.content.Context
import org.robolectric.annotation.ConscryptMode
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = android.app.Application::class)
class DeveloperOptionsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun eachSystemFlagIndependentlyShowsAnHonestWarningAndReadingNeverChangesIt() {
        for (mask in 0..7) {
            DeveloperOptions.keys.forEachIndexed { index, key ->
                Settings.Global.putInt(context.contentResolver, key, (mask shr index) and 1)
            }
            val state = DeveloperOptions.read(context)
            assertEquals(mask, state.mask)
            assertEquals(mask != 0, state.showWarning(0))
            assertFalse(state.showWarning(mask))
            DeveloperOptions.keys.forEachIndexed { index, key ->
                assertEquals((mask shr index) and 1, Settings.Global.getInt(context.contentResolver, key))
            }
        }
    }

    @Test fun missingSettingsStayQuietAndChangedFlagsInvalidateDismissal() {
        assertFalse(DeveloperOptions.read(context).showWarning(0))
        assertTrue(DeveloperOptionsState(false, true, false).showWarning(1))
        assertFalse(DeveloperOptionsState(false, false, false).showWarning(7))
    }
}
