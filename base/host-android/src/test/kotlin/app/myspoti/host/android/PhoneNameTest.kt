// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package app.myspoti.host.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneNameTest {

    @Test
    fun `clean rejects blanks and placeholder system strings`() {
        assertNull(PhoneName.clean(null))
        assertNull(PhoneName.clean("   "))
        assertNull(PhoneName.clean("..."))
        assertNull(PhoneName.clean("Searching..."))
        assertNull(PhoneName.clean("searching"))
        assertNull(PhoneName.clean("unknown"))
        assertNull(PhoneName.clean("UNKNOWN"))
        assertEquals("Pixel 10 Pro", PhoneName.clean("  Pixel 10 Pro  "))
    }

    @Test
    fun `resolve prefers device_name then bluetooth_name then model then manufacturer`() {
        assertEquals(
            "My Custom Phone",
            PhoneName.resolve(
                deviceName = "My Custom Phone",
                bluetoothName = "BT Name",
                model = "SM-S938B",
                manufacturer = "samsung",
            ),
        )
        assertEquals(
            "BT Name",
            PhoneName.resolve(
                deviceName = "Searching...",
                bluetoothName = "BT Name",
                model = "SM-S938B",
                manufacturer = "samsung",
            ),
        )
        assertEquals(
            "SM-S938B",
            PhoneName.resolve(
                deviceName = null,
                bluetoothName = "...",
                model = "SM-S938B",
                manufacturer = "samsung",
            ),
        )
        assertEquals(
            "Samsung",
            PhoneName.resolve(
                deviceName = "",
                bluetoothName = "unknown",
                model = "UNKNOWN",
                manufacturer = "samsung",
            ),
        )
    }

    @Test
    fun `resolve falls back to Revera and never exposes upstream brand`() {
        val fallback = PhoneName.resolve(
            deviceName = null,
            bluetoothName = null,
            model = null,
            manufacturer = null,
        )
        assertEquals("Revera", fallback)
        assertNotEquals("Spotify", fallback)
    }
}
