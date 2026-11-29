package ru.yourok.torrserve.ui.views

import java.util.GregorianCalendar
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HolidayTreeTest {
    @Test fun christmasWindowIncludesBothBoundaryDays() {
        assertFalse(isHolidayTreeSeason(GregorianCalendar(2026, 11, 19)))
        assertTrue(isHolidayTreeSeason(GregorianCalendar(2026, 11, 20)))
        assertTrue(isHolidayTreeSeason(GregorianCalendar(2026, 11, 31)))
        assertTrue(isHolidayTreeSeason(GregorianCalendar(2027, 0, 1)))
        assertTrue(isHolidayTreeSeason(GregorianCalendar(2027, 0, 15)))
        assertFalse(isHolidayTreeSeason(GregorianCalendar(2027, 0, 16)))
    }
}
