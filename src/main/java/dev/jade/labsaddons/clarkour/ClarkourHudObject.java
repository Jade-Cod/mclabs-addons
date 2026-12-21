package dev.jade.labsaddons.clarkour;

import dev.jade.labsaddons.clarkour.ClarkourTracker.Course;
import dev.jade.labsaddons.clarkour.ClarkourTracker.Loss;
import dev.jade.labsaddons.clarkour.ClarkourTracker.Target;
import dev.jade.labsaddons.clarkour.ClarkourTracker.View;
import dev.jade.labsaddons.config.LabsAddonsConfig;
import dev.jade.labsaddons.hud.FrameValue;
import dev.jade.labsaddons.hud.HudObject;
import dev.jade.labsaddons.hud.HudObjectSettings;
import dev.jade.labsaddons.hud.TimeFormat;
import dev.jade.labsaddons.hud.editor.EditorPainter;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;

import java.util.List;

/**
 * A Clarkour run at a glance: where you are on the course and whether you're beating your best.
 * Two layouts, switched in the editor.
 *
 * <p>The bar:
 * <pre>
 * #94 Apple Picking
 * 3/6       +1.37   00:41.95
 * (=====|=====|=====|:::::|^::::|:::::)
 * </pre>
 * It fills a notch per checkpoint. The white tick is where your best run was at this point
 * in the clock, so being ahead or behind shows on the bar itself. The delta is the last
 * checkpoint against your best's, and turns live (and red) once you're past your best's time
 * for the next one, which is the cue to restart if you were going to.
 *
 * <p>The splits, the way LiveSplit lays them out:
 * <pre>
 * #94 Apple Picking
 * CP1      -0.84  00:08.69
 * CP2      +0.21  00:18.95
 * CP3      +1.37  00:30.15   (current: highlighted, live once you're late for it)
 * CP4             00:38.05   (your best's times, dimmed)
 * CP5             00:45.74
 * Finish          00:49.45
 *              00:41.95      (twice the size)
 * </pre>
 *
 * <p>Under either one, the numbers that say whether to restart:
 * <pre>
 * Best possible   00:46.10   (every section left at your best; red once your best is out of reach)
 * To beat #2      00:44.74   (off the start hologram; red once it's out of reach)
 * CP3 vs best        +0.41   (gold for a new best section)
 * </pre>
 * Until every section has been done once there's no best possible, so a run shows what it's
 * "On pace for" there instead. Standing at a start pad shows the same card before the run, with your best time on it and
 * the section your best run has the most left in.
 */
public class ClarkourHudObject extends HudObject {
	public static final String ID = "clarkour";
	/** Clarkour's own yellow, off its chat prefix. */
	private static final int DEFAULT_TEXT_COLOR = 0xFFF8D200;
	private static final int AHEAD_COLOR = 0xFF55FF55;
	private static final int BEHIND_COLOR = 0xFFFF5555;
	private static final int GOLD_COLOR = 0xFFFFAA00;
	private static final int TRACK_COLOR = 0xFF3A4150;
	private static final int NOTCH_COLOR = 0xFF1A1D24;
	private static final int GHOST_COLOR = 0xFFFFFFFF;
	private static final int UPCOMING_COLOR = 0xFFA0A0A0;
	/** LiveSplit's blue, for the split you're on. */
	private static final int CURRENT_ROW_COLOR = 0x663366CC;
	private static final int BAR_H = 6;
	private static final int GAP = 8;
	private static final int LINE_GAP = 2;
	private static final int ROW_GAP = 3;
	private static final int TIMER_SCALE = 2;
	/** Clarkour 100 has 81 checkpoints. Past this many rows the list scrolls, with the finish pinned. */
	private static final int MAX_ROWS = 10;
	/** Splits kept in view above the current one while scrolling. */
	private static final int ROWS_ABOVE = 5;
	/** Notches closer than this turn the bar to mush, so only every tenth is drawn. */
	private static final int MIN_NOTCH_GAP = 6;
	/**
	 * Within this of the PB counts as on pace, and is drawn in the plain text colour. One tick,
	 * the steps the server's times come in; plenty of top 5 places are a quarter second apart.
	 */
	private static final long ON_PACE_MS = 50L;
	/** The widest each column gets, so the rows don't twitch as the digits change. */
	private static final String CP_WIDEST = "00/00";
	/** Hall courses run past ten minutes, and so can how far behind you are on one. */
	private static final String DELTA_WIDEST = "+00:00.00";
	private static final String CLOCK_WIDEST = "00:00.00";
	private static final String FINISH_LABEL = "Finish";
	private static final String UNKNOWN = "-";
	private static final String LABEL_WIDEST = "Biggest loss: Finish";

	private static final View SAMPLE = new View(new Course(94, "Apple Picking"), 3, 6, 31_200L, -840L, 0.55,
			false, false, false, 0, List.of(8_690L, 18_950L, 30_150L),
			List.of(9_530L, 18_740L, 28_780L, 38_050L, 45_740L, 49_450L), false, 47_600L, null, false,
			new Target(2, 44_740L, false), List.of(-840L, 1_050L, 1_160L), new Loss(2, 1_160L), false);

	@Override
	public String id() {
		return ID;
	}

	@Override
	public HudObjectSettings defaultSettings() {
		HudObjectSettings defaults = new HudObjectSettings();
		defaults.x = 0.40f;
		defaults.y = 0.10f;
		defaults.textColor = DEFAULT_TEXT_COLOR;
		return defaults;
	}

	@Override
	public boolean shouldRender() {
		return view(false) != null;
	}

	@Override
	public EditorAction editorAction() {
		return new EditorAction(Text.translatable("labsaddons.hud.clarkour.clear"), ClarkourTracker::clearBests);
	}

	private static boolean splitsLayout() {
		return LabsAddonsConfig.get().clarkourSplitsLayout;
	}

	@Override
	public SwitchOption switchOption() {
		return new SwitchOption(
				Text.translatable("labsaddons.hud.clarkour.bar"),
				Text.translatable("labsaddons.hud.clarkour.splits"),
				ClarkourHudObject::splitsLayout,
				splits -> {
					LabsAddonsConfig.get().clarkourSplitsLayout = splits;
					LabsAddonsConfig.get().save();
				});
	}

	@Override
	public List<ToggleOption> toggleOptions() {
		return List.of(new ToggleOption(
				Text.translatable("labsaddons.hud.clarkour.sound"),
				() -> LabsAddonsConfig.get().clarkourSound,
				value -> {
					LabsAddonsConfig.get().clarkourSound = value;
					LabsAddonsConfig.get().save();
				}));
	}

	/** High for ahead of your best, low for behind. Nobody reads a table mid-jump. */
	public void playSplitSound(long deltaMs) {
		if (!settings().enabled || !LabsAddonsConfig.get().clarkourSound) {
			return;
		}
		float pitch = Math.abs(deltaMs) <= ON_PACE_MS ? 1.0f : deltaMs < 0 ? 1.6f : 0.6f;
		MinecraftClient.getInstance().getSoundManager()
				.play(PositionedSoundInstance.ui(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), pitch));
	}

	private static final FrameValue<View> VIEW = new FrameValue<>();

	private static View view(boolean preview) {
		long now = System.currentTimeMillis();
		return VIEW.get(now, preview, () -> {
			View view = ClarkourTracker.view(now);
			return view == null && preview ? SAMPLE : view;
		});
	}

	private static TextRenderer font() {
		return MinecraftClient.getInstance().textRenderer;
	}

	private static String courseLabel(View view) {
		Course course = view.course();
		return course == null ? "Clarkour" : "#" + course.number() + " " + course.name();
	}

	/** "  New PB  #3" after a finish, or nothing. */
	private static String finishTag(View view) {
		if (!view.finished()) {
			return "";
		}
		return (view.newPb() ? "  New PB" : "") + (view.rank() > 0 ? "  #" + view.rank() : "");
	}

	private static int headerWidth(View view) {
		return font().getWidth(courseLabel(view) + finishTag(view));
	}

	private static int columnsWidth(String label) {
		TextRenderer font = font();
		return font.getWidth(label) + GAP + font.getWidth(DELTA_WIDEST) + GAP + font.getWidth(CLOCK_WIDEST);
	}

	@Override
	public int contentWidth(boolean preview) {
		View view = view(preview);
		if (view == null) {
			return 0;
		}
		int columns = splitsLayout()
				? Math.max(columnsWidth(splitLabelWidest(view)), font().getWidth(CLOCK_WIDEST) * TIMER_SCALE)
				: columnsWidth(CP_WIDEST);
		int details = font().getWidth(LABEL_WIDEST) + GAP + font().getWidth(DELTA_WIDEST);
		return Math.max(Math.max(columns, details), headerWidth(view));
	}

	@Override
	public int contentHeight(boolean preview) {
		View view = view(preview);
		if (view == null) {
			return 0;
		}
		int line = font().fontHeight;
		int details = 1 + (view.target() == null ? 0 : 1) + (hasSectionLine(view) ? 1 : 0);
		return layoutHeight(view) + LINE_GAP + details * (line + LINE_GAP);
	}

	/** Held open while there's a best to compare with; a first run has nothing to put there. */
	private static boolean hasSectionLine(View view) {
		return view.focus() != null || view.pbSplits() != null || view.unsaved();
	}

	/** Everything above the details: the header, then the bar or the splits. */
	private static int layoutHeight(View view) {
		int line = font().fontHeight;
		if (splitsLayout()) {
			return line + LINE_GAP + rows(view.total()) * (line + ROW_GAP) + line * TIMER_SCALE;
		}
		int text = line * 2 + LINE_GAP;
		return view.total() > 0 ? text + LINE_GAP + BAR_H : text;
	}

	private static int deltaColor(long deltaMs, int baseColor) {
		if (Math.abs(deltaMs) <= ON_PACE_MS) {
			return baseColor;
		}
		return deltaMs < 0 ? AHEAD_COLOR : BEHIND_COLOR;
	}

	@Override
	protected void renderContent(DrawContext context, boolean preview) {
		View view = view(preview);
		if (view == null) {
			return;
		}
		TextRenderer font = font();
		int baseColor = settings().textColor | 0xFF000000;
		int width = contentWidth(preview);

		String label = courseLabel(view);
		context.drawText(font, label, 0, 0, baseColor, true);
		context.drawText(font, finishTag(view), font.getWidth(label), 0, GOLD_COLOR, true);

		int top = font.fontHeight + LINE_GAP;
		if (splitsLayout()) {
			drawSplits(context, view, top, width, baseColor);
		} else {
			drawBarLayout(context, view, top, width, baseColor);
		}
		drawDetails(context, view, layoutHeight(view) + LINE_GAP, width, baseColor);
	}

	/** Draws a delta right-aligned against the clock column, so the sign lines up row to row. */
	private static void drawDelta(DrawContext context, long deltaMs, int y, int width, int color) {
		TextRenderer font = font();
		String delta = TimeFormat.delta(deltaMs);
		int right = width - font.getWidth(CLOCK_WIDEST) - GAP;
		context.drawText(font, delta, right - font.getWidth(delta), y, color, true);
	}

	private static void drawRightAligned(DrawContext context, String text, int y, int width, int color) {
		context.drawText(font(), text, width - font().getWidth(text), y, color, true);
	}

	// --- the details ---

	private static void drawDetail(DrawContext context, String label, String value, int y, int width, int baseColor,
			int valueColor) {
		context.drawText(font(), label, 0, y, baseColor, true);
		drawRightAligned(context, value, y, width, valueColor);
	}

	/** An estimate has no business showing hundredths. */
	private static String wholeSeconds(long ms) {
		String clock = TimeFormat.clock(ms);
		return clock.substring(0, clock.length() - 3);
	}

	private static void drawDetails(DrawContext context, View view, int top, int width, int baseColor) {
		int rowH = font().fontHeight + LINE_GAP;
		int y = top;

		Long possible = view.bestPossibleMs();
		if (possible == null && !view.waiting() && !view.finished()) {
			drawDetail(context, "On pace for", view.paceMs() == null ? UNKNOWN : wholeSeconds(view.paceMs()), y,
					width, baseColor, baseColor);
		} else {
			drawDetail(context, "Best possible", possible == null ? UNKNOWN : TimeFormat.clock(possible), y, width,
					baseColor, view.pbGone() ? BEHIND_COLOR : baseColor);
		}
		y += rowH;

		Target target = view.target();
		if (target != null) {
			int color = target.gone() ? BEHIND_COLOR : view.finished() ? AHEAD_COLOR : baseColor;
			drawDetail(context, "To beat #" + target.rank(), TimeFormat.clock(target.timeMs()), y, width, baseColor,
					color);
			y += rowH;
		}

		Loss focus = view.focus();
		if (view.unsaved() && (view.waiting() || view.finished() || focus == null)) {
			context.drawText(font(), "Practice: not saving", 0, y, BEHIND_COLOR, true);
			return;
		}
		if (focus == null) {
			return;
		}
		String section = splitLabel(focus.section(), view.total());
		String label = view.waiting() ? "Most to gain: " + section
				: view.finished() ? "Biggest loss: " + section : section + " vs best";
		// What your best run left on the table is a gain waiting to be had, so not red.
		String value = view.waiting() ? TimeFormat.clock(focus.ms()) : TimeFormat.delta(focus.ms());
		drawDetail(context, label, value, y, width, baseColor,
				view.waiting() ? baseColor : focus.ms() < 0 ? GOLD_COLOR : deltaColor(focus.ms(), baseColor));
	}

	// --- the bar ---

	private static void drawBarLayout(DrawContext context, View view, int rowY, int width, int baseColor) {
		TextRenderer font = font();
		if (view.waiting()) {
			List<Long> pb = view.pbSplits();
			drawDetail(context, "Your best", pb == null ? UNKNOWN : TimeFormat.clock(pb.get(pb.size() - 1)), rowY,
					width, baseColor, baseColor);
		} else {
			String cp = view.checkpoint() + "/" + (view.total() > 0 ? view.total() : "?");
			drawDetail(context, cp, TimeFormat.clock(view.elapsedMs()), rowY, width, baseColor,
					view.overPb() ? BEHIND_COLOR : baseColor);
		}
		if (view.deltaMs() != null) {
			drawDelta(context, view.deltaMs(), rowY, width, deltaColor(view.deltaMs(), baseColor));
		}
		if (view.total() > 0) {
			drawBar(context, view, rowY + font.fontHeight + LINE_GAP, width, baseColor);
		}
	}

	private static void drawBar(DrawContext context, View view, int barY, int barW, int fillColor) {
		EditorPainter.pill(context, 0, barY, barW, BAR_H, TRACK_COLOR);
		int filled = (int) Math.round(barW * Math.min(1.0, (double) view.checkpoint() / view.total()));
		if (filled >= BAR_H) {
			EditorPainter.pill(context, 0, barY, filled, BAR_H, fillColor);
		} else if (filled > 0) {
			// Narrower than one pill cap: a plain fill avoids the rounded ends overlapping.
			context.fill(0, barY, filled, barY + BAR_H, fillColor);
		}
		int step = barW / view.total() < MIN_NOTCH_GAP ? 10 : 1;
		for (int i = step; i < view.total(); i += step) {
			int nx = (int) Math.round((double) barW * i / view.total());
			context.fill(nx, barY, nx + 1, barY + BAR_H, NOTCH_COLOR);
		}
		if (view.ghost() >= 0) {
			int gx = Math.min(barW - 1, (int) Math.round(barW * view.ghost()));
			context.fill(gx, barY - 1, gx + 1, barY + BAR_H + 1, GHOST_COLOR);
		}
	}

	// --- the splits ---

	private static int rows(int total) {
		return Math.min(total, MAX_ROWS);
	}

	/** The split on the top row. {@code current} is the one being run, or {@code total} once finished. */
	static int firstSplit(int current, int total) {
		return Math.clamp(current - ROWS_ABOVE, 0, total - rows(total));
	}

	private static String splitLabel(int index, int total) {
		return index == total - 1 ? FINISH_LABEL : "CP" + (index + 1);
	}

	/** "CP12" on a course that long, otherwise "Finish" is the widest label. */
	private static String splitLabelWidest(View view) {
		String lastCp = "CP" + Math.max(1, view.total() - 1);
		return font().getWidth(lastCp) > font().getWidth(FINISH_LABEL) ? lastCp : FINISH_LABEL;
	}

	/**
	 * One row per checkpoint and one for the finish. A split you've made shows your time and
	 * the gap to your best; the rest show your best's time, dimmed. The one you're on is
	 * highlighted, and gets a live (red) gap once you're later to it than your best was. A gold
	 * gap is the fastest you've ever done that section, even on a run that's behind.
	 *
	 * <p>A long course scrolls to follow the current split. The last row is always the finish,
	 * ruled off when there are splits hidden above it.
	 */
	private static void drawSplits(DrawContext context, View view, int top, int width, int baseColor) {
		TextRenderer font = font();
		List<Long> splits = view.splits();
		List<Long> pb = view.pbSplits();
		int rowH = font.fontHeight + ROW_GAP;
		int rows = rows(view.total());
		int first = firstSplit(splits.size(), view.total());
		for (int row = 0; row < rows; row++) {
			int i = row == rows - 1 ? view.total() - 1 : first + row;
			int y = top + row * rowH;
			if (i > first + row) {
				context.fill(0, y - 2, width, y - 1, UPCOMING_COLOR);
			}
			boolean made = i < splits.size();
			boolean current = !view.finished() && !view.waiting() && i == splits.size();
			Long best = pb != null && i < pb.size() ? pb.get(i) : null;
			if (current) {
				context.fill(-1, y - 1, width + 1, y + rowH - 1, CURRENT_ROW_COLOR);
			}
			context.drawText(font, splitLabel(i, view.total()), 0, y, baseColor, true);
			if (made) {
				drawRightAligned(context, TimeFormat.clock(splits.get(i)), y, width, baseColor);
				if (best != null) {
					long delta = splits.get(i) - best;
					boolean bestSection = i < view.losses().size() && view.losses().get(i) != null
							&& view.losses().get(i) < 0;
					drawDelta(context, delta, y, width, bestSection ? GOLD_COLOR : deltaColor(delta, baseColor));
				}
				continue;
			}
			drawRightAligned(context, best == null ? UNKNOWN : TimeFormat.clock(best), y, width, UPCOMING_COLOR);
			if (current && best != null && view.elapsedMs() > best) {
				long late = view.elapsedMs() - best;
				drawDelta(context, late, y, width, deltaColor(late, baseColor));
			}
		}
		drawTimer(context, view, top + rows * rowH, width, baseColor);
	}

	/** The big clock under the splits, green or red by how the run stands against your best. */
	private static void drawTimer(DrawContext context, View view, int y, int width, int baseColor) {
		String clock = TimeFormat.clock(view.elapsedMs());
		int color = view.deltaMs() == null ? baseColor : deltaColor(view.deltaMs(), baseColor);
		int x = width - font().getWidth(clock) * TIMER_SCALE;
		context.getMatrices().pushMatrix();
		context.getMatrices().translate(x, y);
		context.getMatrices().scale(TIMER_SCALE, TIMER_SCALE);
		context.drawText(font(), clock, 0, 0, color, true);
		context.getMatrices().popMatrix();
	}
}
