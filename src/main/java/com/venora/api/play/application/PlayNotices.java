package com.venora.api.play.application;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.venora.api.config.VenoraProperties;
import com.venora.api.identity.application.AccountService;
import com.venora.api.play.domain.Game;
import com.venora.api.play.domain.GameParticipant;
import com.venora.api.play.domain.PlayerProfile;
import com.venora.api.platform.application.Outbox;

/**
 * Messages to players, written to the outbox with the change they announce. They go to the player's account email;
 * the venue's customer records are never used.
 */
@Component
class PlayNotices {

	private final Outbox outbox;

	private final AccountService accounts;

	private final PlayerProfileService profiles;

	private final VenoraProperties properties;

	PlayNotices(Outbox outbox, AccountService accounts, PlayerProfileService profiles, VenoraProperties properties) {
		this.outbox = outbox;
		this.accounts = accounts;
		this.profiles = profiles;
		this.properties = properties;
	}

	void tell(Game game, PlayPlaces.Place place, GameParticipant p, String topic, Map<String, Object> extra) {
		tell(game, place, List.of(p), topic, extra);
	}

	/** One message per player, each to their own address. */
	void tell(Game game, PlayPlaces.Place place, Collection<GameParticipant> players, String topic,
			Map<String, Object> extra) {
		if (players.isEmpty() || place == null) {
			return;
		}
		Map<UUID, PlayerProfile> byId = profiles.byIds(players.stream().map(GameParticipant::getPlayerId).toList());
		var emails = accounts.summaries(byId.values().stream().map(PlayerProfile::getUserId).toList());
		for (GameParticipant p : players) {
			PlayerProfile profile = byId.get(p.getPlayerId());
			var account = profile == null ? null : emails.get(profile.getUserId());
			if (account == null || !account.active()) {
				continue;
			}
			Map<String, Object> payload = new HashMap<>();
			payload.put("gameId", game.getId().toString());
			payload.put("participantId", p.getId().toString());
			payload.put("email", account.email());
			payload.put("customerName", profile.getDisplayName());
			payload.put("businessName", place.venueName());
			payload.put("branchName", place.branchName());
			payload.put("branchAddress", place.address() == null ? "" : place.address());
			payload.put("spaceName", place.spaceName());
			payload.put("sport", game.getSport());
			payload.put("timeZone", place.timeZone());
			payload.put("startsAt", place.booking().startsAt().toString());
			payload.put("endsAt", place.booking().endsAt().toString());
			payload.put("link", properties.web().baseUrl() + "/play/games/" + game.getId());
			payload.putAll(extra);
			outbox.add(game.getBusinessId(), topic, payload);
		}
	}

}
