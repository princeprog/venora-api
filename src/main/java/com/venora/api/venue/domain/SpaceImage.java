package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A public photo. {@code url} holds the private storage key; the API serves the bytes. */
@Entity
@Table(schema = "venue", name = "space_images")
public class SpaceImage extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID spaceId;

	@Column(name = "url", nullable = false, updatable = false)
	private String storageKey;

	@Column(nullable = false)
	private String altText;

	@Column(nullable = false)
	private int sortOrder;

	@Column(nullable = false, updatable = false)
	private String mimeType;

	protected SpaceImage() {
	}

	public SpaceImage(UUID businessId, UUID spaceId, String storageKey, String altText, int sortOrder, String mimeType) {
		this.businessId = businessId;
		this.spaceId = spaceId;
		this.storageKey = storageKey;
		this.altText = altText;
		this.sortOrder = sortOrder;
		this.mimeType = mimeType;
	}

	public void describe(String altText) {
		this.altText = altText;
	}

	public void moveTo(int sortOrder) {
		this.sortOrder = sortOrder;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public String getStorageKey() {
		return storageKey;
	}

	public String getAltText() {
		return altText;
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public String getMimeType() {
		return mimeType;
	}

}
