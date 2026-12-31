package io.github.matucup.ba.table;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Membaca dan menulis angka. */
public final class Numbers {
  /** Galat Excel yang ikut tercetak. */
  private static final Pattern EXCEL_ERROR =
      Pattern.compile("#\\s*(DIV/0!?|REF!?|VALUE!?|N/?A|NAME\\?|NUM!?|NULL!?)", Pattern.CASE_INSENSITIVE);
  private static final Pattern CURRENCY = Pattern.compile("^(rp|idr|usd|us\\$|\\$|eur|€|jpy|¥)\\.?\\s*",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern DASH = Pattern.compile("[-\u2010-\u2015\u2212\uFF0D]+");
  private static final Pattern BODY = Pattern.compile("\\d+(?:[.,]\\d+)*");

  private Numbers() {}

  public static boolean isExcelError(String text) {
    return text != null && EXCEL_ERROR.matcher(text).find();
  }

  /** Angka yang tertulis di sel, atau null bila isinya bukan satu angka. Tanda strip dibaca sebagai nol. */
  public static Num parse(String text, NumberStyle style) {
    if (text == null) return null;
    String s = text.replace('\u00a0', ' ').strip();
    if (s.isEmpty() || isExcelError(s)) return null;
    if (DASH.matcher(s).matches()) return new Num(BigDecimal.ZERO, 0, false);
    boolean negative = false;
    if (s.startsWith("(") && s.endsWith(")") && s.length() > 2) {
      negative = true;
      s = s.substring(1, s.length() - 1).strip();
    }
    Matcher sign = Pattern.compile("^" + DASH.pattern()).matcher(s);
    if (sign.find()) {
      negative = true;
      s = s.substring(sign.end()).strip();
    }
    s = CURRENCY.matcher(s).replaceFirst("");
    sign = Pattern.compile("^" + DASH.pattern()).matcher(s);
    if (sign.find()) {
      // Format akuntansi: "Rp -" berarti nol, "Rp -500" berarti minus.
      s = s.substring(sign.end()).strip();
      if (s.isEmpty()) return new Num(BigDecimal.ZERO, 0, false);
      negative = true;
    }
    boolean percent = false;
    if (s.endsWith("%")) {
      percent = true;
      s = s.substring(0, s.length() - 1).strip();
    }
    // "123.456.789.012,-" dan "6000,--": penutup nominal rupiah.
    s = s.replaceFirst("[.,]\\s*[-\u2010-\u2015=]+$", "");
    s = joinGroups(s);
    if (!BODY.matcher(s).matches()) return null;
    BigDecimal v = plain(s, style);
    if (v == null) return null;
    return new Num(negative ? v.negate() : v, Math.max(0, v.scale()), percent);
  }

  /** Ada yang menulis pemisah ribuan sebagai spasi: "1 234 567,89". */
  private static String joinGroups(String s) {
    return s.matches("\\d{1,3}(?: \\d{3})+(?:[.,]\\d+)?") ? s.replace(" ", "") : s;
  }

  private static BigDecimal plain(String s, NumberStyle style) {
    int dots = count(s, '.');
    int commas = count(s, ',');
    if (dots == 0 && commas == 0) return new BigDecimal(s);
    if (dots > 0 && commas > 0) {
      char decimal = s.lastIndexOf('.') > s.lastIndexOf(',') ? '.' : ',';
      return split(s, decimal, decimal == '.' ? ',' : '.');
    }
    char only = dots > 0 ? '.' : ',';
    if (dots + commas > 1) return grouped(s, only) ? new BigDecimal(s.replace(String.valueOf(only), "")) : null;
    boolean thousands = only == style.group && grouped(s, only) && !s.startsWith("0");
    return thousands ? new BigDecimal(s.replace(String.valueOf(only), "")) : new BigDecimal(s.replace(only, '.'));
  }

  private static BigDecimal split(String s, char decimal, char group) {
    int i = s.lastIndexOf(decimal);
    String whole = s.substring(0, i);
    if (whole.indexOf(decimal) >= 0 || !grouped(whole, group)) return null;
    return new BigDecimal(whole.replace(String.valueOf(group), "") + "." + s.substring(i + 1));
  }

  /** Benar bila pemisahnya memang memisahkan tiap tiga angka. */
  private static boolean grouped(String s, char group) {
    String[] parts = s.split(Pattern.quote(String.valueOf(group)), -1);
    if (parts[0].isEmpty() || parts[0].length() > 3) return parts.length == 1;
    for (int i = 1; i < parts.length; i++) {
      if (parts[i].length() != 3) return false;
    }
    return true;
  }

  private static int count(String s, char c) {
    return (int) s.chars().filter(x -> x == c).count();
  }

  /**
   * Menebak cara penulisan angka dari seluruh isi tabel. "1.234" sendirian bisa berarti seribu lebih atau satu koma
   * dua; angka lain di tabel yang sama biasanya menjawabnya.
   */
  public static NumberStyle detect(Collection<String> texts) {
    int comma = 0;
    int dot = 0;
    for (String t : texts) {
      if (t == null) continue;
      Matcher m = BODY.matcher(CURRENCY.matcher(t.strip()).replaceFirst(""));
      if (!m.lookingAt()) continue;
      String s = m.group();
      int dots = count(s, '.');
      int commas = count(s, ',');
      if (dots > 0 && commas > 0) {
        if (s.lastIndexOf(',') > s.lastIndexOf('.')) comma += 3;
        else dot += 3;
      } else if (dots + commas > 1) {
        char only = dots > 0 ? '.' : ',';
        if (grouped(s, only)) {
          if (only == '.') comma += 3;
          else dot += 3;
        }
      } else if (dots + commas == 1) {
        char only = dots > 0 ? '.' : ',';
        boolean ambiguous = grouped(s, only) && !s.startsWith("0");
        if (!ambiguous) {
          if (only == ',') comma++;
          else dot++;
        }
      }
    }
    return dot > comma ? NumberStyle.DOT : NumberStyle.COMMA;
  }

  /**
   * Membetulkan koma dan titik yang tertukar pada hasil baca gambar. Pada huruf kecil keduanya nyaris tak terbedakan,
   * tetapi kelompok tiga angkanya sudah cukup untuk memastikan mana pemisah ribuan. Angkanya sendiri tidak pernah
   * diubah.
   *
   * @return teks yang sudah dibetulkan, atau teks semula bila susunannya tidak jelas
   */
  public static String mend(String text, NumberStyle style) {
    Matcher m = Pattern.compile("\\d{1,3}(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?(?!\\d)").matcher(text);
    if (!m.find()) return text;
    String body = m.group();
    boolean groups = body.length() - body.replaceAll("[.,]", "").length() > 1;
    if (!groups || m.start() > 0 && Character.isLetterOrDigit(text.charAt(m.start() - 1)) || m.end() < text.length()
        && ".,".indexOf(text.charAt(m.end())) >= 0
        && m.end() + 1 < text.length() && Character.isDigit(text.charAt(m.end() + 1))) return text;
    int tail = body.length() - Math.max(body.lastIndexOf('.'), body.lastIndexOf(',')) - 1;
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < body.length(); i++) {
      char c = body.charAt(i);
      if (Character.isDigit(c)) out.append(c);
      else out.append(tail < 3 && i == body.length() - tail - 1 ? style.decimal : style.group);
    }
    return text.substring(0, m.start()) + out + text.substring(m.end());
  }

  /** Menulis angka dengan cara penulisan yang sama seperti tabelnya. */
  public static String format(BigDecimal v, int decimals, NumberStyle style) {
    BigDecimal r = v.setScale(decimals, RoundingMode.HALF_UP);
    String s = r.abs().toPlainString();
    int point = s.indexOf('.');
    String whole = point < 0 ? s : s.substring(0, point);
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < whole.length(); i++) {
      if (i > 0 && (whole.length() - i) % 3 == 0) out.append(style.group);
      out.append(whole.charAt(i));
    }
    if (point >= 0) out.append(style.decimal).append(s, point + 1, s.length());
    return (r.signum() < 0 ? "-" : "") + out;
  }

  public static String format(double v, int decimals, NumberStyle style) {
    return format(BigDecimal.valueOf(v), decimals, style);
  }

  /** Teks tanpa spasi berlebih, untuk membandingkan dua hasil baca. */
  public static String squeeze(String s) {
    return s == null ? "" : s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
  }
}
