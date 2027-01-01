package com.venora.api.play.domain;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * A public game on one confirmed booking. The organizer sets the places, level, joining rule, terms and each player's
 * share; the venue still manages one reservation. Draft until published; paused when the venue changes the time.
 */
@Entity
@Table(schema = "play", name = "games")
public class Game extends BaseEntity {

	public enum State {

		DRAFT, OPEN, PAUSED, CLOSED, CANCELED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	/** {@code approval}: the organizer accepts each request; {@code open}: the first players get the places. */
	public enum Joining {

		OPEN, APPROVAL;

		public String value() {
			return name().toLowerCase();
		}

		public static Joining of(String text) {
			for (Joining j : values()) {
				if (j.value().equals(text)) {
					return j;
				}
			}
			return null;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	@Column(nullable = false, updatable = false)
	private UUID organizerId;

	@Column(nullable = false)
	private String sport;

	@Column(nullable = false)
	private String level;

	@Column(name = "limit_count", nullable = false)
	private int limit;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false)
	private Map<String, Object> rules;

	@Column(nullable = false)
	private long share;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private SplitShare.Recipient recipient;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.DRAFT;

	private Instant publishedAt;

	private String stateReason;

	/** The booking's start, kept here so discovery can list games still ahead from an index. */
	@Column(nullable = false)
	private Instant startsAt;

	protected Game() {
	}

	public Game(UUID businessId, UUID reservationId, UUID organizerId, SplitShare.Recipient recipient,
			Instant startsAt) {
		this.businessId = businessId;
		this.reservationId = reservationId;
		this.organizerId = organizerId;
		this.recipient = recipient;
		this.startsAt = startsAt;
	}

	/** The venue moved the booking. */
	public void bookingStartsAt(Instant startsAt) {
		this.startsAt = startsAt;
	}

	public void describe(String sport, String level, int limit, Joining joining, String terms, String attendance,
			long share) {
		this.sport = sport;
		this.level = level;
		this.limit = limit;
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("joining", joining.value());
		r.put("text", terms);
		r.put("attendance", attendance);
		this.rules = r;
		this.share = share;
	}

	public void publish(Instant now) {
		if (state != State.DRAFT && state != State.PAUSED) {
			throw ApiException.conflict("invalid_state", "Only a draft or paused game can open for sign-ups.");
		}
		state = State.OPEN;
		stateReason = null;
		if (publishedAt == null) {
			publishedAt = now;
		}
	}

	public void pause(String reason) {
		if (state == State.OPEN) {
			state = State.PAUSED;
			stateReason = reason;
		}
	}

	public void close() {
		if (state == State.CANCELED) {
			throw ApiException.conflict("invalid_state", "This game is canceled.");
		}
		state = State.CLOSED;
	}

	public void cancel(String reason) {
		if (state == State.CANCELED) {
			throw ApiException.conflict("invalid_state", "This game is already canceled.");
		}
		state = State.CANCELED;
		stateReason = reason;
	}

	public boolean live() {
		return state == State.DRAFT || state == State.OPEN || state == State.PAUSED;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getOrganizerId() {
		return organizerId;
	}

	public String getSport() {
		return sport;
	}

	public String getLevel() {
		return level;
	}

	public int getLimit() {
		return limit;
	}

	public Joining getJoining() {
		return Joining.of(String.valueOf(rules.get("joining")));
	}

	public String getTerms() {
		Object text = rules.get("text");
		return text == null ? null : text.toString();
	}

	/** Instructions for accepted players only: where to meet, what to bring. */
	public String getAttendance() {
		Object text = rules.get("attendance");
		return text == null ? null : text.toString();
	}

	public long getShare() {
		return share;
	}

	public SplitShare.Recipient getRecipient() {
		return recipient;
	}

	public State getState() {
		return state;
	}

	public Instant getPublishedAt() {
		return publishedAt;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public String getStateReason() {
		return stateReason;
	}

}
