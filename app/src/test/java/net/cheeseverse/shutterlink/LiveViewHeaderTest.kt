package net.cheeseverse.shutterlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveViewHeaderTest {
    /** Headers captured from a DC-FZ85's live view (bytes 4.. of the packet), with the focal length in mm they showed. */
    private val captured = listOf(
        "00 00 00 00 00 e8 e8 b7 00 40 27 00 21 ff ff ff ff ff ff ff ff ff ff ff ff ff 00 92 00 0a 00 0a 00 0f 48 ff 60 ff 01 01 01 00 b9 00 06 00 01 00 02 f9 01 00 02 f9 01 00 0b 00 01 00 fe 00 01 00 06 00 01 00 00 01 01 00 00 01 01 00 00 01 01 00 00 00 14 00 ff 01 2a 4d 09 00 00 01 00 01 00 00 00 2c 00 06 01 00 01 01 00 03 00 00 00 00 00 00 02 00 00 00 00 00 00 01 0f 00 00 1d 00 00 00 00 00 00 00 00 00 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 01 00 00 00 02 00" to 20,
        "00 00 00 00 00 e8 e8 b7 00 40 27 00 21 ff ff ff ff ff ff ff ff ff ff ff ff ff 00 92 00 0a 04 73 5e 0f 48 ff 60 ff 01 01 01 00 b9 00 06 00 01 00 05 1f 01 00 05 1f 01 00 0b 00 01 00 fe 00 01 00 03 00 01 00 00 01 01 00 00 01 01 00 00 01 01 00 00 09 05 00 ff 01 2a 4d 09 00 00 01 00 01 00 00 00 2c 00 06 01 00 01 01 00 03 00 00 00 00 00 00 02 00 00 00 00 00 00 01 0f 00 00 1d 00 00 00 00 00 00 00 00 00 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 01 00 00 00 02 00" to 2309,
        "00 00 00 00 00 e8 e8 b7 00 40 27 00 21 ff ff ff ff ff ff ff ff ff ff ff ff ff 00 92 00 0a 00 f1 1c 0f 48 ff 60 ff 01 01 01 00 b9 00 06 00 01 00 04 f9 01 00 04 f9 01 00 0b 00 01 00 fe 00 01 00 05 89 01 00 00 01 01 00 00 01 01 00 00 01 01 00 00 01 e4 00 ff 01 2a 4d 09 00 00 01 00 01 00 00 00 2c 00 06 01 00 01 01 00 03 00 00 00 00 00 00 02 00 00 00 00 00 00 01 0f 00 00 1d 00 00 00 00 00 00 00 00 00 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 01 00 00 00 02 00" to 484,
    )

    private fun packet(headerHex: String): Pair<ByteArray, Int> {
        val header = byteArrayOf(0, 0, 0, 0) + headerHex.split(' ').map { it.toInt(16).toByte() }.toByteArray()
        return header + byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) to header.size
    }

    @Test fun readsFocalLengthFromCapturedHeaders() {
        for ((hex, expected) in captured) {
            val (data, jpegStart) = packet(hex)
            assertEquals(expected, parseFocalMm(data, jpegStart))
        }
    }

    @Test fun rejectsShortHeaders() {
        assertNull(parseFocalMm(ByteArray(100), 50))
    }
}
