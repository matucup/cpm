package io.github.matucup.cpm.report;

/** Versi aplikasi, diambil dari manifest JAR. */
public final class Version {
  public static final String VALUE = read();

  private Version() {}

  private static String read() {
    String v = Version.class.getPackage().getImplementationVersion();
    return v == null ? "dev" : v;
  }
}
