// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package app.myspoti.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EngineConfigNameTest {

    @Test
    fun default_config_preserves_web_player_name() {
        assertEquals("Web Player (Firefox)", EngineConfig().deviceName)
        assertEquals("Web Player (Chrome)", EngineConfig(browserName = "Chrome", deviceNameOverride = "   ").deviceName)
    }

    @Test
    fun device_name_override_sets_phone_name() {
        val cfg = EngineConfig(browserName = "Chrome", deviceNameOverride = "Pixel 10 Pro")
        assertEquals("Pixel 10 Pro", cfg.deviceName)
    }
}
