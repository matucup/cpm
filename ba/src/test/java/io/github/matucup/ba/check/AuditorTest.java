package io.github.matucup.ba.check;

import static io.github.matucup.ba.check.Tables.audit;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.matucup.ba.check.Finding.Kind;
import io.github.matucup.ba.table.Role;
import io.github.matucup.ba.table.Table;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuditorTest {
  private static final String CUT_OFF = "No;Uraian;Bobot (%);Progres (%) / Bulan Lalu;Progres (%) / Bulan Ini;Progres (%) / s.d Bulan Ini";

  private static Finding only(Audit a) {
    assertEquals(1, a.findings().size(), a.findings()::toString);
    return a.findings().get(0);
  }

  // ---------------------------------------------------------------- bentuk lampiran yang lazim

  @Test void cutOffWithWeightsRelativeToTheirSection() {
    Audit a = audit(CUT_OFF,
        "I;Material;40,0000;0;20,1234;20,1234",
        "II;Pekerjaan lapangan;60,0000;;;",
        "a;Sipil;58,3000;3,4567;0,2222;3,6789",
        "b;Elektromekanikal;41,2000;0;0;0",
        "c;Komisioning;0,5000;0;0;0",
        ";Total;100;3,4567;20,3456;23,8023");
    assertTrue(a.findings().isEmpty(), a.findings()::toString);
    assertTrue(a.checked() >= 9, "total, kumulatif, bobot relatif, dan jumlah bobot ikut teruji: " + a.checked());
  }

  @Test void remainingWork() {
    Audit a = audit("ITEM;URAIAN PEKERJAAN;SATUAN;VOLUME FINAL QUANTITY;VOLUME AKTUAL;PENYELESAIAN (%);VOLUME YANG HARUS DISELESAIKAN",
        "1;Jalan beton;m3;1240.50;868.35;70.0000%;372.15",
        "2;Pagar;m;480.00;132.50;27.6042%;374.50",
        "3;Kerikil;m3;905.20;814.68;90.0000%;90.52",
        "4;Pos jaga;m2;25.00;0.00;0.0000%;25.00");
    Finding f = only(a);
    assertEquals("374.50", f.written());
    assertEquals("347.50", f.expected());
    assertTrue(f.reason().contains("tertukar"), f.reason());
  }

  @Test void contributionWithoutWeights() {
    String head = "NO;URAIAN;PROGRESS AKHIR;PROGRESS PARSIAL PER SCOPE";
    String[] rows = {"1;Material;60.0000%;80.0000%", "2;Transport;4.5000%;90.0000%", "3;Erection;1.5000%;10.0000%",
        "4;Sipil;2.0000%;40.0000%", ";TOTAL;68.0000%;"};
    Audit a = audit(head, rows);
    assertTrue(a.findings().isEmpty(), a.findings()::toString);
    assertEquals(2, a.checked(), "jumlah progres, dan jumlah bobot yang tersirat");

    rows[2] = "3;Erection;1.5000%;12.0000%";
    Finding f = only(audit(head, rows));
    assertTrue(f.formula().contains("tersirat"), f.formula());
    rows[2] = "3;Erection;1.7000%;10.0000%";
    f = only(audit(head, rows));
    assertEquals("1.7000%", f.written(), "sel yang merusak kedua hubungan sekaligus");
    assertEquals("1.5000", f.expected());
  }

  @Test void theBasisOfAPercentageIsLearnedFromTheNumbers() {
    // Judulnya hanya "(%)"; angkanya menunjukkan persentase itu terhadap itemnya sendiri.
    Table t = Tables.of("NO;URAIAN;BOBOT (%);S/D BULAN LALU (%);BULAN INI (%);S/D BULAN INI (%);BOBOT PRESTASI (%)",
        "1;Pondasi;40,0000;50,00;10,00;60,00;24,0000", "2;Struktur;35,0000;20,00;20,00;40,00;14,0000",
        "3;Finishing;25,0000;0,00;4,00;4,00;1,0000",
        ";TOTAL;100,0000;;;;39,0000");
    Audit a = audit(t);
    assertTrue(a.findings().isEmpty(), a.findings()::toString);
    assertEquals(Role.Basis.ITEM, t.columns.get(5).role.basis());
    assertEquals(Role.Basis.CONTRACT, t.columns.get(6).role.basis());
  }

  /** Bobot kelompok 1.1 tidak dicetak, jadi "terhadap bagian" dihitung dari jumlah bobot isinya. */
  @Test void aSectionMayBeTheNearestGroup() {
    String head = "NO;URAIAN;VOLUME;BOBOT KONTRAK;S/D BULAN INI / VOLUME;S/D BULAN INI / TERHADAP BAGIAN;S/D BULAN INI / TERHADAP KONTRAK";
    String[] rows = {"1;GARDU;;80,0000;;51,2500;41,0000", "1.1;ELEKTROMEKANIKAL;;;;40,0000;20,0000",
        "1.1.1;Serandang;1;30,0000;0,5000;30,0000;15,0000", "1.1.2;Trafo;1;20,0000;0,2500;10,0000;5,0000",
        "1.2;SIPIL;;;;70,0000;21,0000", "1.2.1;Pondasi;1;20,0000;0,9000;60,0000;18,0000",
        "1.2.2;Gedung;1;10,0000;0,3000;10,0000;3,0000", "2;SALURAN;;20,0000;;40,0000;8,0000",
        "2.1;SIPIL;;;;40,0000;8,0000", "2.1.1;Pondasi tapak;1;12,0000;0,5000;30,0000;6,0000",
        "2.1.2;Jalan kerja;1;8,0000;0,2500;10,0000;2,0000", ";GRAND TOTAL;;100,0000;;;49,0000"};
    Audit a = audit(head, rows);
    // Jumlah persentase di baris 1 (110) memang bukan nilai yang benar, jadi itu satu-satunya yang boleh dikeluhkan.
    assertTrue(a.findings().isEmpty(), a.findings()::toString);

    rows[0] = "1;GARDU;;80,0000;;110,0000;41,0000";
    Finding f = only(audit(head, rows));
    assertEquals("51,2500", f.expected());
    assertTrue(f.reason().contains("dasar persentase"), f.reason());

    rows[0] = "1;GARDU;;80,0000;;51,2500;41,0000";
    rows[3] = "1.1.2;Trafo;1;20,0000;0,2500;12,0000;5,0000";
    f = only(audit(head, rows));
    assertEquals("10,0000", f.expected());
    assertTrue(f.arithmetic().contains("5,0000 ÷ (30,0000 + 20,0000) × 100"), f.arithmetic());
  }

  @Test void weightedAverageOnTheTotalRow() {
    String head = "NO;URAIAN;BOBOT (%);PROGRES (%)";
    String[] rows = {"1;Pondasi;40,00;60,00", "2;Struktur;35,00;40,00", "3;Finishing;25,00;4,00",
        ";TOTAL;100,00;39,00"};
    assertTrue(audit(head, rows).findings().isEmpty());
    rows[3] = ";TOTAL;100,00;34,67";
    Finding f = only(audit(head, rows));
    assertEquals("39,00", f.expected());
    assertTrue(f.reason().contains("rata-rata biasa"), f.reason());
  }

  @Test void subtotalsAndGrandTotal() {
    String head = "NO;URAIAN;JUMLAH HARGA (Rp)";
    Audit a = audit(head, "I;PERSIAPAN;", "1;Mobilisasi;1.000.000,00", "2;Direksi keet;2.500.000,00",
        ";SUB TOTAL I;3.500.000,00",
        "II;TANAH;", "1;Galian;4.000.000,00", "2;Urugan;1.250.000,00", ";SUB TOTAL II;5.250.000,00",
        ";JUMLAH;8.750.000,00", ";PPN 11%;962.500,00",
        ";TOTAL;9.712.500,00");
    assertTrue(a.findings().isEmpty(), a.findings()::toString);
    assertEquals(5, a.checked());
  }

  /** Pengguna boleh memeriksa sebagian halaman saja; totalnya tidak boleh dituduh salah karena itu. */
  @Test void aTotalWhoseRowsAreOnOtherPagesIsNotBlamed() {
    String[] rows = {"2.2;SIPIL;;;", "2.2.1;Pondasi;12,0000;3,0000;1,0000", "2.2.2;Jalan kerja;8,0000;2,0000;0,5000",
        ";GRAND TOTAL;100,0000;45,0000;6,0000"};
    String head = "NO;URAIAN;BOBOT KONTRAK (%);PROGRES S/D BULAN LALU (%);PROGRES BULAN INI (%)";
    Audit a = audit(head, rows);
    assertTrue(a.findings().isEmpty(), a.findings()::toString);
    assertTrue(a.notes().stream().anyMatch(n -> n.contains("dimulai dari nomor 2.2")), a.notes()::toString);

    // Tabel yang utuh tidak mendapat keringanan itu.
    rows[0] = "1;SIPIL;;;";
    rows[1] = "1.1;Pondasi;12,0000;3,0000;1,0000";
    rows[2] = "1.2;Jalan kerja;8,0000;2,0000;0,5000";
    assertFalse(audit(head, rows).findings().isEmpty());
    // Begitu juga bila hanya satu kolom yang meleset.
    String[] one = {"4;Pondasi;60,0000;3,0000;1,0000", "5;Jalan kerja;40,0000;2,0000;0,5000", ";TOTAL;100,0000;5,0000;1,9000"};
    assertEquals("1,5000", only(audit(head, one)).expected());
  }

  @Test void vatOnElevenTwelfthsSince2025() {
    String[] rows = {"1;Galian;4.000.000,00", "2;Urugan;8.000.000,00", ";JUMLAH;12.000.000,00", ";PPN 12%;1.320.000,00",
        ";TOTAL;13.320.000,00"};
    assertTrue(audit("NO;URAIAN;JUMLAH HARGA (Rp)", rows).findings().isEmpty());
    rows[3] = ";PPN 12%;1.200.000,00";
    assertFalse(audit("NO;URAIAN;JUMLAH HARGA (Rp)", rows).findings().isEmpty());
  }

  // ---------------------------------------------------------------- mencari sel yang salah

  @Test void oneWrongCellIsReportedOnceEvenIfItBreaksSeveralFormulas() {
    Audit a = audit(CUT_OFF, "1;Material;60,0000;20,0000;5,0000;25,0000", "2;Sipil;30,0000;10,0000;9,0000;16,0000",
        "3;Uji;10,0000;0,5000;0,5000;1,0000",
        ";Total;100,0000;30,5000;11,5000;42,0000");
    Finding f = only(a);
    assertEquals("9,0000", f.written());
    assertEquals("6,0000", f.expected());
    assertEquals(2, f.evidence(), "baris itu sendiri dan jumlah ke bawah");
  }

  @Test void aForgottenRowIsNamed() {
    Finding f = only(audit(CUT_OFF, "1;Material;60,0000;20,0000;5,0000;25,0000",
        "2;Sipil;30,0000;10,0000;6,0000;16,0000", "3;Uji;10,0000;0,5000;0,7000;1,2000",
        ";Total;100,0000;30,5000;11,0000;42,2000"));
    assertEquals("11,7000", f.expected());
    assertTrue(f.reason().contains("3 Uji") && f.reason().contains("tidak ikut dijumlahkan"), f.reason());
  }

  @Test void aFormulaPointingAtTheWrongVersionIsExplained() {
    String head = "NO;URAIAN;ATK 1 / BOBOT TERHADAP KONTRAK %;ATK 2 / BOBOT TERHADAP KONTRAK %;THIS MONTH (ATK 2) / KONTRAK %;THIS MONTH (ATK 2) / PROSENTASE BOBOT SUB BoQ";
    Audit a = audit(head, "1;Konduktor;30.000000;28.000000;1.400000;4.666667",
        "2;Isolator;20.000000;25.000000;2.500000;12.500000",
        "3;Pondasi;50.000000;47.000000;4.700000;9.400000");
    assertEquals(3, a.findings().size());
    for (Finding f : a.findings()) {
      assertTrue(f.reason().contains("ATK 1") && f.reason().contains("kolom yang salah"), f.reason());
      assertFalse(f.group().isEmpty(), "ditampilkan sebagai satu kelompok");
    }
    assertEquals("5.000000", a.findings().get(0).expected());
  }

  @Test void aWrongAmountIsReportedAtTheAmountEvenIfTheTotalFollowsIt() {
    Audit a = audit("NO;URAIAN;VOLUME;HARGA SATUAN;JUMLAH HARGA", "1;Galian;10,00;1.000,00;10.000,00",
        "2;Urugan;20,00;1.000,00;25.000,00", "3;Beton;5,00;2.000,00;10.000,00",
        ";TOTAL;;;45.000,00");
    Finding f = only(a);
    assertEquals("25.000,00", f.written());
    assertEquals("20.000,00", f.expected());
  }

  @Test void weightsThatDoNotAddUpAreNotBlamedOnAnArbitraryRow() {
    Finding f = only(audit("NO;URAIAN;BOBOT (%)", "1;Pondasi;40,00", "2;Struktur;35,00", "3;Finishing;24,00"));
    assertEquals("99,00", f.written());
    assertEquals("100", f.expected());
    assertFalse(f.place().contains("Pondasi") || f.place().contains("Finishing"), f.place());
  }

  // ---------------------------------------------------------------- pembulatan

  @Test void printedRoundingIsNotAnError() {
    // 1/3 dan 2/3 yang masing-masing dibulatkan berjumlah 100,01.
    Audit a = audit("NO;URAIAN;BOBOT (%)", "1;A;33,34", "2;B;33,34", "3;C;33,33", ";TOTAL;100,00");
    assertTrue(a.findings().isEmpty(), a.findings()::toString);
  }

  @Test void aDifferenceBeyondRoundingIsFoundEvenWhenTiny() {
    Audit a = audit(CUT_OFF, "1;Material;60,0000;20,0000;5,0000;25,0003", "2;Sipil;40,0000;10,0000;6,0000;16,0000",
        ";Total;100,0000;30,0000;11,0000;41,0003");
    assertEquals(2, a.findings().size());
    assertEquals("25,0000", a.findings().get(0).expected());
    assertFalse(a.findings().get(0).consequence());
    assertTrue(a.findings().get(1).consequence(), "total ikut salah karena baris pertama");
    assertTrue(a.findings().get(1).reason().contains("1 Material"), a.findings().get(1).reason());
  }

  @Test void longSumsDoNotHideMistakesBehindTheWorstCaseRounding() {
    String[] rows = new String[101];
    for (int i = 0; i < 100; i++) rows[i] = (i + 1) + ";Item;1,00";
    rows[100] = ";TOTAL;100,30";
    assertEquals(1, audit("NO;URAIAN;BOBOT (%)", rows).findings().stream().filter(f -> f.kind() == Kind.WRONG).count(),
        "batas terburuk 100 baris adalah 0,50 dan akan meloloskannya");
  }

  @Test void wholeVolumesMayHideDecimals() {
    Finding f = only(audit("NO;URAIAN;VOLUME;HARGA SATUAN;JUMLAH HARGA", "1;Galian;2;1.000.000,00;2.350.000,00",
        "2;Urugan;3;1.000.000,00;3.000.000,00"));
    assertEquals(Kind.ROUNDING, f.kind());
  }

  @Test void wholeNumbersAreExactWhenAdded() {
    Finding f = only(audit("NO;URAIAN;VOLUME S/D BULAN LALU;VOLUME BULAN INI;VOLUME S/D BULAN INI", "1;Tower;3;4;8",
        "2;Pondasi;5;1;6"));
    assertEquals("7", f.expected());
  }

  // ---------------------------------------------------------------- lain-lain

  @Test void moreThanTheContractIsFlagged() {
    Audit a = audit("NO;URAIAN;VOLUME KONTRAK;VOLUME S/D BULAN INI;PENYELESAIAN (%)", "1;Galian;100,00;110,00;110,00",
        "2;Urugan;50,00;25,00;50,00");
    assertTrue(a.findings().stream().allMatch(f -> f.kind() == Kind.LIMIT));
    assertEquals("100,00", a.findings().get(0).expected());
  }

  @Test void excelErrorsAreReported() {
    Audit a = audit(CUT_OFF, "1;Material;60,0000;20,0000;5,0000;#REF!", "2;Sipil;40,0000;10,0000;6,0000;16,0000");
    assertEquals(Kind.BROKEN, a.findings().get(0).kind());
  }

  @Test void columnsThatNeverFitAreLeftAloneWithANote() {
    // "Progres" di sini ternyata bukan volume dibagi volume kontrak; lebih baik diam daripada menuduh semua baris.
    Audit a = audit("NO;URAIAN;VOLUME KONTRAK;VOLUME TERPASANG;PENYELESAIAN (%)", "1;A;10,00;5,00;71,30",
        "2;B;20,00;5,00;12,90", "3;C;40,00;5,00;33,10", "4;D;50,00;5,00;64,20");
    assertTrue(a.findings().isEmpty(), a.findings()::toString);
    assertEquals(1, a.notes().size());
  }

  @Test void tablesWithoutAnyFormulaSaySo() {
    Audit a = audit("NO BOQ;NAMA PEKERJAAN;SATUAN;PROCUREMENT;INLAND TRANSPORT;ERECTION;NO TOWER",
        "1.4;Tower AA;Sets;2,00;2,00;2,00;T.27", "38.5;Galian;m3;;;123,45;T.30");
    assertEquals(0, a.checked());
    assertTrue(a.findings().isEmpty());
  }

  @Test void pinnedColumnsAreNotGuessedAgain() {
    Table t = Tables.of("NO;URAIAN;X;Y;Z", "1;A;3,00;4,00;7,00", "2;B;1,00;1,00;3,00");
    assertEquals(0, audit(t).checked());
    List<Role.Period> periods = List.of(Role.Period.PREVIOUS, Role.Period.CURRENT, Role.Period.CUMULATIVE);
    for (int i = 0; i < 3; i++) {
      t.columns.get(2 + i).pinned = true;
      t.columns.get(2 + i).role = Role.of(Role.Measure.VOLUME).with(periods.get(i));
    }
    Audit a = audit(t);
    assertEquals(2, a.checked());
    assertEquals("2,00", only(a).expected());
  }
}
