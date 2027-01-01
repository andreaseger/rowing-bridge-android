package io.a6.rowingbridge.ant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PagesTest {
    private val config = AntConfig(manufacturerId = 118, productId = 5, hwRevision = 2, swMain = 3, swSupplemental = 1)
    private val data =
        EquipmentData(
            state = EquipmentState.IN_USE,
            elapsedSec = 125.75,
            distanceM = 300.5,
            paceSec = 500 / 2.8,
            strokeRate = 24.0,
            strokes = 306,
            watts = 180.0,
            strokeLengthM = 1.25,
        )

    private fun page(
        number: Int,
        data: EquipmentData = this.data,
    ) = Pages.build(number, data, config, serial = 0x12345678)?.toList()

    @Test
    fun `builds the pages of the profile`() {
        assertEquals(listOf(16, 22, 247, 44, 0xf0, 0x0a, 0xff, 0x34), page(Pages.GENERAL))
        assertEquals(listOf(17, 0xff, 0xff, 125, 0xff, 0x7f, 0xff, 0x30), page(Pages.SETTINGS))
        assertEquals(listOf(22, 0xff, 0xff, 50, 24, 180, 0, 0x31), page(Pages.ROWER))
        assertEquals(listOf(54, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0), page(Pages.CAPABILITIES))
        assertEquals(listOf(80, 0xff, 0xff, 2, 118, 0, 5, 0), page(Pages.MANUFACTURER))
        assertEquals(listOf(81, 0xff, 1, 3, 0x78, 0x56, 0x34, 0x12), page(Pages.PRODUCT))
        assertNull(page(99))
    }

    @Test
    fun `marks missing values as invalid`() {
        assertEquals(listOf(16, 22, 0, 0, 0xff, 0xff, 0xff, 0x24), page(Pages.GENERAL, EquipmentData()))
        assertEquals(0xff, page(Pages.SETTINGS, EquipmentData())!![3])
    }

    @Test
    fun `announces its identity early and then twice per 132 messages`() {
        val pages = List(16 + 132) { Pages.scheduled(it) }
        assertEquals(List(8) { 16 } + List(4) { 80 } + List(4) { 81 }, pages.take(16))
        val cycle = pages.drop(16)
        assertEquals(2, cycle.count { it == Pages.MANUFACTURER })
        assertEquals(2, cycle.count { it == Pages.PRODUCT })
        assertEquals(setOf(16, 17, 22, 80, 81), cycle.toSet())
    }

    @Test
    fun `accepts network keys the way Garmin prints them`() {
        val key = "0123456789abcdef"
        assertEquals(key, AntConfig.parseNetworkKey("0123456789ABCDEF"))
        assertEquals(key, AntConfig.parseNetworkKey(" 0x01, 0x23, 0x45, 0x67, 0x89, 0xAB, 0xCD, 0xEF "))
        assertNull(AntConfig.parseNetworkKey("0123"))
        assertNull(AntConfig.parseNetworkKey("not a network key"))
    }

    @Test
    fun `finds the 64-bit ANT+ key among the others on Garmin's page`() {
        fun section(
            title: String,
            key: String,
        ) = """<h4 class="c0116"><strong>The $title key</strong> is shown below:</h4><ul><li>64-bit key systems: """ +
            """<span>$key</span></li><li>128-bit key systems:<!-- --> <span>$key, $key</span></li></ul>"""
        val intro = "<p>The ANT+ network key is to be used by devices on the ANT+ network.</p>"
        val other = section("ANT-FS", "0xFF, 0xFE, 0xFD, 0xFC, 0xFB, 0xFA, 0xF9, 0xF8")
        val wanted = section("ANT+ network", "0x01, 0x23, 0x45, 0x67, 0x89, 0xAB, 0xCD, 0xEF")

        assertEquals("0123456789abcdef", NetworkKeyPage.findKey(intro + other + wanted + other))
        assertNull(NetworkKeyPage.findKey(intro + other))
        assertNull(NetworkKeyPage.findKey(intro + section("ANT+ network", "0x01, 0x23") + other))
    }
}
