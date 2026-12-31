package io.github.matucup.cpm.dcma;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.matucup.cpm.model.Times;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class TextTest {
  @Test void numbersUseIndonesianSeparators() {
    assertEquals("12,5", Text.num(12.5));
    assertEquals("12", Text.num(12.04));
    assertEquals("1.234,6", Text.num(1234.56));
    assertEquals("-53", Text.num(-53));
    assertEquals("0", Text.num(-0.01));
    assertEquals("14,8%", Text.percent(4, 27));
    assertEquals("0%", Text.percent(0, 0));
  }

  @Test void aFailingIndexNeverLooksLikeAPass() {
    assertEquals("0,95", Text.index(0.95));
    assertEquals("0,94", Text.index(0.9479));
    assertEquals("1,25", Text.index(1.249));
  }

  @Test void percentagesNearALimitKeepTheirDecimals() {
    assertEquals("5%", Text.percent(5, 100));
    assertEquals("5,04%", Text.percent(504, 10000));
    assertEquals("0,03%", Text.percent(1, 3000));
    assertEquals("<0,01%", Text.percent(1, 100000));
    assertEquals("89,98%", Text.percent(8998, 10000));
  }

  @Test void datesUseIndonesianMonths() {
    assertEquals("17 Agu 2026", Times.id(Times.of(LocalDate.of(2026, 8, 17))));
    assertEquals("1 Mei 2026", Times.id(Times.of(LocalDate.of(2026, 5, 1))));
    assertEquals("-", Times.id(Times.NONE));
  }
}
