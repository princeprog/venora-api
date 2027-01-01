package com.venora.api.business.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A lead from the public demo form. It never grants access by itself. */
@Entity
@Table(schema = "business", name = "demo_requests")
public class DemoRequest extends BaseEntity {

	public enum Status {

		NEW, CONTACTED, CONVERTED, DECLINED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	private UUID convertedId;

	@Column(nullable = false)
	private String venueName;

	@Column(nullable = false)
	private String contactName;

	@Column(nullable = false)
	private String email;

	private String phone;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status = Status.NEW;

	private String note;

	private UUID decidedBy;

	private Instant decidedAt;

	private String declineReason;

	protected DemoRequest() {
	}

	public DemoRequest(String venueName, String contactName, String email, String phone, String note) {
		this.venueName = venueName.strip();
		this.contactName = contactName.strip();
		this.email = email.strip();
		this.phone = phone;
		this.note = note;
	}

	public boolean isOpen() {
		return status == Status.NEW || status == Status.CONTACTED;
	}

	public void markContacted(UUID adminId, Instant now) {
		status = Status.CONTACTED;
		decidedBy = adminId;
		decidedAt = now;
	}

	public void convert(UUID businessId, UUID adminId, Instant now) {
		status = Status.CONVERTED;
		convertedId = businessId;
		decidedBy = adminId;
		decidedAt = now;
	}

	public void decline(String reason, UUID adminId, Instant now) {
		status = Status.DECLINED;
		declineReason = reason.strip();
		decidedBy = adminId;
		decidedAt = now;
	}

	public UUID getConvertedId() {
		return convertedId;
	}

	public String getVenueName() {
		return venueName;
	}

	public String getContactName() {
		return contactName;
	}

	public String getEmail() {
		return email;
	}

	public String getPhone() {
		return phone;
	}

	public Status getStatus() {
		return status;
	}

	public String getNote() {
		return note;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

	public String getDeclineReason() {
		return declineReason;
	}

}
