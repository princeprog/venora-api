package com.venora.api.venue.application;

import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.billing.application.PlanLimits;
import com.venora.api.billing.application.SubscriptionService;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.storage.FileStorage;
import com.venora.api.shared.storage.UploadedFiles;

/**
 * The booking page's look. A logo comes with every plan; a brand color and welcome text are custom branding
 * (Business plan). After a downgrade the saved branding is kept but no longer shown, and shows again after an
 * upgrade. Only the owner (all branches, {@code venue.manage}) changes it.
 */
@Service
public class BrandingService {

	static final long MAX_LOGO_BYTES = 2L * 1024 * 1024;

	/** WCAG AA for normal text: white text on the brand color needs at least 4.5:1. */
	static final double MIN_CONTRAST = 4.5;

	private final BusinessService businesses;

	private final SubscriptionService subscriptions;

	private final BusinessAccess access;

	private final FileStorage storage;

	BrandingService(BusinessService businesses, SubscriptionService subscriptions, BusinessAccess access,
			FileStorage storage) {
		this.businesses = businesses;
		this.subscriptions = subscriptions;
		this.access = access;
		this.storage = storage;
	}

	@Transactional(readOnly = true)
	public BrandingView get(UUID businessId) {
		access.requireRead(businessId, Permissions.VENUE_MANAGE);
		return view(businesses.get(businessId));
	}

	@Transactional
	public BrandingView update(UUID businessId, String brandColor, String welcomeText) {
		requireOwner(businessId);
		if (!allowed(businessId)) {
			throw ApiException.conflict("plan_feature_required", "Custom branding comes with the Business plan.");
		}
		String color = brandColor == null || brandColor.isBlank() ? null : brandColor.strip().toLowerCase(Locale.ROOT);
		if (color != null) {
			if (!color.matches("#[0-9a-f]{6}")) {
				throw ApiException.invalidField("brandColor", "Use a color like #1d4ed8.");
			}
			double contrast = contrastWithWhite(color);
			if (contrast < MIN_CONTRAST) {
				throw ApiException.invalidField("brandColor", String.format(Locale.ROOT,
						"White text on this color is hard to read (%.1f:1). Choose a darker color (4.5:1 or more).",
						contrast));
			}
		}
		String welcome = welcomeText == null || welcomeText.isBlank() ? null : welcomeText.strip();
		if (welcome != null && welcome.length() > 280) {
			throw ApiException.invalidField("welcomeText", "Keep the welcome text to 280 characters.");
		}
		return view(businesses.applyBranding(businessId, color, welcome));
	}

	@Transactional
	public BrandingView uploadLogo(UUID businessId, MultipartFile file) {
		requireOwner(businessId);
		UploadedFiles.Checked checked = UploadedFiles.check(file, UploadedFiles.IMAGES, MAX_LOGO_BYTES, "file");
		String key = "logos/" + businessId + "/" + UUID.randomUUID() + "." + checked.extension();
		storage.write(key, checked.bytes());
		String previous = businesses.replaceLogo(businessId, key, checked.mimeType());
		deleteAfterCommit(previous);
		return view(businesses.get(businessId));
	}

	@Transactional
	public BrandingView removeLogo(UUID businessId) {
		requireOwner(businessId);
		deleteAfterCommit(businesses.replaceLogo(businessId, null, null));
		return view(businesses.get(businessId));
	}

	/**
	 * The uploaded logo. Public once the booking page is published; before that, only members of the business can
	 * see it.
	 */
	@Transactional(readOnly = true)
	public LogoContent logo(String slug) {
		BusinessView business = businesses.findBySlug(slug).orElseThrow(() -> ApiException.notFound("Logo"));
		boolean isPublic = business.active() && business.publishedAt() != null;
		if (!isPublic) {
			access.requireRead(business.id(), Permissions.CALENDAR_VIEW);
		}
		BusinessService.LogoFile file = businesses.logoFile(business.id())
			.orElseThrow(() -> ApiException.notFound("Logo"));
		return new LogoContent(storage.read(file.key()), file.mimeType(), isPublic);
	}

	/** What the public booking page shows: the brand color and welcome text only while the plan includes them. */
	@Transactional(readOnly = true)
	public PublicBranding forPublicPage(BusinessView business) {
		if (!allowed(business.id()) || (business.brandColor() == null && business.welcomeText() == null)) {
			return null;
		}
		return new PublicBranding(business.brandColor(), business.welcomeText());
	}

	/** The contrast of white text on {@code #rrggbb}, by WCAG relative luminance. */
	static double contrastWithWhite(String hex) {
		double l = 0.2126 * channel(hex, 1) + 0.7152 * channel(hex, 3) + 0.0722 * channel(hex, 5);
		return 1.05 / (l + 0.05);
	}

	private static double channel(String hex, int at) {
		double c = Integer.parseInt(hex.substring(at, at + 2), 16) / 255.0;
		return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
	}

	private boolean allowed(UUID businessId) {
		return subscriptions.current(businessId)
			.filter(s -> s.limits() != null && s.limits().allows(PlanLimits.CUSTOM_BRANDING))
			.isPresent();
	}

	private void requireOwner(UUID businessId) {
		if (!access.require(businessId, Permissions.VENUE_MANAGE).allBranches()) {
			throw ApiException.forbidden("Only the owner can change the booking page's look.");
		}
	}

	/** The old file goes only once the change is saved, so a rollback never leaves the business without its logo. */
	private void deleteAfterCommit(String key) {
		if (key == null) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				try {
					storage.delete(key);
				}
				catch (RuntimeException ignored) {
					// A leftover file is harmless; the business no longer points to it.
				}
			}
		});
	}

	private BrandingView view(BusinessView b) {
		return new BrandingView(b.brandColor(), b.welcomeText(), b.uploadedLogoUrl(), b.logoUrl(), allowed(b.id()));
	}

	/**
	 * {@code logoUrl}: the uploaded logo; {@code profileLogoUrl}: a link set in the profile, shown when nothing was
	 * uploaded. {@code customAllowed}: the plan includes custom branding (color and welcome text).
	 */
	public record BrandingView(String brandColor, String welcomeText, String logoUrl, String profileLogoUrl,
			boolean customAllowed) {
	}

	public record PublicBranding(String brandColor, String welcomeText) {
	}

	public record LogoContent(byte[] bytes, String mimeType, boolean isPublic) {
	}

}
