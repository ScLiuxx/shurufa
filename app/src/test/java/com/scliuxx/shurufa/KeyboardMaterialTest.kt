package com.scliuxx.shurufa

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyboardMaterialTest {
    @Test fun followsTheSystemBlurCapability() {
        assertEquals(KeyboardMaterial.WINDOW_BLUR, KeyboardMaterial.choose(true, false, true))
        assertEquals(KeyboardMaterial.FROSTED, KeyboardMaterial.choose(true, false, false))
    }

    @Test fun passwordFieldsAndDisabledMaterialAlwaysUseASolidSurface() {
        assertEquals(KeyboardMaterial.SOLID, KeyboardMaterial.choose(true, true, true))
        assertEquals(KeyboardMaterial.SOLID, KeyboardMaterial.choose(true, true, false))
        assertEquals(KeyboardMaterial.SOLID, KeyboardMaterial.choose(false, false, true))
    }
}
