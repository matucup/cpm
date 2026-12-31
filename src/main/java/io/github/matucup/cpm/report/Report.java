package io.github.matucup.cpm.report;

import io.github.matucup.cpm.dcma.Check;
import java.util.List;

/** Seluruh hasil evaluasi dalam bentuk siap saji untuk web, Excel, Markdown, dan JSON. */
public record Report(String generatedAt, String version, Project project, List<Check> checks, Path path,
    List<Extra> extras, List<Action> actions, List<Target> targets, List<String> notes) {

  /**
   * @param statusSource "file", "override", "saved" (tanggal file terakhir disimpan), atau "today"
   */
  public record Project(String file, String title, String source, String start, String finish, String statusDate,
      String statusSource, double percentComplete, int open, int done,
      int inProgress, int milestones, int summaries, int loe, int inactive, int links, double hoursPerDay) {}

  public record Target(int uid, int id, String task, String finish) {}

  /**
   * @param continuous true bila rangkaian logikanya utuh dari pekerjaan berjalan atau awal proyek
   * @param baseline tanggal selesai target menurut baseline
   * @param varianceDays selisih target terhadap baseline dalam hari kerja; negatif berarti terlambat
   * @param logicFinish tanggal selesai target bila tanggal yang dipaksakan dilunakkan
   * @param logicVarianceDays selisih {@code logicFinish} terhadap baseline; negatif berarti terlambat
   * @param hiddenDays hari kerja keterlambatan yang tertutup tanggal paksaan
   * @param bridge bila jalur terputus: rangkaian logika terdekat di hulu titik putusnya
   * @param falseCritical ditandai kritis oleh MS Project tetapi tidak menggerakkan target
   * @param hidden menggerakkan target tetapi tidak ditandai kritis oleh MS Project
   */
  public record Path(Target target, String baseline, Double varianceDays, String logicFinish,
      Double logicVarianceDays, double hiddenDays,
      boolean continuous, String title, String headline, List<String> insights, List<Row> rows,
      List<Edge> links, List<Row> near, List<Row> bridge, int flagged, List<Mismatch> falseCritical,
      List<Mismatch> hidden, double nearCriticalDays, Accuracy accuracy) {}

  /**
   * Tanggalnya adalah tanggal menurut logika.
   *
   * @param fileStart tanggal mulai di file bila berbeda, atau null
   * @param forced penjelasan bila tanggal di file dipaksa lebih awal daripada logikanya, atau null
   * @param room hari kerja sebelum task menggeser target
   * @param drivenBy apa yang menentukan tanggal mulainya
   * @param gain batas percepatan target bila task ini dipersingkat, dalam hari kerja
   */
  public record Row(int id, int uid, String task, String group, String start, String finish, String fileStart,
      String fileFinish, String forced, double days,
      double percent, boolean milestone, boolean flagged, double room, String drivenBy, Double gain) {}

  /** Link penggerak antar task di critical path. */
  public record Edge(int from, int to, String label) {}

  public record Mismatch(int id, int uid, String task, String group, String reason) {}

  /** Seberapa sering mesin CPM menghasilkan tanggal mulai yang sama dengan MS Project. */
  public record Accuracy(int matched, int compared) {}

  /** Pemeriksaan di luar 14 metrik yang memengaruhi keandalan critical path. */
  public record Extra(String key, String title, int count, String meaning, String fix, List<Item> items) {}

  public record Item(int id, int uid, String task, String detail) {}

  /** Satu langkah rencana perbaikan; prioritas 1 paling mendesak. */
  public record Action(int priority, String title, String why, String how, String ref) {}
}
