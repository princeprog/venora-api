package com.venora.api.venue.application;

import java.time.LocalTime;

/**
 * Local times as minutes after midnight, so a day ends at 1440. {@link LocalTime#MAX} stands for midnight at the end
 * of the day (PostgreSQL {@code 24:00}).
 */
public record Minutes(int start, int end) {

	public static int of(LocalTime time) {
		return time.equals(LocalTime.MAX) ? 1440 : time.getHour() * 60 + time.getMinute();
	}

	public static Minutes of(LocalTime start, LocalTime end) {
		return new Minutes(of(start), of(end));
	}

	public boolean contains(int from, int to) {
		return from >= start && to <= end;
	}

	public boolean overlaps(Minutes other) {
		return start < other.end && other.start < end;
	}

	public int length() {
		return end - start;
	}

}
