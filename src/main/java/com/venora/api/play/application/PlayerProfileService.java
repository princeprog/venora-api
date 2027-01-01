package com.venora.api.play.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.play.domain.PlayerProfile;
import com.venora.api.play.domain.PlayerProfileRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/** A Venora account's optional Play identity. Having one grants nothing at any venue. */
@Service
public class PlayerProfileService {

	static final Set<String> SKILLS = Set.of("beginner", "intermediate", "advanced");

	private static final int MAX_SPORTS = 10;

	private final PlayerProfileRepository profiles;

	PlayerProfileService(PlayerProfileRepository profiles) {
		this.profiles = profiles;
	}

	@Transactional(readOnly = true)
	public ProfileView mine() {
		return profiles.findByUserId(CurrentUser.id())
			.map(PlayerProfileService::view)
			.orElseThrow(() -> ApiException.notFound("Player profile"));
	}

	/** Creates or updates the signed-in person's profile. */
	@Transactional
	public ProfileView save(ProfileInput in) {
		UUID userId = CurrentUser.id();
		String name = in.displayName() == null ? "" : in.displayName().strip();
		if (name.isEmpty() || name.length() > 60) {
			throw ApiException.invalidField("displayName", "Enter the name other players see (up to 60 characters).");
		}
		String skill = blankToNull(in.skill());
		if (skill != null && !SKILLS.contains(skill)) {
			throw ApiException.invalidField("skill", "Choose beginner, intermediate or advanced.");
		}
		List<String> sports = new ArrayList<>();
		for (String sport : in.sports() == null ? List.<String>of() : in.sports()) {
			String s = sport == null ? "" : sport.strip();
			if (s.isEmpty() || s.length() > 40) {
				throw ApiException.invalidField("sports", "Name each sport (up to 40 characters).");
			}
			if (sports.stream().noneMatch(s::equalsIgnoreCase)) {
				sports.add(s);
			}
		}
		if (sports.size() > MAX_SPORTS) {
			throw ApiException.invalidField("sports", "List up to " + MAX_SPORTS + " sports.");
		}
		String city = blankToNull(in.homeCity());
		if (city != null && city.length() > 80) {
			throw ApiException.invalidField("homeCity", "Keep the city under 80 characters.");
		}
		PlayerProfile profile = profiles.findByUserId(userId).orElseGet(() -> new PlayerProfile(userId));
		profile.update(name, skill, sports, city);
		return view(profiles.save(profile));
	}

	/** The signed-in person's profile; Play actions need one. */
	PlayerProfile require() {
		return profiles.findByUserId(CurrentUser.id())
			.orElseThrow(() -> ApiException.conflict("profile_required", "Create your player profile first."));
	}

	/** The signed-in person's profile, if they are signed in and have one. */
	java.util.Optional<PlayerProfile> current() {
		return CurrentUser.findId().flatMap(profiles::findByUserId);
	}

	Map<UUID, PlayerProfile> byIds(Collection<UUID> ids) {
		return ids.isEmpty() ? Map.of()
				: profiles.findAllById(Set.copyOf(ids))
					.stream()
					.collect(Collectors.toMap(PlayerProfile::getId, Function.identity()));
	}

	PlayerProfile get(UUID id) {
		return profiles.findById(id).orElseThrow(() -> ApiException.notFound("Player profile"));
	}

	static ProfileView view(PlayerProfile p) {
		return new ProfileView(p.getId(), p.getDisplayName(), p.getSkill(), p.getSports(), p.getHomeCity());
	}

	private static String blankToNull(String text) {
		return text == null || text.isBlank() ? null : text.strip();
	}

	/** {@code skill}: beginner, intermediate or advanced, or null. */
	public record ProfileInput(String displayName, String skill, List<String> sports, String homeCity) {
	}

	public record ProfileView(UUID id, String displayName, String skill, List<String> sports, String homeCity) {
	}

}
