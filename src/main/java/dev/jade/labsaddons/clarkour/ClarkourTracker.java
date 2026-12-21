package dev.jade.labsaddons.clarkour;

import dev.jade.labsaddons.config.LabsAddonsConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongPredicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clarkour runs: how far along the course you are, and how that compares with your best run.
 *
 * <p>All of it comes from server text. "Starting a run!" fires on the start pad, and again
 * whenever a fall before the first checkpoint sends you back, so it always means a fresh
 * clock. Checkpoints come on the actionbar as {@code Checkpoint #n/N}. The last one is never
 * announced; the finish line in chat stands in for it. A run ends with exactly one of
 * "Finished in" or "You have set a top 5 time!", and both carry the server's time.
 *
 * <p>Chat doesn't name the course during a run. The start hologram does (its first line is
 * {@code #94: Apple Picking}), so that's read when the run starts, falling back to the last
 * course we knew of: the "Teleporting to course" line, or the previous run's. The same
 * hologram lists the course's top 5, which is where the time to beat comes from.
 *
 * <p>Two things are kept per course: the best finished run, and the fastest each section has
 * been done in any run. Most runs get abandoned, and those still hold good sections.
 *
 * <p>Minecraft-free: the clock, the world and the hologram lookup are handed in.
 */
public final class ClarkourTracker {
	private static final Pattern TELEPORT = Pattern.compile("^Clarkour » Teleporting to course #(\\d+) \\((.+)\\)$");
	private static final String START = "Clarkour » Starting a run!";
	/**
	 * The server drops trailing zeros on its boards ("00:38.4"), so the fraction is 1 to 3 digits.
	 * Nothing over an hour has been captured, so both 75:00.00 and 1:15:00.00 are taken.
	 */
	private static final String TIME = "(?:(\\d+):)?(\\d+):(\\d{2})(?:\\.(\\d{1,3}))?";
	private static final Pattern FINISHED = Pattern.compile("^Clarkour » Finished in " + TIME + "$");
	private static final Pattern TOP_FIVE = Pattern.compile(
			"^Clarkour » You have set a top 5 time! \\(" + TIME + ", #(\\d+)\\)$");
	private static final Pattern CHECKPOINT = Pattern.compile("^Checkpoint #(\\d+)/(\\d+)$");
	private static final String RETURNING = "Returning to checkpoint!";
	private static final Pattern HOLOGRAM = Pattern.compile("^#(\\d+): (.+)$");
	private static final Pattern RANKED = Pattern.compile("^#\\d+\\. (.+): " + TIME + "$");
	/** The server doesn't record times while it's on, so neither do we. */
	private static final Pattern PRACTICE = Pattern.compile("^Clarkour » Practice mode (enabled|disabled)\\b.*");

	/** How long a finished run stays up. */
	static final long FINISH_HOLD_MS = 10_000L;
	/**
	 * No checkpoint or fall in this long and the widget goes away. The run is kept: on a course
	 * that takes half an hour it may only be a break, and the next checkpoint brings it back.
	 */
	static final long STALE_MS = 5 * 60_000L;
	/** How often to look for a start hologram while no run is going. */
	private static final int PAD_CHECK_TICKS = 10;
	/** Checkpoints before a pace is worth showing, or half the course if that's sooner. */
	private static final int PACE_CHECKPOINTS = 5;

	/** {@code above} is every time on the course's top 5 that outranks yours, fastest first. */
	public record Course(int number, String name, List<Long> above) {
		public Course(int number, String name) {
			this(number, name, List.of());
		}
	}

	/** A finished run: the time at each checkpoint, then the final time, all from the start. */
	public record Best(int course, String name, List<Long> splitsMs) {
	}

	/** The fastest each section of a course has been done, in any run. 0 where one never has. */
	public record Sections(int course, List<Long> bestMs) {
	}

	/** The next place up the top 5, its time, and whether this run has lost its shot at it. */
	public record Target(int rank, long timeMs, boolean gone) {
	}

	/** Time against a section's best. {@code section} counts from 0, and the last one is the finish. */
	public record Loss(int section, long ms) {
	}

	/**
	 * What the widget draws. {@code total} is 0 until the course's checkpoint count is known,
	 * {@code deltaMs} is null with nothing to compare against, and {@code ghost} (where your
	 * best run was at this moment, as a fraction of the bar) is negative when there's none.
	 * {@code splits} are this run's times so far (the final one included once finished) and
	 * {@code pbSplits} the best's, or null with no best on a course with this many checkpoints.
	 *
	 * <p>{@code waiting} means no run yet, only standing at a start pad. {@code bestPossibleMs}
	 * is the finish you'd get by matching your best on every section left, null until each of
	 * them has been done once; after a finish it's the next run's. {@code paceMs} stands in for it
	 * until then: the finish at this run's average so far, null too early on to mean much.
	 * {@code pbGone} means this run
	 * has lost its shot at your best. {@code losses} is this run against
	 * your best sections, null where there was none. {@code focus} is the one worth a line: the
	 * section you just did, or the costliest once finished, or while waiting the one where your
	 * best run has the most left in it. {@code unsaved} means times aren't being kept.
	 */
	public record View(Course course, int checkpoint, int total, long elapsedMs, Long deltaMs,
			double ghost, boolean overPb, boolean finished, boolean newPb, int rank,
			List<Long> splits, List<Long> pbSplits, boolean waiting, Long bestPossibleMs, Long paceMs,
			boolean pbGone, Target target, List<Long> losses, Loss focus, boolean unsaved) {
	}

	/**
	 * One run. {@code best} is the PB it's racing, dropped if the course turns out to have a
	 * different checkpoint count. {@code clean} goes false if a checkpoint line was missed,
	 * since a run with a hole in it can't become anyone's splits. {@code sectionBests} is as of
	 * the start, so beating one still shows by how much.
	 */
	private record Run(Course course, String world, long startMs, List<Long> splits, int total, boolean clean,
			Best best, List<Long> sectionBests, long lastEventMs, boolean done, long finishedMs, int rank,
			boolean newPb) {

		Run checkpoint(int n, int courseTotal, long now) {
			List<Long> next = new ArrayList<>(splits);
			// A skipped checkpoint gets the same time as this one. The run can't count either way.
			while (next.size() < n) {
				next.add(now - startMs);
			}
			Best kept = best != null && best.splitsMs().size() == courseTotal ? best : null;
			return new Run(course, world, startMs, List.copyOf(next), courseTotal, clean && n == splits.size() + 1,
					kept, sectionBests.size() == courseTotal ? sectionBests : bestSections(course, courseTotal),
					now, false, 0L, 0, false);
		}

		Run touched(long now) {
			return new Run(course, world, startMs, splits, total, clean, best, sectionBests, now, false, 0L, 0, false);
		}

		Run finish(List<Long> withFinal, long now, int finishRank, boolean pb) {
			return new Run(course, world, startMs, List.copyOf(withFinal), total, clean, best, sectionBests, now,
					true, now, finishRank, pb);
		}
	}

	private static Supplier<Course> courseResolver = () -> null;
	private static Supplier<String> worldResolver = () -> null;
	private static Consumer<Long> splitListener = delta -> {
	};
	/**
	 * The course to assume when the hologram can't be read: the one just teleported to, or
	 * the one a fall restarted. Forgotten after a finish or when a run is dropped, since
	 * you're then free to walk to any other course's pad.
	 */
	private static Course lastCourse;
	private static boolean practice;
	private static Run run;
	/** The course whose start pad we're standing at between runs. */
	private static Course pad;
	private static int padCheck;

	private ClarkourTracker() {
	}

	/** The start hologram by the player, or null. Read when a run starts, and now and then between runs. */
	public static void setCourseResolver(Supplier<Course> resolver) {
		courseResolver = resolver;
	}

	/** The current world's key. A run ends when it changes, since nothing announces leaving one. */
	public static void setWorldResolver(Supplier<String> resolver) {
		worldResolver = resolver;
	}

	/** Told how far off your best each checkpoint and finish was, in ms. Silent with no best to race. */
	public static void setSplitListener(Consumer<Long> listener) {
		splitListener = listener;
	}

	public static void onChat(String text, long now) {
		String line = text.strip();
		Matcher teleport = TELEPORT.matcher(line);
		if (teleport.matches()) {
			lastCourse = new Course(Integer.parseInt(teleport.group(1)), teleport.group(2));
			// A teleport mid-run abandons it; stepping on the pad starts the next one.
			run = null;
			return;
		}
		Matcher toggled = PRACTICE.matcher(line);
		if (toggled.matches()) {
			practice = toggled.group(1).equals("enabled");
			if (!practice) {
				// Whatever was going had practice in it. The next "Starting a run!" is a real one.
				run = null;
			}
			return;
		}
		if (line.equals(START)) {
			start(now);
			return;
		}
		if (run == null || run.done()) {
			return;
		}
		Matcher finished = FINISHED.matcher(line);
		if (finished.matches()) {
			finish(timeMs(finished, 1), 0, now);
			return;
		}
		Matcher topFive = TOP_FIVE.matcher(line);
		if (topFive.matches()) {
			finish(timeMs(topFive, 1), Integer.parseInt(topFive.group(5)), now);
		}
	}

	public static void onActionbar(String text, long now) {
		if (run == null || run.done()) {
			return;
		}
		String line = text.strip();
		if (line.equals(RETURNING)) {
			run = run.touched(now);
			return;
		}
		Matcher m = CHECKPOINT.matcher(line);
		if (!m.matches()) {
			return;
		}
		int n = Integer.parseInt(m.group(1));
		int total = Integer.parseInt(m.group(2));
		// Resends, and the final checkpoint should a course ever announce it: the finish
		// line records that one, with the server's time.
		if (n <= run.splits().size() || n >= total) {
			return;
		}
		run = run.checkpoint(n, total, now);
		saveSection(run, n - 1);
		announceSplit(run);
	}

	/** Drops a run once its world is gone or its result has been shown. Called every client tick. */
	public static void tick(long now) {
		Run r = run;
		boolean left = r != null && !Objects.equals(worldResolver.get(), r.world());
		boolean hidden = r != null && expired(r, now);
		if (left || hidden) {
			lastCourse = null;
		}
		if (left || hidden && r.done()) {
			run = null;
		}
		if (run != null && !hidden) {
			pad = null;
		} else if (--padCheck <= 0) {
			padCheck = PAD_CHECK_TICKS;
			pad = courseResolver.get();
		}
	}

	private static void start(long now) {
		Course course = courseResolver.get();
		if (course == null) {
			course = lastCourse;
		}
		lastCourse = course;
		Best best = course == null ? null : bestFor(course.number());
		run = new Run(course, worldResolver.get(), now, List.of(), 0, true, best, bestSections(course, knownTotal(course)),
				now, false, 0L, 0, false);
	}

	private static void finish(long finalMs, int rank, long now) {
		Run r = run;
		List<Long> splits = new ArrayList<>(r.splits());
		splits.add(finalMs);
		boolean newPb = isNewBest(r, splits);
		run = r.finish(splits, now, rank, newPb);
		lastCourse = null;
		announceSplit(run);
		// Before the best is replaced: until it's written here, the old best may be the only
		// record of a section.
		if (splits.size() == r.total()) {
			saveSection(run, splits.size() - 1);
		}
		if (newPb) {
			save(new Best(r.course().number(), r.course().name(), run.splits()));
		}
	}

	/**
	 * Every checkpoint plus the finish, on a course we can name, outside practice, with
	 * splits that only go forward (a hitch can land the last checkpoint after the server's
	 * final time), and faster than what's saved. Anything less saves nothing.
	 *
	 * <p>A saved best with a different checkpoint count is never overwritten. That's more
	 * likely this run pinned on the wrong course than the course being rebuilt, and Clear
	 * covers a rebuild.
	 */
	private static boolean isNewBest(Run r, List<Long> splits) {
		if (!r.clean() || r.course() == null || practice || r.total() == 0 || splits.size() != r.total()
				|| !isSane(new Best(r.course().number(), r.course().name(), splits))) {
			return false;
		}
		// Read fresh rather than the copy the run started with: Clear may have been pressed since.
		Best stored = bestFor(r.course().number());
		return stored == null
				|| stored.splitsMs().size() == splits.size() && last(splits) < last(stored.splitsMs());
	}

	private static boolean expired(Run r, long now) {
		return r.done() ? now - r.finishedMs() > FINISH_HOLD_MS : now - r.lastEventMs() > STALE_MS;
	}

	private static void announceSplit(Run r) {
		if (r.best() != null) {
			int i = r.splits().size() - 1;
			List<Long> pb = r.best().splitsMs();
			splitListener.accept(r.splits().get(i) - (r.done() ? last(pb) : pb.get(i)));
		}
	}

	public static View view(long now) {
		Run r = run;
		if (r == null || expired(r, now)) {
			return pad == null ? null : padView(pad);
		}
		List<Long> pb = r.best() == null ? null : r.best().splitsMs();
		int total = r.total() > 0 ? r.total() : r.sectionBests().size();
		int cp = r.splits().size();
		long elapsed = r.done() ? last(r.splits()) : now - r.startMs();
		List<Long> losses = r.clean() ? losses(r.splits(), r.sectionBests()) : List.of();
		Long possible = r.done() ? bestPossible(bestSections(r.course(), total), 0, 0L, 0L)
				: bestPossible(r.sectionBests(), cp, cp == 0 ? 0 : last(r.splits()), elapsed);
		return new View(r.course(), cp, total, elapsed, delta(r, pb, cp, elapsed),
				r.done() || pb == null ? -1 : ghost(pb, elapsed),
				!r.done() && pb != null && elapsed > last(pb), r.done(), r.newPb(), r.rank(),
				r.splits(), pb == null ? null : List.copyOf(pb), false,
				possible, possible == null && !r.done() ? pace(r.splits(), total, elapsed) : null,
				pb != null && !r.done() && gone(r, last(pb), possible, elapsed),
				target(r.course(), pb, goal -> gone(r, goal, possible, elapsed)), losses,
				r.done() ? biggest(losses) : cp > 0 && losses.size() == cp && losses.get(cp - 1) != null
						? new Loss(cp - 1, losses.get(cp - 1)) : null,
				practice);
	}

	/** Between runs: what you're about to race. Null on a course there's nothing to say about yet. */
	private static View padView(Course course) {
		Best best = bestFor(course.number());
		List<Long> pb = best == null ? null : best.splitsMs();
		Target target = target(course, pb, goal -> false);
		List<Long> bests = bestSections(course, knownTotal(course));
		if (bests.isEmpty() && target == null) {
			return null;
		}
		return new View(course, 0, bests.size(), 0L, null, -1, false, false, false, 0, List.of(),
				pb == null ? null : List.copyOf(pb), true, bestPossible(bests, 0, 0L, 0L), null, false, target, List.of(),
				pb == null ? null : biggest(losses(pb, bests)), practice);
	}

	/** The slowest time above you that your best doesn't already beat. */
	private static Target target(Course course, List<Long> pb, LongPredicate gone) {
		if (course == null) {
			return null;
		}
		for (int i = course.above().size() - 1; i >= 0; i--) {
			if (pb == null || course.above().get(i) < last(pb)) {
				long time = course.above().get(i);
				return new Target(i + 1, time, gone.test(time));
			}
		}
		return null;
	}

	/**
	 * Whether a run can no longer beat {@code goal}. Best possible decides, but only for a goal
	 * your best sections add up to beating. One they don't would read as lost from the first
	 * step, and beating it takes a new best section anyway, so that waits for the clock.
	 */
	private static boolean gone(Run r, long goal, Long possible, long elapsed) {
		Long proven = bestPossible(r.sectionBests(), 0, 0L, 0L);
		return !r.done() && possible != null && proven != null && proven < goal ? possible >= goal : elapsed >= goal;
	}

	/**
	 * Your finish if every section from here matches your best on it. Holds still while you're
	 * inside the current section's best, then climbs with the clock.
	 */
	private static Long bestPossible(List<Long> bests, int cp, long lastSplit, long elapsed) {
		if (cp >= bests.size() || bests.subList(cp, bests.size()).contains(0L)) {
			return null;
		}
		long finish = Math.max(lastSplit + bests.get(cp), elapsed);
		for (long section : bests.subList(cp + 1, bests.size())) {
			finish += section;
		}
		return finish;
	}

	/** Your finish if the rest of the course goes at your average so far. Sections vary, so it's rough. */
	private static Long pace(List<Long> splits, int total, long elapsed) {
		int cp = splits.size();
		if (cp == 0 || cp < PACE_CHECKPOINTS && cp * 2 < total) {
			return null;
		}
		return bestPossible(Collections.nCopies(total, last(splits) / cp), cp, last(splits), elapsed);
	}

	/** Each section of {@code splits} against its best, with nulls where there's no best yet. */
	private static List<Long> losses(List<Long> splits, List<Long> bests) {
		List<Long> out = new ArrayList<>();
		for (int i = 0; i < splits.size(); i++) {
			out.add(i < bests.size() && bests.get(i) > 0 ? section(splits, i) - bests.get(i) : null);
		}
		return out;
	}

	private static Loss biggest(List<Long> losses) {
		Loss worst = null;
		for (int i = 0; i < losses.size(); i++) {
			Long ms = losses.get(i);
			if (ms != null && ms > (worst == null ? 0 : worst.ms())) {
				worst = new Loss(i, ms);
			}
		}
		return worst;
	}

	private static long section(List<Long> splits, int i) {
		return splits.get(i) - (i == 0 ? 0 : splits.get(i - 1));
	}

	/**
	 * Against the PB: at the finish, the final times. Mid-run, the last checkpoint's, frozen,
	 * until the clock passes the PB's time for the next one. From then you're late for it
	 * whatever happens, so the delta counts up live.
	 */
	private static Long delta(Run r, List<Long> pb, int cp, long elapsed) {
		if (pb == null) {
			return null;
		}
		if (r.done()) {
			return elapsed - last(pb);
		}
		if (cp < pb.size() && elapsed > pb.get(cp)) {
			return elapsed - pb.get(cp);
		}
		return cp > 0 ? r.splits().get(cp - 1) - pb.get(cp - 1) : null;
	}

	/** Where the PB was at {@code elapsed}, interpolated within its section, as a fraction of the course. */
	static double ghost(List<Long> pb, long elapsed) {
		long prev = 0;
		for (int j = 0; j < pb.size(); j++) {
			long next = pb.get(j);
			if (elapsed < next) {
				return (j + (double) (elapsed - prev) / (next - prev)) / pb.size();
			}
			prev = next;
		}
		return 1.0;
	}

	/**
	 * The course named by a start hologram's text, or null if it isn't one. Its top 5 is read
	 * down to {@code self}: whoever is below you isn't worth chasing.
	 */
	public static Course courseFromHologram(String text, String self) {
		// -1 keeps the empties: a blank spacer hologram would split to no lines at all.
		String[] lines = text.split("\n", -1);
		Matcher m = HOLOGRAM.matcher(lines[0]);
		if (!m.matches()) {
			return null;
		}
		List<Long> above = new ArrayList<>();
		for (String line : lines) {
			Matcher ranked = RANKED.matcher(line.strip());
			if (!ranked.matches()) {
				continue;
			}
			if (ranked.group(1).equalsIgnoreCase(self)) {
				break;
			}
			above.add(timeMs(ranked, 2));
		}
		return new Course(Integer.parseInt(m.group(1)), m.group(2), List.copyOf(above));
	}

	private static Best bestFor(int course) {
		return LabsAddonsConfig.get().clarkourBests.stream()
				.filter(b -> b.course() == course)
				.findFirst().orElse(null);
	}

	private static Sections sectionsFor(int course) {
		return LabsAddonsConfig.get().clarkourSections.stream()
				.filter(s -> s.course() == course)
				.findFirst().orElse(null);
	}

	/** How many sections a course has, going by what's saved for it, or 0. */
	private static int knownTotal(Course course) {
		if (course == null) {
			return 0;
		}
		Best best = bestFor(course.number());
		Sections sections = sectionsFor(course.number());
		return best != null ? best.splitsMs().size() : sections != null ? sections.bestMs().size() : 0;
	}

	/**
	 * The fastest each of {@code total} sections has been done, 0 where one never has. The best
	 * run counts too, for a best saved before sections were kept.
	 */
	private static List<Long> bestSections(Course course, int total) {
		List<Long> out = new ArrayList<>(Collections.nCopies(total, 0L));
		if (course == null) {
			return out;
		}
		Sections stored = sectionsFor(course.number());
		Best best = bestFor(course.number());
		for (int i = 0; i < total; i++) {
			long a = stored != null && stored.bestMs().size() == total ? stored.bestMs().get(i) : 0;
			long b = best != null && best.splitsMs().size() == total ? section(best.splitsMs(), i) : 0;
			out.set(i, a == 0 || b == 0 ? Math.max(a, b) : Math.min(a, b));
		}
		return out;
	}

	/**
	 * Keeps the section that just ended if it's the fastest yet, whatever becomes of the run.
	 * Held to the same rules as a best: a course we can name, outside practice, no missed
	 * checkpoints, and never over a course saved with a different number of them.
	 */
	// ponytail: timed off when the lines arrive, so a lag spike right at a checkpoint can save a
	// section slightly too fast. Clear is the way out; keep the runner-up too if it turns up in play.
	private static void saveSection(Run r, int i) {
		long ms = section(r.splits(), i);
		if (!r.clean() || r.course() == null || practice || ms <= 0) {
			return;
		}
		int course = r.course().number();
		int known = knownTotal(r.course());
		if (known != 0 && known != r.total()) {
			return;
		}
		List<Long> bests = bestSections(r.course(), r.total());
		if (bests.get(i) > 0 && bests.get(i) <= ms) {
			return;
		}
		bests.set(i, ms);
		LabsAddonsConfig config = LabsAddonsConfig.get();
		config.clarkourSections = replace(config.clarkourSections, Sections::course, new Sections(course, bests));
		config.save();
	}

	private static void save(Best best) {
		LabsAddonsConfig config = LabsAddonsConfig.get();
		config.clarkourBests = replace(config.clarkourBests, Best::course, best);
		config.save();
	}

	private static <T> List<T> replace(List<T> list, Function<T, Integer> course, T entry) {
		List<T> next = new ArrayList<>(list);
		next.removeIf(e -> course.apply(e).equals(course.apply(entry)));
		next.add(entry);
		return next;
	}

	/** Forgets every course's times. The editor's Clear button. */
	public static void clearBests() {
		LabsAddonsConfig config = LabsAddonsConfig.get();
		config.clarkourBests = new ArrayList<>();
		config.clarkourSections = new ArrayList<>();
		config.save();
	}

	public static boolean isSane(Sections sections) {
		return sections != null && sections.course() > 0 && sections.bestMs() != null && !sections.bestMs().isEmpty()
				&& sections.bestMs().stream().allMatch(ms -> ms != null && ms >= 0);
	}

	/**
	 * Whether a best can be drawn: a real course, and splits that never go backwards. Two can
	 * be equal (lines handled in the same millisecond); {@link #ghost} never divides across those.
	 */
	public static boolean isSane(Best best) {
		if (best == null || best.course() <= 0 || best.splitsMs() == null || best.splitsMs().isEmpty()) {
			return false;
		}
		long prev = 0;
		for (Long split : best.splitsMs()) {
			if (split == null || split < prev) {
				return false;
			}
			prev = split;
		}
		return true;
	}

	/** Everything here belongs to the connection. */
	public static void reset() {
		run = null;
		pad = null;
		padCheck = 0;
		lastCourse = null;
		practice = false;
	}

	private static long timeMs(Matcher m, int group) {
		long hours = m.group(group) == null ? 0 : Long.parseLong(m.group(group));
		String fraction = m.group(group + 3) == null ? "" : m.group(group + 3);
		long fractionMs = fraction.isEmpty() ? 0 : Long.parseLong((fraction + "00").substring(0, 3));
		return hours * 3_600_000L + Long.parseLong(m.group(group + 1)) * 60_000L
				+ Long.parseLong(m.group(group + 2)) * 1000L + fractionMs;
	}

	private static long last(List<Long> values) {
		return values.get(values.size() - 1);
	}
}
