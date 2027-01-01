package com.venora.api.business.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A venue company. Pending until the platform admin approves its first owner. */
@Entity
@Table(schema = "business", name = "businesses")
public class Business extends BaseEntity {

	public enum State {

		PENDING, ACTIVE, ARCHIVED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	public enum Cycle {

		MONTHLY;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID createdBy;

	@Column(nullable = false, updatable = false)
	private UUID initialPlanId;

	@Column(nullable = false)
	private String name;

	@Column(nullable = false)
	private String slug;

	@Column(nullable = false)
	private String type;

	@Column(nullable = false)
	private String ownerEmail;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Cycle cycle;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.PENDING;

	private String logoUrl;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false)
	private Map<String, Object> contact = Map.of();

	@JdbcTypeCode(SqlTypes.JSON)
	private Map<String, Object> paymentInstructions;

	private Instant activatedAt;

	private Instant publishedAt;

	private String brandColor;

	private String welcomeText;

	private String logoKey;

	private String logoType;

	protected Business() {
	}

	public Business(UUID createdBy, UUID initialPlanId, String name, String slug, String type, String ownerEmail,
			Cycle cycle) {
		this.createdBy = createdBy;
		this.initialPlanId = initialPlanId;
		this.name = name.strip();
		this.slug = slug;
		this.type = type.strip();
		this.ownerEmail = ownerEmail.strip();
		this.cycle = cycle;
	}

	/** Sets activated_at once. Returns true only the first time. */
	public boolean activate(Instant now) {
		if (activatedAt != null) {
			return false;
		}
		state = State.ACTIVE;
		activatedAt = now;
		return true;
	}

	public void updateProfile(String name, String type, Map<String, Object> contact,
			Map<String, Object> paymentInstructions, String logoUrl) {
		this.name = name.strip();
		this.type = type.strip();
		this.contact = contact == null ? Map.of() : contact;
		this.paymentInstructions = paymentInstructions;
		this.logoUrl = logoUrl;
	}

	public void brand(String brandColor, String welcomeText) {
		this.brandColor = brandColor;
		this.welcomeText = welcomeText;
	}

	/** An uploaded logo in storage, or none. Returns the previous key so its file can be removed. */
	public String replaceLogo(String key, String type) {
		String previous = logoKey;
		this.logoKey = key;
		this.logoType = type;
		return previous;
	}

	public String getBrandColor() {
		return brandColor;
	}

	public String getWelcomeText() {
		return welcomeText;
	}

	public String getLogoKey() {
		return logoKey;
	}

	public String getLogoType() {
		return logoType;
	}

	public void publish(Instant now) {
		if (publishedAt == null) {
			publishedAt = now;
		}
	}

	public void unpublish() {
		publishedAt = null;
	}

	public void archive() {
		state = State.ARCHIVED;
		publishedAt = null;
	}

	public UUID getCreatedBy() {
		return createdBy;
	}

	public UUID getInitialPlanId() {
		return initialPlanId;
	}

	public String getName() {
		return name;
	}

	public String getSlug() {
		return slug;
	}

	public String getType() {
		return type;
	}

	public String getOwnerEmail() {
		return ownerEmail;
	}

	public Cycle getCycle() {
		return cycle;
	}

	public State getState() {
		return state;
	}

	public String getLogoUrl() {
		return logoUrl;
	}

	public Map<String, Object> getContact() {
		return contact;
	}

	public Map<String, Object> getPaymentInstructions() {
		return paymentInstructions;
	}

	public Instant getActivatedAt() {
		return activatedAt;
	}

	public Instant getPublishedAt() {
		return publishedAt;
	}

}
