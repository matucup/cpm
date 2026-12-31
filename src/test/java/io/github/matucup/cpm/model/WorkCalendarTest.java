package io.github.matucup.cpm.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkCalendarTest {
  private static final long HOUR = 3600;
  private static final LocalDate MONDAY = LocalDate.of(2026, 1, 5);
  private final WorkCalendar five =
      WorkCalendar.weekly("5", 5, MONDAY, MONDAY.plusDays(60), LocalDate.of(2026, 1, 14));
  private final WorkCalendar seven = WorkCalendar.weekly("7", 7, MONDAY, MONDAY.plusDays(60));

  private static long at(int day, int hour) {
    return Times.of(LocalDateTime.of(2026, 1, day, hour, 0));
  }

  @Test void forwardStopsAtTheEndOfTheWorkingPeriod() {
    assertEquals(at(5, 17), five.add(at(5, 8), 8 * HOUR));
    assertEquals(at(5, 12), five.add(at(5, 8), 4 * HOUR));
    assertEquals(at(9, 17), five.add(at(5, 8), 40 * HOUR));
    assertEquals(at(12, 17), five.add(at(9, 17), 8 * HOUR));
  }

  @Test void backwardStopsAtTheStartOfTheWorkingPeriod() {
    assertEquals(at(5, 8), five.add(at(5, 17), -8 * HOUR));
    assertEquals(at(9, 8), five.add(at(12, 8), -8 * HOUR));
  }

  @Test void skipsWeekendsAndHolidays() {
    // Selasa 13 Januari ditambah dua hari: Rabu 14 libur.
    assertEquals(at(15, 17), five.add(at(13, 8), 16 * HOUR));
    assertEquals(0, five.work(at(9, 17), at(12, 8)));
    assertEquals(16 * HOUR, seven.work(at(9, 17), at(12, 8)));
  }

  @Test void workIsSigned() {
    assertEquals(8 * HOUR, five.work(at(5, 8), at(6, 8)));
    assertEquals(-8 * HOUR, five.work(at(6, 8), at(5, 8)));
  }

  @Test void snapsToWorkingTime() {
    assertEquals(at(12, 8), five.nextStart(at(10, 9)));
    assertEquals(at(12, 8), five.nextStart(at(9, 17)));
    assertEquals(at(9, 17), five.previousEnd(at(11, 0)));
    assertTrue(five.isWorkingInstant(at(9, 17)));
    assertFalse(five.isWorkingInstant(at(10, 9)));
  }

  @Test void extendsBeyondItsInitialRangeInBothDirections() {
    long later = five.add(at(5, 8), 600 * 8 * HOUR);
    assertEquals(600 * 8 * HOUR, five.work(at(5, 8), later));
    long earlier = five.add(at(5, 8), -600 * 8 * HOUR);
    assertEquals(600 * 8 * HOUR, five.work(earlier, at(5, 8)));
  }

  @Test void aCalendarWithoutWorkNeverLoops() {
    WorkCalendar none = new WorkCalendar("kosong", d -> new long[0], MONDAY.toEpochDay(), MONDAY.toEpochDay() + 30);
    assertFalse(none.hasWork());
    assertEquals(at(5, 9), none.add(at(5, 8), HOUR));
    assertEquals(at(5, 8), none.nextStart(at(5, 8)));
  }

  @Test void combinesCalendars() {
    WorkCalendar night = new WorkCalendar("malam", d -> new long[] {16 * HOUR, 20 * HOUR},
        MONDAY.toEpochDay(), MONDAY.toEpochDay() + 60);
    assertEquals(11 * HOUR, WorkCalendar.union(List.of(five, night)).work(at(5, 8), at(6, 8)));
    assertEquals(HOUR, WorkCalendar.intersect(five, night).work(at(5, 8), at(6, 8)));
  }

  @Test void roundTheClockHasTwentyFourHourDays() {
    assertEquals(24 * HOUR, WorkCalendar.ALWAYS.typicalDaySeconds());
    assertEquals(at(10, 9), WorkCalendar.ALWAYS.add(at(9, 9), 24 * HOUR));
  }
}
