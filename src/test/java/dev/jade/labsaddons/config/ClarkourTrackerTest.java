package dev.jade.labsaddons.config;

import dev.jade.labsaddons.clarkour.ClarkourTracker;
import dev.jade.labsaddons.clarkour.ClarkourTracker.Best;
import dev.jade.labsaddons.clarkour.ClarkourTracker.Course;
import dev.jade.labsaddons.clarkour.ClarkourTracker.View;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * In the config package for {@code useStore}. Strings and timings are from real captures of
 * course #94: a top 5 run, then a slow one that wasn't.
 */
class ClarkourTrackerTest {
	private static final long T0 = 1_000_000L;
	private static final Course APPLE_PICKING = new Course(94, "Apple Picking");
	private static final String PARKOUR = "minecraft:parkour";

	private static final String TELEPORT = "Clarkour » Teleporting to course #94 (Apple Picking)";
	private static final String START = "Clarkour » Starting a run!";
	private static final String FELL = "You fell!";
	private static final String RETURNING = "Returning to checkpoint!";
	private static final String EARNED =
			"Clarkour » You've earned 0.5 Event Points for completing this week's Clarkour course!";
	private static final String TOP_FIVE = "Clarkour » You have set a top 5 time! (00:49.45, #3)";
	private static final String FINISHED = "Clarkour » Finished in 04:10.64";
	private static final List<Long> TOP_FIVE_SPLITS = List.of(8697L, 18952L, 30153L, 38057L, 45747L, 49450L);

	@TempDir
	Path configDir;

	private final AtomicReference<Course> hologram = new AtomicReference<>(APPLE_PICKING);
	private final AtomicReference<String> world = new AtomicReference<>(PARKOUR);

	@BeforeEach
	void fresh() {
		LabsAddonsConfig.useStore(new ConfigStore(configDir));
		ClarkourTracker.reset();
		ClarkourTracker.setCourseResolver(hologram::get);
		ClarkourTracker.setWorldResolver(world::get);
		ClarkourTracker.setSplitListener(delta -> {
		});
	}

	private static void chat(String line, long at) {
		ClarkourTracker.onChat(line, T0 + at);
	}

	private static void bar(String line, long at) {
		ClarkourTracker.onActionbar(line, T0 + at);
	}

	private static String cp(int n) {
		return "Checkpoint #" + n + "/6";
	}

	private static View view(long at) {
		return ClarkourTracker.view(T0 + at);
	}

	private static List<Best> bests() {
		return LabsAddonsConfig.get().clarkourBests;
	}

	private static void storeBest(List<Long> splits) {
		LabsAddonsConfig.get().clarkourBests = new ArrayList<>(List.of(new Best(94, "Apple Picking", splits)));
	}

	/** Start at {@code start}, then each checkpoint at {@code start + cps[i]}. */
	private static void runTo(long start, long... cps) {
		chat(START, start);
		for (int i = 0; i < cps.length; i++) {
			bar(cp(i + 1), start + cps[i]);
		}
	}

	@Test
	void theTopFiveRunFromTheCaptureBecomesTheBest() {
		chat(START, 2824);
		bar(FELL, 8225);
		chat(START, 9325);
		bar(cp(1), 18022);
		bar(RETURNING, 20360);
		bar(cp(2), 28277);
		bar(cp(3), 39478);
		bar(cp(4), 47382);
		bar(cp(5), 55072);
		chat(EARNED, 58793);
		chat(TOP_FIVE, 58797);

		assertEquals(List.of(new Best(94, "Apple Picking", TOP_FIVE_SPLITS)), bests());
		View done = view(58800);
		assertTrue(done.finished());
		assertTrue(done.newPb());
		assertEquals(3, done.rank());
		assertEquals(49_450L, done.elapsedMs());
		assertEquals(6, done.checkpoint());
		assertEquals(6, done.total());
		assertNull(done.deltaMs(), "nothing to compare a first best against");
	}

	@Test
	void aSlowerRunLeavesTheBestAndShowsHowFarOff() {
		storeBest(TOP_FIVE_SPLITS);
		chat(TELEPORT, 0);
		runTo(2_000, 7_142, 155_450, 216_444, 237_543, 247_245);
		chat(FINISHED, 2_000 + 250_651);

		View done = view(2_000 + 250_700);
		assertEquals(250_640L, done.elapsedMs(), "the server's time, not ours");
		assertFalse(done.newPb());
		assertEquals(250_640L - 49_450L, done.deltaMs());
		assertEquals(TOP_FIVE_SPLITS, bests().get(0).splitsMs());
	}

	@Test
	void aFasterRunReplacesTheBest() {
		storeBest(TOP_FIVE_SPLITS);
		runTo(0, 8_000, 18_000, 29_000, 37_000, 44_000);
		chat("Clarkour » You have set a top 5 time! (00:48.10, #2)", 48_200);

		assertTrue(view(48_300).newPb());
		assertEquals(-1_350L, view(48_300).deltaMs());
		assertEquals(List.of(8_000L, 18_000L, 29_000L, 37_000L, 44_000L, 48_100L), bests().get(0).splitsMs());
	}

	@Test
	void serverTimesWithTrimmedZerosParse() {
		chat(START, 0);
		chat("Clarkour » Finished in 00:38.4", 38_500);
		assertEquals(38_400L, view(38_600).elapsedMs());

		chat(START, 50_000);
		chat("Clarkour » Finished in 01:02", 112_100);
		assertEquals(62_000L, view(112_200).elapsedMs());
	}

	@Test
	void aFallBeforeTheFirstCheckpointRestartsTheClockOnTheSameCourse() {
		chat(START, 0);
		bar(FELL, 5_400);
		// Off the pad by now: only the remembered course is left to go on.
		hologram.set(null);
		chat(START, 6_500);

		View view = view(7_500);
		assertEquals(1_000L, view.elapsedMs());
		assertEquals(APPLE_PICKING, view.course());
	}

	@Test
	void returningToACheckpointKeepsTheClockGoing() {
		runTo(0, 8_000);
		bar(RETURNING, 10_000);
		View view = view(12_000);
		assertEquals(1, view.checkpoint());
		assertEquals(12_000L, view.elapsedMs());
	}

	@Test
	void resentAndOutOfOrderCheckpointsAreIgnored() {
		runTo(0, 8_000, 18_000);
		bar(cp(2), 18_050);
		bar(cp(1), 19_000);
		assertEquals(2, view(20_000).checkpoint());
	}

	@Test
	void nothingHappensOutsideARun() {
		bar(cp(1), 1_000);
		chat(FINISHED, 2_000);
		assertNull(view(2_000));
		assertTrue(bests().isEmpty());
	}

	@Test
	void aMissedCheckpointLineMeansTheRunCantBeSaved() {
		runTo(0, 8_000);
		bar(cp(3), 30_000);
		bar(cp(4), 38_000);
		bar(cp(5), 45_000);
		chat(FINISHED.replace("04:10.64", "00:49.00"), 49_100);

		assertEquals(6, view(49_200).checkpoint());
		assertFalse(view(49_200).newPb());
		assertTrue(bests().isEmpty());
	}

	@Test
	void aRunOnACourseWeCantNameIsShownButNotSaved() {
		hologram.set(null);
		runTo(0, 8_000, 18_000, 29_000, 37_000, 44_000);
		chat(TOP_FIVE, 49_500);

		assertNull(view(49_600).course());
		assertTrue(bests().isEmpty());
	}

	@Test
	void theHologramWinsOverTheLastTeleport() {
		chat("Clarkour » Teleporting to course #93 (Pumpkins Galore!)", 0);
		chat(START, 2_000);
		assertEquals(APPLE_PICKING, view(2_100).course());
	}

	@Test
	void theTeleportLineCoversAMissingHologram() {
		hologram.set(null);
		chat(TELEPORT, 0);
		chat(START, 2_000);
		assertEquals(APPLE_PICKING, view(2_100).course());
	}

	@Test
	void teleportingMidRunAbandonsIt() {
		runTo(0, 8_000);
		chat(TELEPORT, 9_000);
		assertNull(view(9_100));
	}

	@Test
	void leavingTheWorldEndsTheRun() {
		runTo(0, 8_000);
		world.set("minecraft:overworld");
		hologram.set(null);
		ClarkourTracker.tick(T0 + 9_000);
		assertNull(view(9_000));
	}

	@Test
	void theDeltaFreezesAtACheckpointAndGoesLiveOncePastTheNextSplit() {
		storeBest(List.of(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L));
		runTo(0, 9_000);

		assertEquals(-1_000L, view(15_000).deltaMs());
		assertEquals(1_000L, view(21_000).deltaMs(), "late for checkpoint 2 now, whatever happens");
		assertFalse(view(21_000).overPb());
		assertTrue(view(60_001).overPb());
	}

	@Test
	void noDeltaBeforeTheFirstCheckpointUnlessAlreadyLate() {
		storeBest(List.of(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L));
		chat(START, 0);
		assertNull(view(5_000).deltaMs());
		assertEquals(6, view(5_000).total(), "the bar is drawn from the best before CP1 says so");
		assertEquals(500L, view(10_500).deltaMs());
	}

	@Test
	void theViewCarriesBothRunsSplitsForTheSplitsLayout() {
		storeBest(TOP_FIVE_SPLITS);
		runTo(0, 8_000, 18_000);
		View view = view(20_000);
		assertEquals(List.of(8_000L, 18_000L), view.splits());
		assertEquals(TOP_FIVE_SPLITS, view.pbSplits());

		chat(START, 30_000);
		bar("Checkpoint #1/8", 31_000);
		assertNull(view(32_000).pbSplits(), "a best for a different course length isn't one to race");
	}

	@Test
	void theGhostIsWhereTheBestWasAtThisPointInTheClock() {
		storeBest(List.of(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L));
		chat(START, 0);
		assertEquals(0.25, view(15_000).ghost(), 1e-9);
		assertEquals(1.0 / 6, view(10_000).ghost(), 1e-9);
		assertEquals(1.0, view(70_000).ghost(), 1e-9);
	}

	@Test
	void aDifferentCheckpointCountDropsTheBest() {
		storeBest(TOP_FIVE_SPLITS);
		chat(START, 0);
		bar("Checkpoint #1/8", 8_000);

		View view = view(9_000);
		assertEquals(8, view.total());
		assertNull(view.deltaMs());
		assertTrue(view.ghost() < 0);
	}

	@Test
	void aFinishedRunStaysUpForTenSeconds() {
		runTo(0, 8_000, 18_000, 29_000, 37_000, 44_000);
		chat(TOP_FIVE, 49_500);
		assertNotNull(view(59_500));
		assertNull(view(59_501));
	}

	@Test
	void anAbandonedRunGoesAwayAfterFiveMinutes() {
		runTo(0, 8_000);
		assertNotNull(view(8_000 + 5 * 60_000));
		assertNull(view(8_001 + 5 * 60_000));
	}

	@Test
	void aLongBreakMidRunDoesNotLoseIt() {
		runTo(0, 8_000);
		long back = 8_000 + 20 * 60_000;
		ClarkourTracker.tick(T0 + back - 1_000);
		bar(cp(2), back);

		View view = view(back + 1_000);
		assertEquals(2, view.checkpoint());
		assertEquals(back + 1_000, view.elapsedMs(), "the server's clock never stopped either");
	}

	@Test
	void runsOverAnHourParseEitherWay() {
		chat(START, 0);
		chat("Clarkour » Finished in 75:03.5", 100);
		assertEquals(4_503_500L, view(200).elapsedMs());

		chat(START, 1_000);
		chat("Clarkour » You have set a top 5 time! (1:15:03.5, #4)", 1_100);
		assertEquals(4_503_500L, view(1_200).elapsedMs());
		assertEquals(4, view(1_200).rank());
	}

	@Test
	void startHologramsNameTheirCourse() {
		assertEquals(new Course(94, "Apple Picking", List.of(38_400L)), ClarkourTracker.courseFromHologram(
				"#94: Apple Picking\n#1. someone: 00:38.4\nToggle checkpoints: /clarkour checkpoints", "me"));
		assertEquals(new Course(95, "LW XVIII Winner!"),
				ClarkourTracker.courseFromHologram("#95: LW XVIII Winner!", "me"));
		assertNull(ClarkourTracker.courseFromHologram("\n", "me"), "a blank spacer");
		// The hall's course signs and leaderboards aren't start holograms.
		assertNull(ClarkourTracker.courseFromHologram("Course #2\nEnd of the Rainbow\nDifficulty: Easy", "me"));
		assertNull(ClarkourTracker.courseFromHologram("Top Times:\n #1. someone (00:37.54)", "me"));
	}

	@Test
	void bestsSurviveARestartAndBadOnesAreDropped() {
		Best sameMillisecond = new Best(92, "Infected", List.of(5_000L, 5_000L, 9_000L));
		LabsAddonsConfig.get().clarkourBests = new ArrayList<>(List.of(
				new Best(94, "Apple Picking", TOP_FIVE_SPLITS),
				new Best(93, "Pumpkins Galore!", List.of(10_000L, 9_000L)),
				new Best(0, "Nowhere", List.of(1_000L)),
				sameMillisecond));
		LabsAddonsConfig.get().saveNow();

		LabsAddonsConfig.useStore(new ConfigStore(configDir));
		assertEquals(List.of(new Best(94, "Apple Picking", TOP_FIVE_SPLITS), sameMillisecond), bests());
	}

	@Test
	void equalSplitsNeverDivideByZeroInTheGhost() {
		storeBest(List.of(5_000L, 5_000L, 5_000L, 9_000L));
		chat(START, 0);
		assertEquals(0.125, view(2_500).ghost(), 1e-9);
		assertEquals(0.875, view(7_000).ghost(), 1e-9);
	}

	@Test
	void afterAFinishTheNextRunMustNameItsOwnCourse() {
		runTo(0, 8_000, 18_000, 29_000, 37_000, 44_000);
		chat(TOP_FIVE, 49_500);
		// Walked to another course's pad and its hologram didn't resolve: guessing #94 would
		// put this run's time on the wrong course.
		hologram.set(null);
		runTo(70_000, 5_000, 10_000, 15_000, 20_000, 25_000);
		chat("Clarkour » Finished in 00:30.00", 100_100);

		assertNull(view(100_200).course());
		assertEquals(TOP_FIVE_SPLITS.size(), bests().get(0).splitsMs().size());
		assertEquals(49_450L, bests().get(0).splitsMs().get(5));
	}

	@Test
	void leavingTheWorldForgetsTheCourseToo() {
		chat(TELEPORT, 0);
		runTo(1_000, 8_000);
		world.set("minecraft:overworld");
		ClarkourTracker.tick(T0 + 10_000);
		world.set(PARKOUR);
		hologram.set(null);
		chat(START, 20_000);
		assertNull(view(20_100).course());
	}

	@Test
	void aBestWithADifferentCheckpointCountIsNeverOverwritten() {
		storeBest(TOP_FIVE_SPLITS);
		chat(START, 0);
		for (int n = 1; n < 8; n++) {
			bar("Checkpoint #" + n + "/8", n * 1_000L);
		}
		chat("Clarkour » Finished in 00:09.00", 9_100);

		assertFalse(view(9_200).newPb());
		assertEquals(TOP_FIVE_SPLITS, bests().get(0).splitsMs());
	}

	@Test
	void clearingMidRunLetsThatRunBecomeTheBest() {
		storeBest(TOP_FIVE_SPLITS);
		runTo(0, 9_000, 19_000, 31_000, 39_000, 47_000);
		ClarkourTracker.clearBests();
		chat("Clarkour » Finished in 00:55.00", 55_100);

		assertTrue(view(55_200).newPb());
		assertEquals(55_000L, bests().get(0).splitsMs().get(5));
	}

	@Test
	void splitsThatEndPastTheServersTimeAreNotSaved() {
		// A hitch held back the last checkpoint line until after the finish time.
		runTo(0, 8_000, 18_000, 29_000, 37_000, 50_000);
		chat(TOP_FIVE, 50_010);
		assertFalse(view(50_100).newPb());
		assertTrue(bests().isEmpty());
	}

	private static final String PRACTICE_ON = "Clarkour » Practice mode enabled. Run times will not be recorded. "
			+ "Use /clarkour save to save your location.";
	private static final String PRACTICE_OFF = "Clarkour » Practice mode disabled. Run times will now be recorded.";

	@Test
	void practiceRunsAreShownButNotSaved() {
		chat(PRACTICE_ON, 0);
		runTo(1_000, 8_000, 18_000, 29_000, 37_000, 44_000);
		chat(TOP_FIVE, 50_000);

		assertTrue(bests().isEmpty());
		assertTrue(view(50_100).unsaved());
	}

	@Test
	void savingResumesAsSoonAsPracticeIsTurnedOff() {
		chat(PRACTICE_ON, 0);
		chat(PRACTICE_OFF, 1_000);
		runTo(2_000, 8_000, 18_000, 29_000, 37_000, 44_000);
		assertFalse(view(47_000).unsaved());
		chat(TOP_FIVE, 51_500);
		assertEquals(1, bests().size());
	}

	@Test
	void aRunWithPracticeInItIsNeverSaved() {
		runTo(0, 8_000);
		chat(PRACTICE_ON, 9_000);
		bar(cp(2), 10_000);
		chat(PRACTICE_OFF, 11_000);
		assertNull(view(11_100));

		bar(cp(3), 12_000);
		chat(TOP_FIVE, 13_000);
		assertTrue(bests().isEmpty());
		assertEquals(List.of(8_000L, 0L, 0L, 0L, 0L, 0L), sections(), "only what came before practice");
	}

	@Test
	void otherLinesMentioningPracticeChangeNothing() {
		chat("MCLabs » Practice makes perfect! Try /clarkour tp", 0);
		chat(START, 1_000);
		assertFalse(view(1_100).unsaved());
	}

	@Test
	void clearingForgetsEveryTime() {
		runTo(0, 8_000, 18_000, 29_000, 37_000, 44_000);
		chat(TOP_FIVE, 49_500);
		ClarkourTracker.clearBests();
		assertTrue(bests().isEmpty());
		assertTrue(LabsAddonsConfig.get().clarkourSections.isEmpty());
	}

	private static final String BOARD = "#94: Apple Picking\n#1. ace: 00:38.4\n#2. runner_up: 00:44.74\n"
			+ "#3. me: 00:49.45\n#4. fourth: 00:58.4\n#5. fifth: 00:59.7\n"
			+ "Toggle checkpoints: /clarkour checkpoints\nPractice mode: /clarkour practice";

	private static List<Long> sections() {
		return LabsAddonsConfig.get().clarkourSections.get(0).bestMs();
	}

	@Test
	void anAbandonedRunStillLeavesItsBestSections() {
		storeBest(TOP_FIVE_SPLITS);
		// The slow captured run reached CP1 a second and a half quicker than the top 5 one did.
		runTo(0, 7_144, 155_450);
		chat(TELEPORT, 160_000);

		assertEquals(List.of(7_144L, 10_255L, 11_201L, 7_904L, 7_690L, 3_703L), sections());
		assertEquals(TOP_FIVE_SPLITS, bests().get(0).splitsMs());
	}

	@Test
	void replacingTheBestKeepsTheOldOnesFasterSections() {
		runTo(0, 10_000, 20_000, 30_000, 40_000, 50_000);
		chat("Clarkour » Finished in 00:52.00", 52_000);
		runTo(60_000, 5_000, 15_000, 25_000, 35_000, 45_000);
		chat("Clarkour » Finished in 00:50.00", 110_000);

		assertEquals(50_000L, bests().get(0).splitsMs().get(5));
		assertEquals(List.of(5_000L, 10_000L, 10_000L, 10_000L, 10_000L, 2_000L), sections());
	}

	@Test
	void sectionsAreNotKeptFromPracticeUnnamedCoursesOrRunsWithAHole() {
		chat(PRACTICE_ON, 0);
		runTo(1_000, 8_000);
		assertTrue(LabsAddonsConfig.get().clarkourSections.isEmpty());

		ClarkourTracker.reset();
		hologram.set(null);
		runTo(20_000, 8_000);
		assertTrue(LabsAddonsConfig.get().clarkourSections.isEmpty());

		hologram.set(APPLE_PICKING);
		chat(START, 40_000);
		bar(cp(2), 41_000);
		bar(cp(3), 42_000);
		assertTrue(LabsAddonsConfig.get().clarkourSections.isEmpty());
	}

	@Test
	void bestPossibleHoldsStillThenClimbsOnceTheSectionIsLost() {
		storeBest(List.of(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L));
		chat(START, 0);
		assertEquals(60_000L, view(3_000).bestPossibleMs());

		bar(cp(1), 9_000);
		assertEquals(59_000L, view(15_000).bestPossibleMs());
		assertEquals(61_500L, view(21_500).bestPossibleMs(), "2.5 s past this section's best");
	}

	@Test
	void bestPossibleNeedsEverySectionStillToCome() {
		runTo(0, 8_000, 18_000);
		assertNull(view(20_000).bestPossibleMs());
	}

	@Test
	void aFirstRunShowsItsPaceOnceThereIsEnoughToGoOn() {
		chat(START, 0);
		for (int n = 1; n <= 4; n++) {
			bar("Checkpoint #" + n + "/81", n * 28_000L);
		}
		assertNull(view(112_100).paceMs(), "four of 81 says nothing");

		bar("Checkpoint #5/81", 140_000);
		assertEquals(81 * 28_000L, view(141_000).paceMs());
		assertEquals(81 * 28_000L + 10_000, view(178_000).paceMs(), "10 s over an average section");
	}

	@Test
	void aShortCourseShowsItsPaceFromHalfway() {
		runTo(0, 8_000, 16_000);
		assertNull(view(17_000).paceMs());
		bar(cp(3), 24_000);
		assertEquals(48_000L, view(25_000).paceMs());
	}

	@Test
	void paceGivesWayToBestPossible() {
		storeBest(TOP_FIVE_SPLITS);
		runTo(0, 8_000, 16_000, 24_000);
		assertNull(view(25_000).paceMs());
		assertNotNull(view(25_000).bestPossibleMs());
	}

	@Test
	void theTargetIsTheNextPlaceAboveYou() {
		hologram.set(ClarkourTracker.courseFromHologram(BOARD, "Me"));
		chat(START, 0);
		assertEquals(new ClarkourTracker.Target(2, 44_740L, false), view(100).target(), "the board already has you at #3");

		storeBest(List.of(7_000L, 14_000L, 21_000L, 28_000L, 35_000L, 42_000L));
		chat(START, 1_000);
		assertEquals(new ClarkourTracker.Target(1, 38_400L, false), view(1_100).target());

		hologram.set(ClarkourTracker.courseFromHologram(BOARD, "ace"));
		chat(START, 2_000);
		assertNull(view(2_100).target(), "nobody above #1");

		ClarkourTracker.clearBests();
		hologram.set(ClarkourTracker.courseFromHologram(BOARD, "newcomer"));
		chat(START, 3_000);
		assertEquals(new ClarkourTracker.Target(5, 59_700L, false), view(3_100).target());
	}

	@Test
	void aGoalIsLostWhenBestPossiblePassesItButOnlyIfItWasInReach() {
		storeBest(List.of(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L));
		LabsAddonsConfig.get().clarkourSections = new ArrayList<>(List.of(new ClarkourTracker.Sections(94,
				List.of(8_000L, 10_000L, 10_000L, 10_000L, 10_000L, 10_000L))));

		// Best sections add up to 58, so 59 is there for the taking until a second is lost.
		hologram.set(new Course(94, "Apple Picking", List.of(59_000L)));
		runTo(0, 8_500);
		assertFalse(view(8_600).target().gone());
		assertTrue(view(19_500).target().gone());
		assertFalse(view(19_500).pbGone(), "59.5 still beats 60");
		assertTrue(view(20_600).pbGone());

		// Nothing you've done adds up to 55, so only the clock can rule it out.
		hologram.set(new Course(94, "Apple Picking", List.of(55_000L)));
		runTo(100_000, 9_000);
		assertFalse(view(130_000).target().gone());
		assertTrue(view(155_000).target().gone());
	}

	@Test
	void aSecondRunDoesNotStartOutLost() {
		// One run on file: its sections add up to exactly the best, with nothing to spare.
		storeBest(TOP_FIVE_SPLITS);
		chat(START, 0);
		assertFalse(view(100).pbGone());
	}

	@Test
	void finishingShowsTheNextRunsBestPossible() {
		runTo(0, 8_000, 18_000, 29_000, 37_000, 44_000);
		chat("Clarkour » Finished in 00:50.00", 50_000);
		assertEquals(50_000L, view(50_100).bestPossibleMs());
	}

	@Test
	void theLastSectionThenTheCostliestOneIsCalledOut() {
		storeBest(List.of(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L));
		runTo(0, 9_000, 21_000);
		assertEquals(new ClarkourTracker.Loss(1, 2_000L), view(21_100).focus());
		assertEquals(List.of(-1_000L, 2_000L), view(21_100).losses());

		bar(cp(3), 34_500);
		bar(cp(4), 44_500);
		bar(cp(5), 54_500);
		chat("Clarkour » Finished in 01:04.50", 64_500);
		assertEquals(new ClarkourTracker.Loss(2, 3_500L), view(64_600).focus());
	}

	@Test
	void standingAtAPadShowsWhatThereIsToBeat() {
		hologram.set(ClarkourTracker.courseFromHologram(BOARD, "me"));
		storeBest(TOP_FIVE_SPLITS);
		LabsAddonsConfig.get().clarkourSections = new ArrayList<>(List.of(new ClarkourTracker.Sections(94,
				List.of(7_144L, 7_917L, 11_201L, 7_904L, 7_690L, 3_405L))));
		ClarkourTracker.tick(T0);

		View view = view(0);
		assertTrue(view.waiting());
		assertEquals(45_261L, view.bestPossibleMs());
		assertEquals(new ClarkourTracker.Target(2, 44_740L, false), view.target());
		assertEquals(new ClarkourTracker.Loss(1, 2_338L), view.focus());

		chat(START, 100);
		assertFalse(view(200).waiting());
	}

	@Test
	void aPadWithNothingToSayShowsNothing() {
		ClarkourTracker.tick(T0);
		assertNull(view(0));
	}

	@Test
	void eachSplitIsAnnouncedAgainstTheBest() {
		List<Long> heard = new ArrayList<>();
		ClarkourTracker.setSplitListener(heard::add);
		runTo(0, 9_000);
		assertTrue(heard.isEmpty(), "no best to be ahead of");

		storeBest(List.of(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L));
		runTo(20_000, 9_000, 21_000, 30_000, 40_000, 50_000);
		chat("Clarkour » Finished in 00:59.00", 79_000);
		assertEquals(List.of(-1_000L, 1_000L, 0L, 0L, 0L, -1_000L), heard);
	}

	@Test
	void sectionsSurviveARestartAndBadOnesAreDropped() {
		ClarkourTracker.Sections good = new ClarkourTracker.Sections(94, List.of(7_144L, 0L, 3_405L));
		LabsAddonsConfig.get().clarkourSections = new ArrayList<>(List.of(
				good, new ClarkourTracker.Sections(93, List.of(-1L)), new ClarkourTracker.Sections(0, List.of(1L))));
		LabsAddonsConfig.get().saveNow();

		LabsAddonsConfig.useStore(new ConfigStore(configDir));
		assertEquals(List.of(good), LabsAddonsConfig.get().clarkourSections);
	}
}
