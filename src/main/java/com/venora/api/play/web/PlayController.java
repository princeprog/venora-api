package com.venora.api.play.web;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.play.application.ContributionReturnService;
import com.venora.api.play.application.ContributionReturnService.StaffReturnView;
import com.venora.api.play.application.GamePayments;
import com.venora.api.play.application.GameService;
import com.venora.api.play.application.GameService.GameCard;
import com.venora.api.play.application.GameService.GameInput;
import com.venora.api.play.application.GameService.GameView;
import com.venora.api.play.application.GameService.MyGames;
import com.venora.api.play.application.PlayerProfileService;
import com.venora.api.play.application.PlayerProfileService.ProfileInput;
import com.venora.api.play.application.PlayerProfileService.ProfileView;
import com.venora.api.play.application.RosterService;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.ratelimit.RateLimiter;
import com.venora.api.shared.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Venora Play. Anyone can browse open games; a signed-in player with a profile asks for a place and pays their
 * share; the organizer runs the game from their booking. Staff see only returns of money paid to the venue.
 */
@Tag(name = "Venora Play")
@RestController
@RequestMapping("/api/v1")
class PlayController {

	private final PlayerProfileService profiles;

	private final GameService games;

	private final RosterService roster;

	private final GamePayments payments;

	private final ContributionReturnService returns;

	private final RateLimiter limiter;

	PlayController(PlayerProfileService profiles, GameService games, RosterService roster, GamePayments payments,
			ContributionReturnService returns, RateLimiter limiter) {
		this.profiles = profiles;
		this.games = games;
		this.roster = roster;
		this.payments = payments;
		this.returns = returns;
		this.limiter = limiter;
	}

	// ----- Profile

	@GetMapping("/play/profile")
	ProfileView profile() {
		return profiles.mine();
	}

	@PutMapping("/play/profile")
	ProfileView saveProfile(@RequestBody ProfileInput body) {
		return profiles.save(body);
	}

	// ----- Games

	/** Open games still ahead, soonest first; {@code date} is the day in the venue's time zone. */
	@GetMapping("/play/games")
	List<GameCard> discover(@RequestParam(required = false) String sport,
			@RequestParam(required = false) LocalDate date) {
		return games.discover(sport, date);
	}

	@GetMapping("/play/games/{id}")
	GameView game(@PathVariable UUID id) {
		return games.view(id);
	}

	@GetMapping("/play/me/games")
	MyGames mine() {
		CurrentUser.require();
		return games.mine();
	}

	@PostMapping("/play/games")
	@ResponseStatus(HttpStatus.CREATED)
	GameView create(@RequestBody GameInput body) {
		limiter.check("play-game:" + CurrentUser.id(), 20, Duration.ofHours(1));
		return games.create(body);
	}

	@PatchMapping("/play/games/{id}")
	GameView update(@PathVariable UUID id, @RequestBody GameInput body) {
		return games.update(id, body);
	}

	@PostMapping("/play/games/{id}/publish")
	GameView publish(@PathVariable UUID id) {
		return games.publish(id);
	}

	@PostMapping("/play/games/{id}/pause")
	GameView pause(@PathVariable UUID id, @RequestBody(required = false) ReasonBody body) {
		return games.pause(id, body == null ? null : body.reason());
	}

	@PostMapping("/play/games/{id}/close")
	GameView close(@PathVariable UUID id) {
		return games.close(id);
	}

	@PostMapping("/play/games/{id}/cancel")
	GameView cancel(@PathVariable UUID id, @RequestBody ReasonBody body) {
		return games.cancel(id, body.reason());
	}

	// ----- Roster

	@PostMapping("/play/games/{id}/join")
	GameView join(@PathVariable UUID id) {
		limiter.check("play-join:" + CurrentUser.id(), 30, Duration.ofHours(1));
		roster.join(id);
		return games.view(id);
	}

	@PostMapping("/play/games/{id}/leave")
	GameView leave(@PathVariable UUID id, @RequestBody(required = false) ReasonBody body) {
		roster.leave(id, body == null ? null : body.reason());
		return games.view(id);
	}

	@PostMapping("/play/games/{id}/participants/{participantId}/approve")
	GameView approve(@PathVariable UUID id, @PathVariable UUID participantId) {
		roster.approve(id, participantId);
		return games.view(id);
	}

	@PostMapping("/play/games/{id}/participants/{participantId}/decline")
	GameView decline(@PathVariable UUID id, @PathVariable UUID participantId,
			@RequestBody(required = false) ReasonBody body) {
		roster.decline(id, participantId, body == null ? null : body.reason());
		return games.view(id);
	}

	@PostMapping("/play/games/{id}/participants/{participantId}/remove")
	GameView remove(@PathVariable UUID id, @PathVariable UUID participantId, @RequestBody ReasonBody body) {
		roster.remove(id, participantId, body.reason());
		return games.view(id);
	}

	@PostMapping("/play/games/{id}/participants/{participantId}/attendance")
	GameView attendance(@PathVariable UUID id, @PathVariable UUID participantId,
			@RequestBody AttendanceBody body) {
		roster.attendance(id, participantId, Boolean.TRUE.equals(body.attended()));
		return games.view(id);
	}

	@PostMapping("/play/offers/{offerId}/accept")
	GameView acceptOffer(@PathVariable UUID offerId) {
		return games.view(roster.acceptOffer(offerId));
	}

	@PostMapping("/play/offers/{offerId}/decline")
	GameView declineOffer(@PathVariable UUID offerId) {
		return games.view(roster.declineOffer(offerId));
	}

	// ----- Shares

	/** The player's transfer proof for their venue share; the amount is the share's. */
	@PostMapping(path = "/play/games/{id}/shares/{shareId}/proof", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	GameView proof(@PathVariable UUID id, @PathVariable UUID shareId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@RequestParam String method, @RequestParam String reference, @RequestPart MultipartFile file) {
		limiter.check("play-proof:" + CurrentUser.id(), 20, Duration.ofHours(1));
		payments.proof(id, shareId, method, reference, file, requestKey);
		return games.view(id);
	}

	/** The player reports paying the organizer. */
	@PostMapping("/play/games/{id}/shares/{shareId}/sent")
	GameView sent(@PathVariable UUID id, @PathVariable UUID shareId, @RequestBody ReferenceBody body) {
		payments.sent(id, shareId, body.reference());
		return games.view(id);
	}

	/** The organizer received a player's share. */
	@PostMapping("/play/games/{id}/shares/{shareId}/received")
	GameView received(@PathVariable UUID id, @PathVariable UUID shareId,
			@RequestBody(required = false) ReferenceBody body) {
		payments.received(id, shareId, body == null ? null : body.reference());
		return games.view(id);
	}

	// ----- Returns

	@PostMapping("/play/games/{id}/returns")
	@ResponseStatus(HttpStatus.CREATED)
	GameView requestReturn(@PathVariable UUID id, @RequestBody ReturnBody body) {
		returns.request(id, body.contributionId(), body.reason());
		return games.view(id);
	}

	@PostMapping("/play/returns/{returnId}/complete")
	GameView completeReturn(@PathVariable UUID returnId, @RequestBody(required = false) ReferenceBody body) {
		return games.view(returns.completeByOrganizer(returnId, body == null ? null : body.reference()));
	}

	@PostMapping("/play/returns/{returnId}/decline")
	GameView declineReturn(@PathVariable UUID returnId, @RequestBody NoteBody body) {
		return games.view(returns.declineByOrganizer(returnId, body.note()));
	}

	@GetMapping("/businesses/{businessId}/play/returns")
	List<StaffReturnView> staffReturns(@PathVariable UUID businessId,
			@RequestParam(required = false) String status) {
		return returns.list(businessId, status);
	}

	/** Opens a venue refund of the player's payment; the return completes when it is paid out. */
	@PostMapping("/businesses/{businessId}/play/returns/{returnId}/refund")
	StaffReturnView refund(@PathVariable UUID businessId, @PathVariable UUID returnId,
			@RequestHeader(name = RequestKeys.HEADER, required = false) String requestKey,
			@RequestBody(required = false) RecipientBody body) {
		return returns.refund(businessId, returnId, body == null ? null : body.recipientRef(), requestKey);
	}

	@PostMapping("/businesses/{businessId}/play/returns/{returnId}/decline")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void staffDecline(@PathVariable UUID businessId, @PathVariable UUID returnId, @RequestBody NoteBody body) {
		returns.declineByStaff(businessId, returnId, body.note());
	}

	record ReasonBody(String reason) {
	}

	record NoteBody(String note) {
	}

	record ReferenceBody(String reference) {
	}

	record RecipientBody(String recipientRef) {
	}

	record AttendanceBody(Boolean attended) {
	}

	record ReturnBody(UUID contributionId, String reason) {
	}

}
