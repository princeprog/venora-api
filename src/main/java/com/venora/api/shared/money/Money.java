package com.venora.api.shared.money;

/** Money is a {@code long} of centavos; percentages are basis points (10000 = 100%). Rounding is half up. */
public final class Money {

	private Money() {
	}

	/** The price of {@code minutes} at an hourly rate, rounded to the centavo. */
	public static long prorate(long hourlyRate, long minutes) {
		return Math.addExact(Math.multiplyExact(hourlyRate, minutes), 30) / 60;
	}

	/** A share of an amount, such as a deposit. */
	public static long percent(long amount, int basisPoints) {
		return Math.addExact(Math.multiplyExact(amount, basisPoints), 5000) / 10000;
	}

}
