package app.flightnotifier

import org.junit.Assert.assertEquals
import org.junit.Test

class ReceivedAgoTest {
    private fun min(m: Double) = (m * 60_000).toLong()

    @Test
    fun `data age is shown in steps, not seconds`() {
        assertEquals("just now", receivedAgo(min(0.5)))
        assertEquals("1 min ago", receivedAgo(min(1.0)))
        assertEquals("1 min ago", receivedAgo(min(4.9)))
        assertEquals("5 min ago", receivedAgo(min(5.0)))
        assertEquals("10 min ago", receivedAgo(min(19.0)))
        assertEquals("20 min ago", receivedAgo(min(29.0)))
        assertEquals("30 min ago", receivedAgo(min(59.0)))
        assertEquals("1 hour ago", receivedAgo(min(60.0)))
        assertEquals("3 hours ago", receivedAgo(min(190.0)))
        assertEquals("just now", receivedAgo(-5_000))  // the phone's clock set back
    }
}
