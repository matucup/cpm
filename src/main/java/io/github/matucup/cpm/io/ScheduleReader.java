package io.github.matucup.cpm.io;

import static io.github.matucup.cpm.model.Times.NONE;

import io.github.matucup.cpm.model.Constraint;
import io.github.matucup.cpm.model.LinkType;
import io.github.matucup.cpm.model.Schedule;
import io.github.matucup.cpm.model.Task;
import io.github.matucup.cpm.model.Times;
import io.github.matucup.cpm.model.WorkCalendar;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.mpxj.ConstraintType;
import org.mpxj.Duration;
import org.mpxj.LocalTimeRange;
import org.mpxj.MPXJException;
import org.mpxj.ProjectCalendar;
import org.mpxj.ProjectCalendarHours;
import org.mpxj.ProjectFile;
import org.mpxj.ProjectProperties;
import org.mpxj.Relation;
import org.mpxj.Resource;
import org.mpxj.ResourceAssignment;
import org.mpxj.ScheduleFrom;
import org.mpxj.TaskMode;
import org.mpxj.TimeUnit;
import org.mpxj.mpp.MPPReader;
import org.mpxj.mspdi.MSPDIReader;

/** Membaca file Microsoft Project (.mpp, .mpt, .xml MSPDI) menjadi {@link Schedule}. */
public final class ScheduleReader {
  private static final Pattern LOE_NAME =
      Pattern.compile("\\b(loe|level[ -]of[ -]effort|hammock)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern LOE_FIELD =
      Pattern.compile("\\s*(loe|level[ -]of[ -]effort)\\s*", Pattern.CASE_INSENSITIVE);

  static {
    // POI memakai log4j-api tanpa implementasi; pakai logger bawaan yang sunyi agar tidak mencetak galat.
    if (System.getProperty("log4j2.loggerContextFactory") == null) {
      System.setProperty("log4j2.loggerContextFactory",
          "org.apache.logging.log4j.simple.SimpleLoggerContextFactory");
      System.setProperty("org.apache.logging.log4j.simplelog.level", "FATAL");
    }
  }

  private final ProjectFile file;
  private final ProjectProperties props;
  private final Schedule schedule = new Schedule();
  private final Map<ProjectCalendar, WorkCalendar> calendars = new IdentityHashMap<>();
  private final Map<String, WorkCalendar> composites = new HashMap<>();
  private long horizonStart;
  private long horizonEnd;

  private ScheduleReader(ProjectFile file) {
    this.file = file;
    this.props = file.getProjectProperties();
  }

  public static Schedule read(Path path) throws ScheduleException, IOException {
    return read(Files.readAllBytes(path), path.getFileName().toString());
  }

  public static Schedule read(byte[] data, String fileName) throws ScheduleException {
    ProjectFile project;
    try {
      project = parse(data);
    } catch (MPXJException e) {
      throw translate(e);
    } catch (RuntimeException e) {
      throw new ScheduleException("File tidak dapat dibaca. Kemungkinan rusak atau berasal dari versi "
          + "Microsoft Project yang belum didukung. Coba buka di MS Project lalu simpan ulang.", e);
    }
    if (project == null) {
      throw new ScheduleException("File ini bukan jadwal Microsoft Project.");
    }
    return new ScheduleReader(project).convert(fileName);
  }

  /** Format ditentukan dari isi file, bukan dari ekstensinya. */
  private static ProjectFile parse(byte[] data) throws ScheduleException, MPXJException {
    if (data.length < 8) {
      throw new ScheduleException("File kosong atau tidak lengkap.");
    }
    if (startsWith(data, 0xD0, 0xCF, 0x11, 0xE0)) {
      return new MPPReader().read(new ByteArrayInputStream(data));
    }
    Charset charset = StandardCharsets.UTF_8;
    int skip = 0;
    if (startsWith(data, 0xEF, 0xBB, 0xBF)) {
      skip = 3;
    } else if (startsWith(data, 0xFF, 0xFE)) {
      charset = StandardCharsets.UTF_16LE;
      skip = 2;
    } else if (startsWith(data, 0xFE, 0xFF)) {
      charset = StandardCharsets.UTF_16BE;
      skip = 2;
    }
    String head = new String(data, skip, Math.min(data.length - skip, 4096), charset).stripLeading();
    if (!head.startsWith("<")) {
      throw new ScheduleException(
          "Format tidak dikenali. Gunakan file .mpp, .mpt, atau .xml hasil Save As dari Microsoft Project.");
    }
    if (!head.contains("schemas.microsoft.com/project")) {
      throw new ScheduleException("File XML ini bukan ekspor Microsoft Project (MSPDI).");
    }
    MSPDIReader reader = new MSPDIReader();
    reader.setCharset(charset);
    return reader.read(new ByteArrayInputStream(data, skip, data.length - skip));
  }

  private static boolean startsWith(byte[] data, int... magic) {
    for (int i = 0; i < magic.length; i++) {
      if ((data[i] & 0xFF) != magic[i]) return false;
    }
    return true;
  }

  private static ScheduleException translate(MPXJException e) {
    String m = String.valueOf(e.getMessage());
    if (m.contains("password")) {
      return new ScheduleException("File terkunci password. Buka di MS Project, hapus password lewat "
          + "Save As > Tools > General Options, lalu unggah ulang.", e);
    }
    if (m.startsWith(MPXJException.INVALID_FILE)) {
      return new ScheduleException("Versi file belum didukung. Buka di MS Project 2010 atau yang lebih baru, "
          + "lalu simpan ulang sebagai .mpp.", e);
    }
    return new ScheduleException("File tidak dapat dibaca: " + m, e);
  }

  private Schedule convert(String fileName) throws ScheduleException {
    schedule.fileName = fileName;
    schedule.title = firstNonBlank(props.getProjectTitle(), props.getName(), fileName);
    schedule.source = describeSource();
    schedule.statusDate = Times.of(props.getStatusDate());
    schedule.lastSaved = Times.of(props.getLastSaved());
    schedule.start = Times.of(props.getStartDate());
    schedule.fromFinish = props.getScheduleFrom() == ScheduleFrom.FINISH;
    schedule.honorConstraints = props.getHonorConstraints();
    schedule.splitInProgress = props.getSplitInProgressTasks();
    schedule.multipleCriticalPaths = props.getMultipleCriticalPaths();
    Integer minutesPerDay = props.getMinutesPerDay();
    schedule.daySeconds = 60L * (minutesPerDay == null || minutesPerDay <= 0 ? 480 : minutesPerDay);
    schedule.criticalSlackLimitDays = schedule.days(seconds(props.getCriticalSlackLimit()));

    findHorizon();
    schedule.calendar = calendar(file.getDefaultCalendar());

    Map<Integer, Task> byUid = new HashMap<>();
    for (org.mpxj.Task source : file.getTasks()) {
      if (source.getNull() || source.getUniqueID() == null) continue;
      Task t = convert(source);
      schedule.add(t);
      byUid.put(t.uid, t);
    }
    if (schedule.tasks.stream().allMatch(t -> t.summary)) {
      throw new ScheduleException("Jadwal tidak berisi task yang bisa dievaluasi.");
    }
    for (org.mpxj.Task source : file.getTasks()) {
      Task t = byUid.get(source.getUniqueID());
      if (t == null) continue;
      org.mpxj.Task parent = source.getParentTask();
      t.parent = parent == null ? null : byUid.get(parent.getUniqueID());
      if (t.parent != null) t.parent.children.add(t);
      for (Relation r : source.getPredecessors()) {
        Task pred = byUid.get(r.getPredecessorTask().getUniqueID());
        if (pred != null && pred != t) addLink(pred, t, r);
      }
    }

    schedule.finish = schedule.tasks.stream().filter(Task::inNetwork).mapToLong(t -> t.finish)
        .max().orElse(Times.of(props.getFinishDate()));
    if (schedule.start == NONE) {
      schedule.start = schedule.tasks.stream().filter(Task::inNetwork).mapToLong(t -> t.start)
          .min().orElse(NONE);
    }
    noteAlternativeBaselines();
    return schedule;
  }

  private Task convert(org.mpxj.Task source) {
    Task t = new Task();
    t.uid = source.getUniqueID();
    t.id = source.getID() == null ? t.uid : source.getID();
    t.wbs = firstNonBlank(source.getWBS(), source.getOutlineNumber(), "");
    t.name = firstNonBlank(source.getName(), "(tanpa nama)");
    t.level = source.getOutlineLevel() == null ? 0 : source.getOutlineLevel();
    // Subproyek yang disisipkan tanpa isi diperlakukan sebagai satu task bertanggal tetap.
    t.external = source.getExternalTask() || source.getExternalProject();
    t.summary = source.getSummary() && source.hasChildTasks();
    t.active = source.getActive();
    t.manual = source.getTaskMode() == TaskMode.MANUALLY_SCHEDULED;
    t.estimated = source.getEstimated();

    Duration duration = source.getDuration();
    t.elapsed = duration != null && duration.getUnits().isElapsed();
    t.duration = seconds(duration);
    t.actualDuration = seconds(source.getActualDuration());
    t.remainingDuration = seconds(source.getRemainingDuration());
    t.milestone = !t.summary && t.duration == 0;
    t.percentComplete = number(source.getPercentageComplete());

    t.start = Times.of(firstNonNull(source.getStart(), source.getScheduledStart()));
    t.finish = Times.of(firstNonNull(source.getFinish(), source.getScheduledFinish()));
    t.actualStart = Times.of(source.getActualStart());
    t.actualFinish = Times.of(source.getActualFinish());
    t.stop = Times.of(source.getStop());
    t.resume = Times.of(source.getResume());
    t.earlyStart = Times.of(source.getEarlyStart());

    t.constraint = constraint(source.getConstraintType());
    t.constraintDate = Times.of(source.getConstraintDate());
    if (t.constraintDate == NONE && t.constraint != Constraint.ALAP) t.constraint = Constraint.ASAP;
    t.deadline = Times.of(source.getDeadline());
    t.levelingDelay = levelingDelay(source.getLevelingDelay());

    t.baselineStart = Times.of(source.getBaselineStart());
    t.baselineFinish = Times.of(source.getBaselineFinish());
    Duration baselineDuration = source.getBaselineDuration();
    t.baselineDuration = baselineDuration == null || !Times.has(t.baselineFinish)
        ? NONE : workingSeconds(baselineDuration, t.baselineStart, t.baselineFinish);

    readAssignments(source, t);
    t.critical = source.getCritical();
    t.totalSlackDays = slackDays(source, t);
    Number fixedCost = source.getFixedCost();
    t.cost = Math.max(number(source.getCost()), number(fixedCost));
    t.workHours = seconds(source.getWork()) / 3600.0;
    t.loe = !t.summary && isLoe(source);
    return t;
  }

  private void readAssignments(org.mpxj.Task source, Task t) {
    Set<String> names = new LinkedHashSet<>();
    Set<ProjectCalendar> resourceCalendars = new LinkedHashSet<>();
    for (ResourceAssignment a : source.getResourceAssignments()) {
      Resource r = a.getResource();
      if (r == null) continue;
      names.add(firstNonBlank(r.getName(), "(resource tanpa nama)"));
      boolean timeBased = r.getType() == null || r.getType().isTimeBased();
      if (timeBased && number(a.getUnits()) > 0 && r.getCalendar() != null) {
        resourceCalendars.add(r.getCalendar());
      }
    }
    t.resources = List.copyOf(names);

    WorkCalendar own = source.getCalendar() == null ? null : calendar(source.getCalendar());
    t.lagCalendar = own != null ? own : schedule.calendar;
    if (t.elapsed) {
      t.calendar = WorkCalendar.ALWAYS;
      return;
    }
    if (resourceCalendars.isEmpty() || (own != null && source.getIgnoreResourceCalendar())) {
      t.calendar = own != null ? own : schedule.calendar;
      return;
    }
    Set<WorkCalendar> parts = new LinkedHashSet<>();
    for (ProjectCalendar c : resourceCalendars) {
      WorkCalendar resourceCalendar = calendar(c);
      parts.add(own == null ? resourceCalendar : composite("∩", List.of(own, resourceCalendar)));
    }
    WorkCalendar effective = composite("+", new ArrayList<>(parts));
    t.calendar = effective.hasWork() ? effective : own != null ? own : schedule.calendar;
  }

  private void addLink(Task pred, Task succ, Relation r) {
    Duration lag = r.getLag();
    LinkType type = switch (r.getType()) {
      case FINISH_START -> LinkType.FS;
      case START_START -> LinkType.SS;
      case FINISH_FINISH -> LinkType.FF;
      case START_FINISH -> LinkType.SF;
    };
    double amount = lag == null ? 0 : lag.getDuration();
    TimeUnit unit = lag == null ? TimeUnit.DAYS : lag.getUnits();
    boolean percent = unit == TimeUnit.PERCENT || unit == TimeUnit.ELAPSED_PERCENT;
    schedule.link(pred, succ, type, percent ? 0 : seconds(lag), unit.isElapsed(),
        percent && amount != 0 ? amount : Double.NaN);
  }

  private void findHorizon() {
    long min = Long.MAX_VALUE;
    long max = Long.MIN_VALUE;
    for (org.mpxj.Task t : file.getTasks()) {
      for (LocalDateTime d : new LocalDateTime[] {t.getStart(), t.getFinish(), t.getActualStart(),
          t.getActualFinish(), t.getBaselineStart(), t.getBaselineFinish(), t.getConstraintDate(),
          t.getDeadline()}) {
        if (d == null) continue;
        min = Math.min(min, d.toLocalDate().toEpochDay());
        max = Math.max(max, d.toLocalDate().toEpochDay());
      }
    }
    if (min > max) {
      min = max = LocalDate.now().toEpochDay();
    }
    horizonStart = min - 60;
    horizonEnd = max + 400;
  }

  private WorkCalendar calendar(ProjectCalendar source) {
    if (source == null) {
      return WorkCalendar.weekly("Standard", 5, LocalDate.ofEpochDay(horizonStart),
          LocalDate.ofEpochDay(horizonEnd));
    }
    return calendars.computeIfAbsent(source, c -> {
      String name = firstNonBlank(c.getName(), "Kalender " + c.getUniqueID());
      WorkCalendar w = new WorkCalendar(name, day -> hours(c, day), horizonStart, horizonEnd);
      // Kalender resource umumnya identik dengan kalender dasarnya; pakai objek yang sama.
      for (WorkCalendar known : calendars.values()) {
        if (known.sameHours(w)) return known;
      }
      return w;
    });
  }

  private static long[] hours(ProjectCalendar c, long day) {
    ProjectCalendarHours h = c.getHours(LocalDate.ofEpochDay(day));
    if (h == null) return new long[0];
    List<Long> out = new ArrayList<>();
    for (LocalTimeRange r : h) {
      if (r == null || r.getStart() == null || r.getEnd() == null) continue;
      long s = r.getStart().toSecondOfDay();
      long e = r.getEnd().equals(LocalTime.MIDNIGHT) ? Times.DAY : r.getEnd().toSecondOfDay();
      if (e > s) {
        out.add(s);
        out.add(e);
      }
    }
    return out.stream().mapToLong(Long::longValue).toArray();
  }

  private WorkCalendar composite(String op, List<WorkCalendar> parts) {
    List<WorkCalendar> distinct = new ArrayList<>(new LinkedHashSet<>(parts));
    if (distinct.size() == 1) return distinct.get(0);
    StringBuilder key = new StringBuilder(op);
    for (WorkCalendar c : distinct) key.append(' ').append(System.identityHashCode(c));
    return composites.computeIfAbsent(key.toString(), k -> "+".equals(op)
        ? WorkCalendar.union(distinct) : WorkCalendar.intersect(distinct.get(0), distinct.get(1)));
  }

  /** Durasi ke detik: detik kerja, atau detik kalender untuk satuan elapsed. */
  private long seconds(Duration d) {
    if (d == null) return 0;
    TimeUnit unit = d.getUnits();
    if (unit == TimeUnit.PERCENT || unit == TimeUnit.ELAPSED_PERCENT) return 0;
    TimeUnit minutes = unit.isElapsed() ? TimeUnit.ELAPSED_MINUTES : TimeUnit.MINUTES;
    return Math.round(d.convertUnits(minutes, props).getDuration() * 60.0);
  }

  private long workingSeconds(Duration d, long from, long to) {
    if (d.getUnits().isElapsed() && Times.has(from) && Times.has(to)) {
      return schedule.calendar.work(from, to);
    }
    return seconds(d);
  }

  /** Leveling delay selalu bersatuan elapsed di MS Project. */
  private long levelingDelay(Duration d) {
    if (d == null || d.getDuration() == 0) return 0;
    if (d.getUnits().isElapsed()) return seconds(d);
    return switch (d.getUnits()) {
      case MINUTES -> Math.round(d.getDuration() * 60);
      case HOURS -> Math.round(d.getDuration() * 3600);
      case DAYS -> Math.round(d.getDuration() * Times.DAY);
      case WEEKS -> Math.round(d.getDuration() * 7 * Times.DAY);
      case MONTHS -> Math.round(d.getDuration() * 30 * Times.DAY);
      default -> 0;
    };
  }

  /**
   * Total slack dalam hari kerja proyek. MS Project membagi jam slack dengan 8 jam meskipun kalender
   * task-nya 24 jam, sehingga 20 hari kerja bisa tampil sebagai 84 hari; kasus itu dihitung dari tanggal.
   */
  private Double slackDays(org.mpxj.Task source, Task t) {
    Duration slack = source.getTotalSlack();
    if (slack == null) return null;
    if (slack.getDuration() != 0 && t.calendar.typicalDaySeconds() != schedule.daySeconds) {
      Double byFinish = slackBetween(source.getEarlyFinish(), source.getLateFinish());
      Double byStart = t.isStarted() ? byFinish : slackBetween(source.getEarlyStart(), source.getLateStart());
      if (byFinish != null && byStart != null) return Math.min(byStart, byFinish);
    }
    return schedule.days(seconds(slack));
  }

  private Double slackBetween(LocalDateTime early, LocalDateTime late) {
    return early == null || late == null ? null
        : schedule.days(schedule.calendar.work(Times.of(early), Times.of(late)));
  }

  private static boolean isLoe(org.mpxj.Task t) {
    if (t.getName() != null && LOE_NAME.matcher(t.getName()).find()) return true;
    for (int i = 1; i <= 30; i++) {
      String text = t.getText(i);
      if (text != null && LOE_FIELD.matcher(text).matches()) return true;
    }
    return false;
  }

  private void noteAlternativeBaselines() {
    boolean main = schedule.tasks.stream().anyMatch(t -> !t.summary && Times.has(t.baselineFinish));
    if (main) return;
    for (int i = 1; i <= 10; i++) {
      final int n = i;
      if (file.getTasks().stream().anyMatch(t -> !t.getSummary() && t.getBaselineFinish(n) != null)) {
        schedule.notes.add("Baseline utama kosong, tetapi Baseline " + n + " terisi. Metrik DCMA memakai "
            + "baseline utama; salin Baseline " + n + " ke Baseline lewat Project > Set Baseline.");
        return;
      }
    }
  }

  private String describeSource() {
    String type = "MSPDI".equals(props.getFileType()) ? "XML Microsoft Project"
        : firstNonBlank(props.getFileType(), "Microsoft Project");
    String app = props.getFullApplicationName();
    return app == null || app.isBlank() ? type : type + " (" + app.replace("Microsoft.Project", "Microsoft Project")
        + ")";
  }

  private static Constraint constraint(ConstraintType type) {
    if (type == null) return Constraint.ASAP;
    return switch (type) {
      case AS_LATE_AS_POSSIBLE -> Constraint.ALAP;
      case MUST_START_ON, START_ON -> Constraint.MSO;
      case MUST_FINISH_ON, FINISH_ON -> Constraint.MFO;
      case START_NO_EARLIER_THAN -> Constraint.SNET;
      case START_NO_LATER_THAN -> Constraint.SNLT;
      case FINISH_NO_EARLIER_THAN -> Constraint.FNET;
      case FINISH_NO_LATER_THAN -> Constraint.FNLT;
      default -> Constraint.ASAP;
    };
  }

  private static double number(Number n) {
    return n == null ? 0 : n.doubleValue();
  }

  @SafeVarargs private static <T> T firstNonNull(T... values) {
    for (T v : values) {
      if (v != null) return v;
    }
    return null;
  }

  private static String firstNonBlank(String... values) {
    for (String v : values) {
      if (v != null && !v.isBlank()) return v.strip();
    }
    return "";
  }
}
