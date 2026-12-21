package dev.jade.labsaddons.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class TimeFormatTest {
	@Test
	public void preciseShowsOneDecimalBelowAMinute() {
		assertEquals("5.3", TimeFormat.precise(5_340L));
		assertEquals("0.0", TimeFormat.precise(0L));
		assertEquals("59.9", TimeFormat.precise(59_949L));
	}

	@Test
	public void preciseRoundsToNearestTenth() {
		assertEquals("5.4", TimeFormat.precise(5_360L));
	}

	@Test
	public void preciseFallsBackToHmsAtAMinuteAndAbove() {
		assertEquals(TimeFormat.hms(60_000L), TimeFormat.precise(60_000L));
		assertEquals(TimeFormat.hms(125_000L), TimeFormat.precise(125_000L));
	}

	@Test
	public void preciseClampsNegativeToZero() {
		assertEquals("0.0", TimeFormat.precise(-500L));
	}

	@Test
	public void clockReadsLikeClarkoursTimes() {
		assertEquals("00:49.46", TimeFormat.clock(49_468L));
		assertEquals("04:10.64", TimeFormat.clock(250_640L));
		assertEquals("00:00.00", TimeFormat.clock(-5L));
	}

	@Test
	public void deltaIsSignedAndGrowsMinutesPastSixtySeconds() {
		assertEquals("-0.84", TimeFormat.delta(-840L));
		assertEquals("+1.37", TimeFormat.delta(1_370L));
		assertEquals("+0.00", TimeFormat.delta(0L));
		assertEquals("+0.00", TimeFormat.delta(-9L));
		assertEquals("+1:05.00", TimeFormat.delta(65_000L));
		assertEquals("-3:21.19", TimeFormat.delta(-201_190L));
	}
}
