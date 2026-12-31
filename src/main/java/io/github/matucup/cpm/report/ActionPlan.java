package io.github.matucup.cpm.report;

import io.github.matucup.cpm.dcma.Check;
import io.github.matucup.cpm.dcma.Check.Status;
import io.github.matucup.cpm.report.Report.Action;
import io.github.matucup.cpm.report.Report.Extra;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Menyusun urutan perbaikan. Urutannya penting: memperbaiki logika sebelum tanggal diperbarui, atau
 * menghitung CPLI saat critical path masih terputus, hanya menghasilkan angka yang harus diulang.
 */
final class ActionPlan {
  private final List<Check> checks;
  private final Report.Path path;
  private final List<Extra> extras;
  private final List<Action> actions = new ArrayList<>();

  ActionPlan(List<Check> checks, Report.Path path, List<Extra> extras) {
    this.checks = checks;
    this.path = path;
    this.extras = extras;
  }

  List<Action> build() {
    // 1: tanpa ini, tanggal selesai dan critical path tidak bisa dipercaya.
    if (path.hiddenDays() >= 1) {
      actions.add(new Action(1, "Lepaskan tanggal paksaan yang menutupi keterlambatan", path.insights().get(0),
          "Ganti hard constraint dengan constraint lunak dan ubah task manual menjadi Auto Scheduled. Untuk memantau "
              + "tanggal kontrak, isi Deadline.", "Critical path"));
    }
    fromCheck(1, 9, "Perbarui progres dan jadwalkan ulang sisa pekerjaan");
    if (!path.continuous() && !path.rows().isEmpty()) {
      actions.add(new Action(1, "Sambungkan critical path yang terputus", path.insights().get(path.hiddenDays() > 0 ? 1 : 0),
          "Hubungkan pangkal jalur ke pekerjaan yang sebenarnya menentukan tanggalnya, lalu hapus tanggal tetapnya.",
          "Critical path"));
    }
    fromCheck(1, 1, "Lengkapi predecessor dan successor");
    fromCheck(1, 5, "Lepas hard constraint");
    fromExtra(1, "manual", "Ubah task manual menjadi otomatis");
    fromExtra(1, "sequence", "Rapikan progres yang mendahului predecessor");
    // 2: distorsi pada float dan urutan kerja.
    fromCheck(2, 12, "Perbaiki titik berhentinya penundaan");
    fromCheck(2, 7, "Selesaikan akar float negatif");
    fromCheck(2, 2, "Hapus lead");
    fromExtra(2, "alap", "Ganti As Late As Possible");
    fromExtra(2, "dangling", "Ikat ujung task yang menggantung");
    fromExtra(2, "summarylogic", "Pindahkan link dari summary task");
    fromCheck(2, 13, "Mampatkan critical path");
    fromCheck(2, 14, "Kejar task yang seharusnya sudah selesai");
    // 3: mutu dan keterbacaan jadwal.
    fromCheck(3, 6, "Telusuri float berlebih");
    fromCheck(3, 3, "Ganti lag dengan task");
    fromCheck(3, 4, "Kurangi link selain FS");
    fromCheck(3, 8, "Pecah task yang terlalu panjang");
    fromCheck(3, 11, "Tinjau task yang meleset dari baseline");
    fromCheck(3, 10, "Lengkapi resource atau biaya");
    return actions.stream().sorted(Comparator.comparingInt(Action::priority)).toList();
  }

  private void fromCheck(int priority, int number, String title) {
    Check c = checks.get(number - 1);
    if (c.status() != Status.FAIL) return;
    String how = c.advice().isEmpty() ? "" : c.advice().get(0);
    if (c.toFix() != null && number != 14) {
      how = "Benahi sedikitnya " + c.toFix() + " temuan supaya lulus. " + how;
    }
    actions.add(new Action(priority, title, c.result(), how, "Metrik " + number));
  }

  private void fromExtra(int priority, String key, String title) {
    extras.stream().filter(e -> e.key().equals(key)).findFirst().ifPresent(e -> actions.add(
        new Action(priority, title, e.count() + " task. " + e.meaning(), e.fix(), "Pemeriksaan tambahan")));
  }
}
