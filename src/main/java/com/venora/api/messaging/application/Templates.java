package com.venora.api.messaging.application;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Message text for each event. Times use the branch time zone; money is in pesos. */
final class Templates {

	/** Sent to the guest's saved email, or phone when there is no email. */
	static final Set<String> GUEST = Set.of("booking.held", "booking.confirmed", "booking.expired", "booking.canceled",
			"booking.moved", "payment.approved", "payment.rejected", "refund.completed", "waitlist.joined",
			"waitlist.offered", "booking.reminder", "booking.change_declined", "play.offered", "play.joined",
			"play.paused", "play.canceled");

	/** Sent to managers of the branch. */
	static final Set<String> MANAGERS = Set.of("review.overdue", "shift.difference", "booking.change_requested");

	/** Venora's own billing messages, sent to the business's owners. */
	static final Set<String> OWNERS = Set.of("billing.invoice_issued", "billing.payment_approved",
			"billing.payment_rejected", "billing.past_due", "billing.expired", "billing.suspended");

	static final String HIDDEN_LINK = "[private link]";

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH);

	private static final String VENORA = "\n\nVenora";

	private static final String VENORA_PLAY = "\n\nVenora Play";

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

	private Templates() {
	}

	record Rendered(String subject, String body) {
	}

	static Rendered render(String template, Map<String, Object> payload) {
		V v = new V(payload);
		String ref = v.s("reference");
		String hello = "Hi " + v.s("customerName") + ",\n\n";
		String sign = "\n\n" + v.s("businessName");
		return switch (template) {
			case "booking.held" -> new Rendered("Pay the deposit to keep booking " + ref,
					hello + "Your booking is held: " + v.when() + ", " + v.s("spaceName") + ", " + v.s("branchName")
							+ ".\nPay the " + v.money("deposit") + " deposit by " + v.time("holdUntil")
							+ " and upload your proof here:\n" + v.s("link") + "\n\nReference: " + ref + sign);
			case "booking.confirmed" -> new Rendered("Booking " + ref + " is confirmed",
					hello + "You're booked: " + v.when() + ", " + v.s("spaceName") + ", " + v.s("branchName") + ", "
							+ v.s("branchAddress") + ".\nPaid so far: " + v.money("paid") + ". Balance: "
							+ v.money("balance") + ".\n"
							+ (v.has("link") ? "Manage your booking: " + v.s("link")
									: "Manage it from the link in your first message.")
							+ "\n\nReference: " + ref + sign);
			case "booking.expired" -> new Rendered("Booking " + ref + " has expired",
					hello + "Your booking for " + v.when() + " has expired. " + v.s("reason")
							+ "\nThe time is open again if you would like to book it." + sign);
			case "booking.canceled" -> new Rendered("Booking " + ref + " is canceled",
					hello + "Your booking for " + v.when() + " is canceled. " + v.s("reason")
							+ (v.num("fee") > 0 ? "\nThe deposit of " + v.money("fee") + " is kept as a late cancellation fee." : "")
							+ (v.num("refundDue") > 0 ? "\nWe will return " + v.money("refundDue") + " to you." : "") + sign);
			case "booking.moved" -> new Rendered("Booking " + ref + " has a new time",
					hello + "Your booking is now " + v.when() + ", " + v.s("spaceName") + ", " + v.s("branchName")
							+ ".\nBalance: " + v.money("balance") + ".\n\nReference: " + ref + sign);
			case "payment.approved" -> new Rendered("Receipt " + v.s("receiptNo") + " for booking " + ref,
					hello + "We received " + v.money("amount") + " by " + v.method() + " for " + v.when()
							+ ".\nPaid so far: " + v.money("paid") + ". Balance: " + v.money("balance")
							+ ".\nReceipt: " + v.s("receiptNo") + sign);
			case "payment.rejected" -> new Rendered("We could not accept your payment proof for " + ref,
					hello + "Your payment proof for " + v.when() + " was not accepted: " + v.s("reason")
							+ (v.has("correctionUntil") ? "\nSend a corrected proof by " + v.time("correctionUntil")
									+ " from your checkout link to keep the booking." : "")
							+ sign);
			case "refund.completed" -> new Rendered("Refund sent for booking " + ref,
					hello + "We sent you " + v.money("amount") + "."
							+ (v.s("refundReference").isEmpty() ? "" : " Reference: " + v.s("refundReference") + ".")
							+ sign);
			case "waitlist.joined" -> new Rendered("You're on the waiting list at " + v.s("businessName"),
					hello + "You're on the waiting list for " + v.when() + ", " + v.s("spaceName") + ", "
							+ v.s("branchName") + ".\nIf the time opens up, we'll offer it to you for up to 10 minutes."
							+ " See your place or leave the list here:\n" + v.s("link") + sign);
			case "waitlist.offered" -> new Rendered("The time you waited for is free: " + v.s("spaceName"),
					hello + "The time you waited for opened up: " + v.when() + ", " + v.s("spaceName") + ", "
							+ v.s("branchName") + ".\nIt's yours until " + v.time("expiresAt")
							+ ". Accept it and pay the deposit here:\n" + v.s("link")
							+ "\nIf you don't answer by then, it goes to the next person waiting." + sign);
			case "booking.reminder" -> new Rendered("Tomorrow: " + v.s("spaceName") + " at " + v.s("businessName"),
					hello + "A reminder of your booking: " + v.when() + ", " + v.s("spaceName") + ", "
							+ v.s("branchName") + ", " + v.s("branchAddress") + "."
							+ (v.num("balance") > 0 ? "\nBalance to pay at the venue: " + v.money("balance") + "." : "")
							+ "\nAt the desk, show the QR code on your booking page or give reference " + ref + "."
							+ sign);
			case "play.offered" -> new Rendered("A place opened in the " + v.s("sport") + " game",
					hello + "A place opened in the " + v.s("sport") + " game you're queued for: " + v.when() + ", "
							+ v.s("spaceName") + ", " + v.s("businessName") + ".\nIt's yours until "
							+ v.time("expiresAt") + ". Accept or decline it here:\n" + v.s("link")
							+ "\nIf you don't answer by then, it goes to the next player." + VENORA_PLAY);
			case "play.joined" -> new Rendered("You're in the " + v.s("sport") + " game",
					hello + "The organizer accepted you for the " + v.s("sport") + " game: " + v.when() + ", "
							+ v.s("spaceName") + ", " + v.s("businessName") + ", " + v.s("branchAddress")
							+ ".\nSee your share and the organizer's instructions here:\n" + v.s("link") + VENORA_PLAY);
			case "play.paused" -> new Rendered("Sign-ups paused for the " + v.s("sport") + " game",
					hello + v.s("reason") + "\nThe game is now " + v.when() + ", " + v.s("spaceName") + ", "
							+ v.s("businessName") + ". Your place is kept. See the game here:\n" + v.s("link")
							+ VENORA_PLAY);
			case "play.canceled" -> new Rendered("The " + v.s("sport") + " game is canceled",
					hello + "The " + v.s("sport") + " game on " + v.when() + " at " + v.s("businessName")
							+ " is canceled. " + v.s("reason")
							+ "\nMoney you paid the venue follows the venue's refund rules; money you paid the organizer"
							+ " follows the game's terms. See your payments here:\n" + v.s("link") + VENORA_PLAY);
			case "booking.change_declined" -> new Rendered("Your change to booking " + ref + " was declined",
					hello + "We could not move your booking: " + v.s("reason")
							+ "\nYour booking stays as it was: " + v.when() + ", " + v.s("spaceName") + "." + sign);
			case "booking.change_requested" -> new Rendered("Change requested: " + ref,
					"The guest of " + ref + " (" + v.when() + ", " + v.s("spaceName") + ") asked to move it to "
							+ v.s("requestedSpaceName") + ", " + new V(Map.of("startsAt", v.s("requestedStartsAt"),
									"endsAt", v.s("requestedEndsAt"), "timeZone", v.s("timeZone"))).when()
							+ (v.num("difference") != 0 ? ". Price difference: " + v.money("difference") : "")
							+ ".\nApprove or decline it under Reservations.");
			case "review.overdue" -> new Rendered("Payment proof waiting: " + ref,
					"A guest's payment proof for " + ref + " (" + v.when() + ", " + v.s("spaceName") + ", "
							+ v.s("branchName") + ") has waited more than 15 minutes for review.\n"
							+ "The time stays blocked until someone approves or rejects it.");
			case "shift.difference" -> new Rendered("Shift closed with a difference at " + v.s("branchName"),
					"A register shift at " + v.s("branchName") + " closed at " + v.time("closedAt")
							+ " with a difference:\n" + v.differences());
			case "billing.invoice_issued" -> new Rendered(
					"Venora invoice " + v.s("number") + ": " + v.money("total") + " due " + v.day("dueAt"),
					"Your " + v.s("planName") + " plan invoice " + v.s("number") + " for " + v.day("periodStart")
							+ " to " + v.day("periodEnd") + " is " + v.money("total") + ", due " + v.day("dueAt")
							+ ".\nPay by GCash, Maya or bank transfer, then submit the reference under Subscription in"
							+ " Venora Business." + VENORA);
			case "billing.payment_approved" -> new Rendered(
					"Receipt " + v.s("receiptNo") + " for Venora invoice " + v.s("number"),
					"We verified " + v.money("amount") + " by " + v.method() + " (reference " + v.s("reference")
							+ ") for invoice " + v.s("number") + "."
							+ (v.has("termEnd") && Boolean.TRUE.equals(v.p().get("activated"))
									? "\nYour " + v.s("planName") + " plan runs until " + v.day("termEnd") + "." : "")
							+ VENORA);
			case "billing.payment_rejected" -> new Rendered(
					"We could not verify your payment for Venora invoice " + v.s("number"),
					"We could not verify " + v.money("amount") + " by " + v.method() + " (reference "
							+ v.s("reference") + "): " + v.s("reason")
							+ "\nCheck the transfer and submit it again under Subscription." + VENORA);
			case "billing.past_due" -> new Rendered("Your Venora subscription is past due",
					"The renewal of your " + v.s("planName") + " plan for " + v.s("businessName")
							+ " has not been paid. Everything keeps working until " + v.day("graceEnd")
							+ ". After that, new bookings, spaces and staff pause until you renew." + VENORA);
			case "billing.expired" -> new Rendered("Your Venora subscription has expired",
					"The subscription for " + v.s("businessName") + " has expired. " + v.s("reason")
							+ ".\nNew bookings, spaces and staff are paused. Sign-in, existing bookings and exports"
							+ " still work. Renew under Subscription to continue." + VENORA);
			case "billing.suspended" -> new Rendered("Your Venora subscription is suspended",
					"The Venora platform team suspended the subscription for " + v.s("businessName") + ": "
							+ v.s("reason") + "\nNew bookings, spaces and staff are paused. Reply to the platform team"
							+ " to resolve it." + VENORA);
			default -> throw new IllegalArgumentException("No template for " + template);
		};
	}

	private record V(Map<String, Object> p) {

		boolean has(String key) {
			Object value = p.get(key);
			return value != null && !value.toString().isBlank();
		}

		String s(String key) {
			Object value = p.get(key);
			return value == null ? "" : value.toString();
		}

		long num(String key) {
			Object value = p.get(key);
			return value instanceof Number n ? n.longValue() : 0;
		}

		ZoneId zone() {
			return has("timeZone") ? ZoneId.of(s("timeZone")) : ZoneId.of("Asia/Manila");
		}

		String time(String key) {
			return has(key) ? Instant.parse(s(key)).atZone(zone()).format(TIME) : "";
		}

		/** A date, or an instant shown as its date in the time zone. */
		String day(String key) {
			if (!has(key)) {
				return "";
			}
			String text = s(key);
			return text.length() == 10 ? java.time.LocalDate.parse(text).format(DAY)
					: Instant.parse(text).atZone(zone()).format(DAY);
		}

		String when() {
			if (!has("startsAt")) {
				return "";
			}
			var start = Instant.parse(s("startsAt")).atZone(zone());
			var end = Instant.parse(s("endsAt")).atZone(zone());
			return start.format(DAY) + ", " + start.format(TIME) + " to " + end.format(TIME);
		}

		String money(String key) {
			return peso(num(key));
		}

		String method() {
			return switch (s("method")) {
				case "gcash" -> "GCash";
				case "maya" -> "Maya";
				case "bank_transfer" -> "bank transfer";
				default -> s("method");
			};
		}

		@SuppressWarnings("unchecked")
		String differences() {
			StringBuilder text = new StringBuilder();
			if (p.get("differences") instanceof List<?> list) {
				for (Object item : list) {
					Map<String, Object> d = (Map<String, Object>) item;
					V row = new V(d);
					text.append("- ").append(row.method().isEmpty() ? "cash" : row.method())
						.append(": expected ").append(row.money("expected"))
						.append(", counted ").append(row.money("counted"))
						.append(". Note: ").append(row.s("notes")).append('\n');
				}
			}
			return text.toString();
		}

	}

	static String peso(long centavos) {
		long abs = Math.abs(centavos);
		String text = "₱" + String.format(Locale.ENGLISH, "%,d", abs / 100)
				+ (abs % 100 == 0 ? "" : String.format(Locale.ENGLISH, ".%02d", abs % 100));
		return centavos < 0 ? "-" + text : text;
	}

}
