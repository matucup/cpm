package io.github.matucup.cpm.report;

import io.github.matucup.cpm.dcma.Check;
import io.github.matucup.cpm.dcma.Text;
import io.github.matucup.cpm.report.Report.Action;
import io.github.matucup.cpm.report.Report.Row;
import java.time.LocalDate;
import java.util.List;

/** Ringkasan Markdown untuk GitHub Actions dan catatan teks. */
public final class MarkdownReport {
  private static final int MAX_ROWS = 60;

  private MarkdownReport() {}

  public static String render(Report r) {
    StringBuilder s = new StringBuilder();
    Report.Project p = r.project();
    s.append("# Evaluasi DCMA 14: ").append(text(p.title())).append("\n\n");
    s.append("| | |\n|---|---|\n");
    fact(s, "File", p.file());
    fact(s, "Status date", date(p.statusDate()));
    fact(s, "Selesai di file", date(finish(r)));
    if (r.path().hiddenDays() > 0) fact(s, "Selesai menurut logika", date(r.path().logicFinish()));
    fact(s, "Baseline", date(r.path().baseline()));
    fact(s, "Progres", Text.num(p.percentComplete()) + "%");
    fact(s, "Hasil", passed(r) + " dari " + assessed(r) + " metrik lulus");
    for (String n : r.notes()) s.append("\n> ").append(text(n)).append('\n');

    s.append("\n## Critical path sebenarnya\n\n").append(text(r.path().headline())).append("\n\n");
    for (String i : r.path().insights()) s.append("- ").append(text(i)).append('\n');
    if (!r.path().rows().isEmpty()) {
      s.append("\n| ID | Task | Mulai | Selesai | Hari | Digerakkan oleh | Maks. percepatan | Kritis di MSP |\n")
          .append("|---:|---|---|---|---:|---|---:|---|\n");
      for (Row row : head(r.path().rows())) {
        s.append("| ").append(row.id()).append(" | ").append(text(row.task())).append(" | ").append(date(row.start()))
            .append(" | ").append(date(row.finish())).append(" | ").append(Text.num(row.days())).append(" | ")
            .append(text(row.drivenBy())).append(" | ").append(row.gain() == null ? "" : Text.num(row.gain()))
            .append(" | ").append(row.flagged() ? "ya" : "**tidak**").append(" |\n");
      }
      more(s, r.path().rows().size());
    }

    s.append("\n## 14 metrik DCMA\n\n| # | Metrik | Hasil | Batas | Status |\n|---:|---|---:|---|---|\n");
    for (Check c : r.checks()) {
      s.append("| ").append(c.number()).append(" | ").append(c.name()).append(" | ").append(c.value()).append(" | ")
          .append(c.threshold()).append(" | ").append(status(c.status())).append(" |\n");
    }

    if (!r.actions().isEmpty()) {
      s.append("\n## Rencana perbaikan\n");
      int priority = 0;
      for (Action a : r.actions()) {
        if (a.priority() != priority) {
          priority = a.priority();
          s.append("\n**Prioritas ").append(priority).append("**\n\n");
        }
        s.append("- **").append(text(a.title())).append("** (").append(a.ref()).append("). ").append(text(a.why()))
            .append(' ').append(text(a.how())).append('\n');
      }
    }

    s.append("\n## Temuan\n");
    for (Check c : r.checks()) {
      if (c.findings().isEmpty() || c.status() != Check.Status.FAIL) continue;
      s.append("\n<details><summary>").append(c.number()).append(". ").append(c.name()).append(": ")
          .append(html(c.result())).append("</summary>\n\n| ID | Task | Masalah | Saran |\n|---:|---|---|---|\n");
      for (Check.Finding f : head(c.findings())) {
        s.append("| ").append(f.id()).append(" | ").append(text(f.task())).append(" | ").append(text(f.issue()))
            .append(" | ").append(text(f.fix())).append(" |\n");
      }
      more(s, c.findings().size());
      s.append("\n</details>\n");
    }
    return s.toString();
  }

  static long passed(Report r) {
    return r.checks().stream().filter(c -> c.status() == Check.Status.PASS).count();
  }

  static long assessed(Report r) {
    return r.checks().stream().filter(c -> c.status() != Check.Status.NA).count();
  }

  static String finish(Report r) {
    return r.path().target() == null ? r.project().finish() : r.path().target().finish();
  }

  static String status(Check.Status s) {
    return switch (s) {
      case PASS -> "✅ Lulus";
      case FAIL -> "❌ Gagal";
      case NA -> "➖ Tidak dinilai";
    };
  }

  static String date(String iso) {
    return iso == null ? "-" : Text.date(io.github.matucup.cpm.model.Times.of(LocalDate.parse(iso)));
  }

  private static void fact(StringBuilder s, String label, String value) {
    s.append("| ").append(label).append(" | ").append(text(value)).append(" |\n");
  }

  private static <T> List<T> head(List<T> list) {
    return list.size() > MAX_ROWS ? list.subList(0, MAX_ROWS) : list;
  }

  private static void more(StringBuilder s, int size) {
    if (size > MAX_ROWS) s.append("\n_").append(size - MAX_ROWS).append(" baris lain ada di laporan HTML dan Excel._\n");
  }

  private static String html(String v) {
    return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }

  /** Nama task berasal dari pengguna: netralkan sintaks tabel, HTML, dan tautan Markdown. */
  private static String text(String v) {
    if (v == null) return "-";
    return html(v).replace("\\", "\\\\").replace("|", "\\|").replace("[", "\\[").replace("*", "\\*")
        .replace("_", "\\_").replace("`", "\\`").replaceAll("\\s+", " ");
  }
}
