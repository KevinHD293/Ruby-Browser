package vn.tp.yue.media

import org.junit.Assert.assertEquals
import org.junit.Test

class PipControllerTest {
    @Test fun threeSlotDefaultsToSeekForward() {
        assertEquals(
            listOf(
                PipController.ACTION_BROWSER_REW,
                PipController.ACTION_BROWSER_TOGGLE,
                PipController.ACTION_BROWSER_FWD
            ),
            PipController.browserActionIds(maxActions = 3, preferBgAudio = false)
        )
    }

    @Test fun threeSlotCanPreferBackgroundAudio() {
        assertEquals(
            listOf(
                PipController.ACTION_BROWSER_REW,
                PipController.ACTION_BROWSER_TOGGLE,
                PipController.ACTION_BROWSER_BG_AUDIO
            ),
            PipController.browserActionIds(maxActions = 3, preferBgAudio = true)
        )
    }

    @Test fun fourOrMoreSlotsAlwaysIncludeBoth() {
        val expected = listOf(
            PipController.ACTION_BROWSER_REW,
            PipController.ACTION_BROWSER_TOGGLE,
            PipController.ACTION_BROWSER_FWD,
            PipController.ACTION_BROWSER_BG_AUDIO
        )
        assertEquals(expected, PipController.browserActionIds(maxActions = 4, preferBgAudio = false))
        assertEquals(expected, PipController.browserActionIds(maxActions = 4, preferBgAudio = true))
    }
}
