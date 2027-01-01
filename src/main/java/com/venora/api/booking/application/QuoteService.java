package com.venora.api.booking.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.booking.application.AvailabilityService.Window;
import com.venora.api.booking.application.BookingSpaces.Ctx;
import com.venora.api.booking.domain.Quote;
import com.venora.api.booking.domain.QuoteLine;
import com.venora.api.booking.domain.QuoteLineRepository;
import com.venora.api.booking.domain.QuoteRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.money.Money;
import com.venora.api.venue.application.ExtraService;
import com.venora.api.venue.application.ExtraService.ExtraView;
import com.venora.api.venue.application.PolicyService.PolicyView;
import com.venora.api.venue.application.PricingService;
import com.venora.api.venue.application.PricingService.PriceBreakdown;
import com.venora.api.venue.application.PricingService.PriceLine;

/**
 * Prices a space and time with extras. The quote stores every line and the booking terms, so a later rate or
 * policy change never alters what the guest agreed to.
 */
@Service
public class QuoteService {

	static final Duration VALID_FOR = Duration.ofMinutes(30);

	private final BookingSpaces spaces;

	private final AvailabilityService availability;

	private final PricingService pricing;

	private final ExtraService extras;

	private final SubscriptionService subscriptions;

	private final QuoteRepository quotes;

	private final QuoteLineRepository lines;

	private final Clock clock;

	QuoteService(BookingSpaces spaces, AvailabilityService availability, PricingService pricing, ExtraService extras,
			SubscriptionService subscriptions, QuoteRepository quotes, QuoteLineRepository lines, Clock clock) {
		this.spaces = spaces;
		this.availability = availability;
		this.pricing = pricing;
		this.extras = extras;
		this.subscriptions = subscriptions;
		this.quotes = quotes;
		this.lines = lines;
		this.clock = clock;
	}

	/** Public for published spaces; members may quote unpublished ones. 409 {@code slot_taken} with alternatives. */
	@Transactional
	public QuoteView create(QuoteInput in) {
		return create(spaces.load(in.spaceId()), in);
	}

	@Transactional
	QuoteView create(Ctx ctx, QuoteInput in) {
		return create(ctx, in, null);
	}

	/** {@code moving} is a booking whose own time does not count as taken (a guest asking to shift it). */
	@Transactional
	QuoteView create(Ctx ctx, QuoteInput in, UUID moving) {
		subscriptions.requireNewWorkAllowed(ctx.businessId());
		PolicyView policy = availability.policyFor(ctx, in.date());
		Window w = availability.window(ctx, policy, in.date(), in.start(), in.durationMin());
		boolean free = moving == null
				? availability.isFree(ctx.space().resourceIds(), w.startsAt(), w.blockedUntil())
				: availability.isFreeExcept(ctx.space().resourceIds(), w.startsAt(), w.blockedUntil(), moving);
		if (!free) {
			throw availability.slotTaken(ctx, in.date(), w.fromMinute(), in.durationMin());
		}
		ZoneId zone = ctx.zone();
		PriceBreakdown price = pricing.price(ctx.space().id(), zone, w.startsAt(), w.endsAt());
		List<Draft> drafts = new ArrayList<>();
		for (PriceLine line : price.lines()) {
			drafts.add(new Draft(QuoteLine.Kind.RENTAL, line.ruleId(), null, line.label(),
					BigDecimal.valueOf(line.minutes()).divide(BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP),
					line.hourlyRate(), line.amount(), true, line.startsAt(), line.endsAt()));
		}
		drafts.addAll(extraLines(ctx, in.extras()));
		long total = drafts.stream().mapToLong(Draft::amount).sum();
		long eligible = drafts.stream().filter(Draft::depositEligible).mapToLong(Draft::amount).sum();
		long deposit = Math.min(total, Money.percent(Math.max(eligible, 0), policy.depositBps()));
		Instant now = clock.instant();
		Quote quote = quotes.save(new Quote(ctx.businessId(), ctx.branch().id(), ctx.space().id(), policy.id(),
				w.startsAt(), w.endsAt(), now.plus(VALID_FOR), total, deposit, terms(policy)));
		List<QuoteLine> saved = new ArrayList<>();
		for (int i = 0; i < drafts.size(); i++) {
			Draft d = drafts.get(i);
			saved.add(new QuoteLine(ctx.businessId(), quote.getId(), d.kind(), d.ruleId(), d.serviceId(), d.label(),
					d.quantity(), d.unitPrice(), d.amount(), d.depositEligible(), d.startsAt(), d.endsAt(), i));
		}
		lines.saveAll(saved);
		return view(ctx, quote, saved);
	}

	@Transactional(readOnly = true)
	public QuoteView get(UUID quoteId) {
		Quote quote = quotes.findById(quoteId).orElseThrow(() -> ApiException.notFound("Quote"));
		Ctx ctx = spaces.load(quote.getSpaceId());
		return view(ctx, quote, lines.findByQuoteIdOrderBySortOrder(quoteId));
	}

	private List<Draft> extraLines(Ctx ctx, List<ExtraChoice> choices) {
		if (choices == null || choices.isEmpty()) {
			return List.of();
		}
		Map<UUID, ExtraView> found = extras.findAll(ctx.businessId(),
				choices.stream().map(ExtraChoice::serviceId).toList());
		List<Draft> result = new ArrayList<>();
		for (ExtraChoice choice : choices) {
			ExtraView extra = found.get(choice.serviceId());
			if (extra == null || !extra.active() || !extra.branchId().equals(ctx.branch().id())) {
				throw ApiException.invalidField("extras", "Choose extras offered at this branch.");
			}
			if (choice.quantity() < 1 || choice.quantity() > 50) {
				throw ApiException.invalidField("extras", "Choose 1 to 50 of each extra.");
			}
			if (extra.stockOnHand() != null && extra.stockOnHand() < choice.quantity()) {
				throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "out_of_stock",
						extra.stockOnHand() == 0 ? extra.name() + " is sold out."
								: "Only " + extra.stockOnHand() + " of " + extra.name() + " left.",
						Map.of("name", extra.name(), "onHand", extra.stockOnHand()));
			}
			result.add(new Draft(QuoteLine.Kind.EXTRA, null, extra.id(), extra.name(),
					BigDecimal.valueOf(choice.quantity()), extra.price(), extra.price() * choice.quantity(),
					extra.depositEligible(), null, null));
		}
		return result;
	}

	static Map<String, Object> terms(PolicyView p) {
		Map<String, Object> terms = new LinkedHashMap<>();
		terms.put("policyId", p.id().toString());
		terms.put("version", p.version());
		terms.put("intervalMin", p.intervalMin());
		terms.put("minDurationMin", p.minDurationMin());
		terms.put("maxDurationMin", p.maxDurationMin());
		terms.put("noticeMin", p.noticeMin());
		terms.put("bufferMin", p.bufferMin());
		terms.put("holdMin", p.holdMin());
		terms.put("graceMin", p.graceMin());
		terms.put("depositBps", p.depositBps());
		terms.put("cancelMin", p.cancelMin());
		terms.put("terms", p.terms() == null ? Map.of() : p.terms());
		return terms;
	}

	QuoteView view(Ctx ctx, Quote q, List<QuoteLine> quoteLines) {
		ZoneId zone = ctx.zone();
		var start = q.getStartsAt().atZone(zone);
		var end = q.getEndsAt().atZone(zone);
		List<LineView> lineViews = quoteLines.stream()
			.map(l -> new LineView(l.getKind().name().toLowerCase(), l.getLabel(), l.getQuantity(), l.getUnitPrice(),
					l.getAmount(), l.isDepositEligible(),
					l.getStartsAt() == null ? null : l.getStartsAt().atZone(zone).toLocalTime(),
					l.getEndsAt() == null ? null : l.getEndsAt().atZone(zone).toLocalTime()))
			.toList();
		@SuppressWarnings("unchecked")
		Map<String, Object> text = (Map<String, Object>) q.getTerms().getOrDefault("terms", Map.of());
		return new QuoteView(q.getId(), ctx.space().id(), ctx.space().name(), ctx.branch().id(), ctx.branch().name(),
				ctx.branch().timeZone(), start.toLocalDate(), start.toLocalTime(), endTime(start, end),
				(int) Duration.between(q.getStartsAt(), q.getEndsAt()).toMinutes(), q.getStartsAt(), q.getEndsAt(),
				lineViews, q.getTotal(), q.getDeposit(), q.getTotal() - q.getDeposit(), q.getCurrency(),
				q.getExpiresAt(), q.termInt("holdMin"), q.termInt("cancelMin"), text);
	}

	static LocalTime endTime(java.time.ZonedDateTime start, java.time.ZonedDateTime end) {
		return end.toLocalDate().isAfter(start.toLocalDate()) && end.toLocalTime().equals(LocalTime.MIDNIGHT)
				? LocalTime.MAX : end.toLocalTime();
	}

	private record Draft(QuoteLine.Kind kind, UUID ruleId, UUID serviceId, String label, BigDecimal quantity,
			long unitPrice, long amount, boolean depositEligible, Instant startsAt, Instant endsAt) {
	}

	public record ExtraChoice(UUID serviceId, int quantity) {
	}

	public record QuoteInput(UUID spaceId, LocalDate date, LocalTime start, int durationMin, List<ExtraChoice> extras) {
	}

	/** @param unitPrice centavos per hour for rental lines, per unit for extras */
	public record LineView(String kind, String label, BigDecimal quantity, long unitPrice, long amount,
			boolean depositEligible, LocalTime start, LocalTime end) {
	}

	/** Amounts in centavos; {@code balance} is what remains after the deposit. */
	public record QuoteView(UUID id, UUID spaceId, String spaceName, UUID branchId, String branchName, String timeZone,
			LocalDate date, LocalTime start, LocalTime end, int durationMin, Instant startsAt, Instant endsAt,
			List<LineView> lines, long total, long deposit, long balance, String currency, Instant expiresAt,
			int holdMin, int cancelMin, Map<String, Object> terms) {
	}

}
