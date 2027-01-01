package com.venora.api.play.domain;

import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A Venora account's optional identity in Play. It grants nothing at any venue. */
@Entity
@Table(schema = "play", name = "player_profiles")
public class PlayerProfile extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID userId;

	@Column(nullable = false)
	private String displayName;

	private String skill;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false)
	private List<String> sports = List.of();

	private String homeCity;

	protected PlayerProfile() {
	}

	public PlayerProfile(UUID userId) {
		this.userId = userId;
	}

	public void update(String displayName, String skill, List<String> sports, String homeCity) {
		this.displayName = displayName;
		this.skill = skill;
		this.sports = List.copyOf(sports);
		this.homeCity = homeCity;
	}

	public UUID getUserId() {
		return userId;
	}

	public String getDisplayName() {
		return displayName;
	}

	public String getSkill() {
		return skill;
	}

	public List<String> getSports() {
		return sports;
	}

	public String getHomeCity() {
		return homeCity;
	}

}
