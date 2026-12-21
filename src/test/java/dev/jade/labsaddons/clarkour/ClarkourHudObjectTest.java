package dev.jade.labsaddons.clarkour;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClarkourHudObjectTest {
	@Test
	void aShortCourseNeverScrolls() {
		for (int current = 0; current <= 6; current++) {
			assertEquals(0, ClarkourHudObject.firstSplit(current, 6));
		}
	}

	@Test
	void aLongCourseFollowsTheCurrentSplitAndStopsAtTheFinish() {
		assertEquals(0, ClarkourHudObject.firstSplit(1, 81));
		assertEquals(35, ClarkourHudObject.firstSplit(40, 81));
		assertEquals(71, ClarkourHudObject.firstSplit(80, 81));
		assertEquals(71, ClarkourHudObject.firstSplit(81, 81), "finished");
	}
}
