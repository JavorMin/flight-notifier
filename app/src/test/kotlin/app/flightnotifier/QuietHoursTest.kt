package app.flightnotifier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class QuietHoursTest {
    private val overnight = QuietHours(from = 23 * 60, until = 7 * 60)

    @Test
    fun `overnight Quiet hours that began this evening end tomorrow morning`() {
        assertEquals(at(6, 7, 0), overnight.endIfIn(at(5, 23, 30)))
    }

    @Test
    fun `overnight Quiet hours end at the set time on the night the clocks go back`() {
        assertEquals(at(25, 7, 0), overnight.endIfIn(at(24, 23, 30)))
    }

    @Test
    fun `overnight Quiet hours after midnight end this morning`() {
        assertEquals(at(6, 7, 0), overnight.endIfIn(at(6, 2, 0)))
    }

    @Test
    fun `outside overnight Quiet hours there is no end`() {
        assertNull(overnight.endIfIn(at(6, 7, 0)))
        assertNull(overnight.endIfIn(at(6, 22, 59)))
    }

    @Test
    fun `daytime Quiet hours end the same day, and not outside them`() {
        val lunch = QuietHours(from = 13 * 60, until = 14 * 60)
        assertEquals(at(6, 14, 0), lunch.endIfIn(at(6, 13, 0)))
        assertNull(lunch.endIfIn(at(6, 12, 59)))
        assertNull(lunch.endIfIn(at(6, 14, 0)))
    }

    @Test
    fun `Quiet hours that start and end at the same time are never quiet`() {
        assertNull(QuietHours(8 * 60, 8 * 60).endIfIn(at(6, 8, 0)))
    }

    /** October [day], 2026, at [hour]:[minute] in London, as a calendar, or as epoch ms when expected. */
    private fun at(day: Int, hour: Int, minute: Int): Calendar =
        Calendar.getInstance(TimeZone.getTimeZone("Europe/London")).apply {
            clear()
            set(2026, Calendar.OCTOBER, day, hour, minute)
        }

    private fun assertEquals(expected: Calendar, actual: Long?) = assertEquals(expected.timeInMillis, actual)
}
