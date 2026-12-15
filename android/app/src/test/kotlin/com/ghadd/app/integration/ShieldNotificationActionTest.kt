package com.ghadd.app.integration

import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShieldNotificationActionTest {
    @Test
    fun `no button while the shield is off`() {
        assertNull(shieldButtonFor(ShieldState.Disabled))
    }

    @Test
    fun `resume while the user paused it, pause otherwise`() {
        assertEquals(ShieldButton.RESUME, shieldButtonFor(ShieldState.PausedByUser(null)))
        assertEquals(ShieldButton.RESUME, shieldButtonFor(ShieldState.PausedByUser(123L)))
        assertEquals(ShieldButton.PAUSE, shieldButtonFor(ShieldState.Running(ShieldMode.BLUR, modelsReady = true)))
        assertEquals(ShieldButton.PAUSE, shieldButtonFor(ShieldState.Paused))
        assertEquals(ShieldButton.PAUSE, shieldButtonFor(ShieldState.ModelsMissing))
    }
}
