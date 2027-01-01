package com.venora.api.play.application;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.play.domain.Contribution;
import com.venora.api.play.domain.ContributionRepository;
import com.venora.api.play.domain.Game;
import com.venora.api.play.domain.GameParticipant;
import com.venora.api.play.domain.GameParticipantRepository;
import com.venora.api.play.domain.PlayerProfile;
import com.venora.api.play.domain.SplitShare;
import com.venora.api.play.domain.SplitShareRepository;
import com.venora.api.shared.error.ApiException;

/**
 * Paying a game share. A venue share's proof goes to the venue's proof queue and, once staff verify it, is one
 * payment of the booking. An organizer share is paid to the organizer: the player reports the reference and the
 * organizer confirms it; that money never changes what the venue is owed.
 */
@Service
public class GamePayments {

	private final SplitShareRepository shares;

	private final ContributionRepository contributions;

	private final GameParticipantRepository participants;

	private final PlayerProfileService profiles;

	private final RosterService roster;

	private final SplitService splits;

	GamePayments(SplitShareRepository shares, ContributionRepository contributions,
			GameParticipantRepository participants, PlayerProfileService profiles, RosterService roster,
			SplitService splits) {
		this.shares = shares;
		this.contributions = contributions;
		this.participants = participants;
		this.profiles = profiles;
		this.roster = roster;
		this.splits = splits;
	}

	/** The player's transfer proof for their venue share. Idempotent by request key. */
	@Transactional
	public void proof(UUID gameId, UUID shareId, String method, String reference, MultipartFile file,
			String requestKey) {
		PlayerProfile me = profiles.require();
		SplitShare share = ownShare(gameId, shareId, me);
		splits.venueProof(share, new SplitService.ShareProof(me.getDisplayName(), method, reference), file,
				requestKey, me.getDisplayName());
	}

	/** The player says they paid the organizer, with the reference; one report waits at a time. */
	@Transactional
	public void sent(UUID gameId, UUID shareId, String reference) {
		PlayerProfile me = profiles.require();
		SplitShare share = ownShare(gameId, shareId, me);
		if (share.getRecipient() != SplitShare.Recipient.ORGANIZER) {
			throw ApiException.conflict("venue_share", "Send a proof to the venue for this share.");
		}
		if (share.getState() != SplitShare.State.OPEN) {
			throw ApiException.conflict("share_closed", "This share is already " + share.getState().value() + ".");
		}
		String ref = reference == null ? "" : reference.strip();
		if (ref.isEmpty() || ref.length() > 100) {
			throw ApiException.invalidField("reference", "Enter the payment reference.");
		}
		if (contributions.existsByShareIdAndState(share.getId(), Contribution.State.SUBMITTED)) {
			throw ApiException.conflict("share_under_review",
					"Your last payment is waiting for the organizer to confirm it.");
		}
		contributions.save(Contribution.sentToOrganizer(share, me.getDisplayName(), ref));
	}

	/** The organizer received a player's share. */
	@Transactional
	public void received(UUID gameId, UUID shareId, String reference) {
		PlayerProfile me = profiles.require();
		Game game = roster.organizerLock(gameId);
		SplitShare share = shares.lockById(shareId)
			.filter(s -> s.getParticipantId() != null)
			.orElseThrow(() -> ApiException.notFound("Share"));
		participants.findById(share.getParticipantId())
			.filter(x -> x.getGameId().equals(game.getId()))
			.orElseThrow(() -> ApiException.notFound("Share"));
		splits.organizerReceived(share, share.getLabel(), reference, me.getUserId());
	}

	private SplitShare ownShare(UUID gameId, UUID shareId, PlayerProfile me) {
		Game game = roster.lock(gameId);
		GameParticipant p = participants.findByGameIdAndPlayerId(game.getId(), me.getId())
			.orElseThrow(() -> ApiException.notFound("Share"));
		return shares.lockById(shareId)
			.filter(s -> p.getId().equals(s.getParticipantId()))
			.orElseThrow(() -> ApiException.notFound("Share"));
	}

}
