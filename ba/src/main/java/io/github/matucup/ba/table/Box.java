package io.github.matucup.ba.table;

/** Kotak pada gambar halaman, dalam piksel; tepi kanan dan bawah tidak termasuk. */
public record Box(int x0, int y0, int x1, int y1) {
  public int width() {
    return x1 - x0;
  }

  public int height() {
    return y1 - y0;
  }

  public double cx() {
    return (x0 + x1) / 2.0;
  }

  public double cy() {
    return (y0 + y1) / 2.0;
  }

  public Box union(Box b) {
    return new Box(Math.min(x0, b.x0), Math.min(y0, b.y0), Math.max(x1, b.x1), Math.max(y1, b.y1));
  }

  public Box grow(int by) {
    return new Box(x0 - by, y0 - by, x1 + by, y1 + by);
  }

  /** Dipotong supaya tidak keluar dari gambar berukuran {@code w} x {@code h}. */
  public Box clamp(int w, int h) {
    int a = Math.max(0, Math.min(x0, w));
    int b = Math.max(0, Math.min(y0, h));
    return new Box(a, b, Math.max(a, Math.min(x1, w)), Math.max(b, Math.min(y1, h)));
  }

  public boolean contains(double x, double y) {
    return x >= x0 && x < x1 && y >= y0 && y < y1;
  }
}
