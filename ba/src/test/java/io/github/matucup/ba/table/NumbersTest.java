package io.github.matucup.ba.table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class NumbersTest {
  @ParameterizedTest
  @CsvSource(delimiter = ';', value = {
      "1.234.567,89; 1234567.89; 2", "Rp. 123.456.789.012,-; 123456789012; 0", "Rp 6000,--; 6000; 0",
          "71,2345 %; 71.2345; 4",
      "45,6789%; 45.6789; 4", "0,2220; 0.2220; 4", "1.234; 1234; 0", "1,5; 1.5; 1", "(1.250,00); -1250.00; 2",
          "－12,3456%; -12.3456; 4",
      "−5; -5; 0", "-; 0; 0", "Rp -; 0; 0", "1 234 567,89; 1234567.89; 2", "2; 2; 0",
          "12,345,678,901.50; 12345678901.50; 2"})
  void readsIndonesianNumbers(String text, String value, int decimals) {
    Num n = Numbers.parse(text, NumberStyle.COMMA);
    assertEquals(new BigDecimal(value).stripTrailingZeros(), n.value().stripTrailingZeros());
    assertEquals(decimals, n.decimals());
  }

  @ParameterizedTest
  @CsvSource(delimiter = ';', value = {"12,345,678,901.50; 12345678901.50", "Rp. 0.00; 0", "12.345; 12.345",
      "1,234; 1234", "0.0000%; 0", "1240.55; 1240.55"})
  void readsEnglishNumbers(String text, String value) {
    assertEquals(0, new BigDecimal(value).compareTo(Numbers.parse(text, NumberStyle.DOT).value()));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "A.1", "38.6.B", "123.456.78", "12 set", "T.01, T.02", "28/02/2024", "#REF!",
      "1,2,3", "m3", "1.23.456"})
  void refusesWhatIsNotOneNumber(String text) {
    assertNull(Numbers.parse(text, NumberStyle.COMMA));
  }

  @Test void theRestOfTheTableDecidesTheStyle() {
    assertEquals(NumberStyle.DOT, Numbers.detect(List.of("1,234", "12.345678", "Rp. 12,345,678,901.50")));
    assertEquals(NumberStyle.COMMA, Numbers.detect(List.of("1.234", "45,6789", "1.875.000.000,00")));
    assertEquals(NumberStyle.COMMA, Numbers.detect(List.of("Uraian", "1", "2")),
        "tanpa petunjuk dianggap cara Indonesia");
  }

  @Test void writesWithTheSameStyleAsTheTable() {
    assertEquals("1.234.567,90", Numbers.format(new BigDecimal("1234567.895"), 2, NumberStyle.COMMA));
    assertEquals("-1,234.6", Numbers.format(-1234.56, 1, NumberStyle.DOT));
    assertEquals("999", Numbers.format(new BigDecimal("999"), 0, NumberStyle.COMMA));
  }

  @ParameterizedTest
  @CsvSource(delimiter = ';', value = {"Rp. 12.345.678,901.50; Rp. 12,345,678,901.50", "123.456.78; 123,456.78",
      "1.234.567.890.12; 1,234,567,890.12",
      "123,456,789.012; 123,456,789,012", "12.345678; 12.345678", "0.72; 0.72", "1.234; 1.234", "38.6.B; 38.6.B",
          "T.01, T.02; T.01, T.02", "12.345.67.8; 12.345.67.8"})
  void mendsSwappedSeparatorsWithoutTouchingDigits(String read, String mended) {
    assertEquals(mended, Numbers.mend(read, NumberStyle.DOT));
  }

  @Test void recognisesExcelErrors() {
    assertTrue(Numbers.isExcelError("#DIV/0!"));
    assertTrue(Numbers.isExcelError("# REF!"));
    assertFalse(Numbers.isExcelError("Panel #2"));
  }
}
