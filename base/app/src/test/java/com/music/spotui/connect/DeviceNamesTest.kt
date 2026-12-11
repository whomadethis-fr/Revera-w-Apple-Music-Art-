package com.music.spotui.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceNamesTest {
    @Test fun sonosRoomNameIsReadFromTheDescription() {
        val xml = "<root><device><friendlyName>192.168.1.9 - Sonos One - RINCON_X</friendlyName><roomName>Kayden&apos;s room</roomName></device></root>"
        assertEquals("Kayden's room", DeviceNames.parseRoomName(xml))
    }

    @Test fun noRoomNameIsNull() {
        assertNull(DeviceNames.parseRoomName("<root><device><friendlyName>x</friendlyName></device></root>"))
        assertNull(DeviceNames.parseRoomName("<roomName> </roomName>"))
    }

    @Test fun castNameIsReadFromEurekaInfo() {
        assertEquals("Living Room", DeviceNames.parseEurekaName("""{"name":"Living Room"}"""))
        assertNull(DeviceNames.parseEurekaName("""{"name":""}"""))
        assertNull(DeviceNames.parseEurekaName("not json"))
    }
}
