package com.venora.api.business.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A physical location. Venue rules apply in its time zone. */
@Entity
@Table(schema = "business", name = "branches")
public class Branch extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false)
	private String name;

	@Column(nullable = false)
	private String address;

	@Column(nullable = false)
	private String timeZone;

	private String phone;

	@Column(nullable = false)
	private boolean active = true;

	protected Branch() {
	}

	public Branch(UUID businessId, String name, String address, String timeZone, String phone) {
		this.businessId = businessId;
		update(name, address, timeZone, phone);
	}

	public void update(String name, String address, String timeZone, String phone) {
		this.name = name.strip();
		this.address = address.strip();
		this.timeZone = timeZone;
		this.phone = phone == null || phone.isBlank() ? null : phone.strip();
	}

	public void setActive(boolean active) {
		this.active = active;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public String getName() {
		return name;
	}

	public String getAddress() {
		return address;
	}

	public String getTimeZone() {
		return timeZone;
	}

	public String getPhone() {
		return phone;
	}

	public boolean isActive() {
		return active;
	}

}
