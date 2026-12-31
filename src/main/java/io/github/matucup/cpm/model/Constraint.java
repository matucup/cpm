package io.github.matucup.cpm.model;

/** Constraint MS Project. "Hard" mengikuti daftar DCMA: MSO, MFO, SNLT, FNLT. */
public enum Constraint {
  ASAP("As Soon As Possible", false),
  ALAP("As Late As Possible", false),
  SNET("Start No Earlier Than", false),
  FNET("Finish No Earlier Than", false),
  MSO("Must Start On", true),
  MFO("Must Finish On", true),
  SNLT("Start No Later Than", true),
  FNLT("Finish No Later Than", true);

  public final String label;
  public final boolean hard;

  Constraint(String label, boolean hard) {
    this.label = label;
    this.hard = hard;
  }
}
