package dev.jade.labsaddons.hud;

import java.util.Locale;

/** Shared remaining-time formatting for HUD timers. */
public final class TimeFormat {
	private TimeFormat() {
	}

	/** Same as {@link #hms}, but below a minute shows one decimal of seconds (e.g. "5.3"). */
	public static String precise(long remainingMs) {
		long clamped = Math.max(0L, remainingMs);
		return clamped < 60_000L
				? String.format(Locale.ROOT, "%.1f", clamped / 1000.0)
				: hms(remainingMs);
	}

	/** For minute-resolution countdowns, where {@link #hms} would invent seconds: {@code Xd Yh}, {@code Xh Ym} or {@code Ym}. */
	public static String hm(long remainingMs) {
		long totalMinutes = Math.max(0L, remainingMs) / 60_000L;
		long days = totalMinutes / 1440L;
		long hours = (totalMinutes % 1440L) / 60L;
		long minutes = totalMinutes % 60L;
		if (days > 0) {
			return days + "d " + hours + "h";
		}
		return hours > 0 ? hours + "h " + minutes + "m" : minutes + "m";
	}

	/**
	 * A stopwatch, {@code MM:SS.cc}, the way Clarkour prints its times. Truncated rather
	 * than rounded, so it never shows a hundredth you haven't reached yet.
	 */
	public static String clock(long elapsedMs) {
		long ms = Math.max(0L, elapsedMs);
		return String.format(Locale.ROOT, "%02d:%02d.%02d", ms / 60_000L, ms / 1000L % 60L, ms / 10L % 100L);
	}

	/** A signed split delta: {@code +1.37}, {@code -0.84}, or {@code +1:05.00} from a minute up. */
	public static String delta(long deltaMs) {
		long abs = Math.abs(deltaMs);
		// Under a hundredth prints as zero, and "-0.00" reads like a lead.
		String sign = deltaMs <= -10L ? "-" : "+";
		if (abs < 60_000L) {
			return String.format(Locale.ROOT, "%s%d.%02d", sign, abs / 1000L, abs / 10L % 100L);
		}
		return String.format(Locale.ROOT, "%s%d:%02d.%02d", sign, abs / 60_000L, abs / 1000L % 60L, abs / 10L % 100L);
	}

	/** {@code Xd Yh} from a day up, {@code H:MM:SS} from an hour up, otherwise {@code M:SS}. */
	public static String hms(long remainingMs) {
		long totalSeconds = (Math.max(0L, remainingMs) + 999L) / 1000L;
		long days = totalSeconds / 86400L;
		long hours = (totalSeconds % 86400L) / 3600L;
		long minutes = (totalSeconds % 3600L) / 60L;
		long seconds = totalSeconds % 60L;
		if (days > 0) {
			return days + "d " + hours + "h";
		}
		String mStr = minutes < 10 ? "0" + minutes : String.valueOf(minutes);
		String sStr = seconds < 10 ? "0" + seconds : String.valueOf(seconds);
		return hours > 0 ? hours + ":" + mStr + ":" + sStr : minutes + ":" + sStr;
	}
}
