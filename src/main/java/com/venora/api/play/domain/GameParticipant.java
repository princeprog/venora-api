package com.venora.api.play.domain;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * A player on a game's roster or in its queue. One row per player and game: asking again after leaving reuses it.
 * An offered player holds a place until they answer or the offer runs out.
 */
@Entity
@Table(schema = "play", name = "game_participants")
public class GameParticipant extends BaseEntity {

	public enum State {

		REQUESTED, JOINED, WAITING, OFFERED, LEFT, REMOVED, DECLINED, LAPSED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	/** A place on the roster: joined, or held by a live offer. */
	public static final Set<State> HOLDS_PLACE = EnumSet.of(State.JOINED, State.OFFERED);

	/** Still in the game in some way. */
	public static final Set<State> ACTIVE = EnumSet.of(State.REQUESTED, State.JOINED, State.WAITING, State.OFFERED);

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID gameId;

	@Column(nullable = false, updatable = false)
	private UUID playerId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state;

	@Column(nullable = false)
	private Instant requestedAt;

	private Instant joinedAt;

	private Instant exitedAt;

	private String exitReason;

	private Boolean attended;

	@Column(nullable = false)
	private long shareDue;

	protected GameParticipant() {
	}

	public GameParticipant(UUID businessId, UUID gameId, UUID playerId) {
		this.businessId = businessId;
		this.gameId = gameId;
		this.playerId = playerId;
	}

	/** A new request (or a new one after leaving): it goes to the back of the queue. */
	public void request(State next, long shareDue, Instant now) {
		this.state = next;
		this.shareDue = shareDue;
		this.requestedAt = now;
		this.joinedAt = next == State.JOINED ? now : null;
		this.exitedAt = null;
		this.exitReason = null;
		this.attended = null;
	}

	public void join(Instant now) {
		state = State.JOINED;
		joinedAt = now;
	}

	public void queue() {
		state = State.WAITING;
	}

	public void offered() {
		state = State.OFFERED;
	}

	public void exit(State how, String reason, Instant now) {
		state = how;
		exitedAt = now;
		exitReason = reason;
	}

	public void attended(boolean attended) {
		this.attended = attended;
	}

	public boolean active() {
		return ACTIVE.contains(state);
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getGameId() {
		return gameId;
	}

	public UUID getPlayerId() {
		return playerId;
	}

	public State getState() {
		return state;
	}

	public Instant getRequestedAt() {
		return requestedAt;
	}

	public Instant getJoinedAt() {
		return joinedAt;
	}

	public Instant getExitedAt() {
		return exitedAt;
	}

	public String getExitReason() {
		return exitReason;
	}

	public Boolean getAttended() {
		return attended;
	}

	public long getShareDue() {
		return shareDue;
	}

}
