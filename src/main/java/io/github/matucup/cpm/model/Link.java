package io.github.matucup.cpm.model;

/** Hubungan predecessor ke successor beserta lag-nya. */
public final class Link {
  public final Task pred;
  public final Task succ;
  public final LinkType type;
  /** Lag dalam detik; negatif berarti lead. Diabaikan bila {@link #percent} terisi. */
  public final long lag;
  /** True bila lag dihitung 24 jam (satuan "ed"), bukan jam kerja. */
  public final boolean elapsed;
  /** Lag persentase dari durasi predecessor, atau NaN. */
  public final double percent;

  public Link(Task pred, Task succ, LinkType type, long lag, boolean elapsed, double percent) {
    this.pred = pred;
    this.succ = succ;
    this.type = type;
    this.lag = lag;
    this.elapsed = elapsed;
    this.percent = percent;
  }

  /** Lag efektif dalam detik. */
  public long lagSeconds() {
    if (Double.isNaN(percent)) return lag;
    long base = elapsed && Times.has(pred.start) && Times.has(pred.finish)
        ? pred.finish - pred.start : pred.duration;
    return Math.round(base * percent / 100.0);
  }

  public boolean isLead() {
    return Double.isNaN(percent) ? lag < 0 : percent < 0;
  }

  public boolean isLag() {
    return Double.isNaN(percent) ? lag > 0 : percent > 0;
  }

  /** Contoh: "FS", "FS+5d", "SS-2d", "FS+3ed", "FF+50%". */
  public String label(long daySeconds) {
    if (!isLead() && !isLag()) return type.name();
    if (!Double.isNaN(percent)) {
      return type + (percent > 0 ? "+" : "-") + trim(Math.abs(percent)) + (elapsed ? "e%" : "%");
    }
    double days = Math.abs(lag) / (double) (elapsed ? Times.DAY : daySeconds);
    return type + (lag > 0 ? "+" : "-") + trim(days) + (elapsed ? "ed" : "d");
  }

  private static String trim(double v) {
    String s = String.format(java.util.Locale.ROOT, "%.2f", v);
    return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
  }
}
