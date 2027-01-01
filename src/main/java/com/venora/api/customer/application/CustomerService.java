package com.venora.api.customer.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.customer.domain.Customer;
import com.venora.api.customer.domain.CustomerRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;

/** Guests of a business. Bookings find an existing guest by email first, then phone. */
@Service
public class CustomerService {

	private final CustomerRepository customers;

	private final AdvisoryLocks locks;

	private final Clock clock;

	CustomerService(CustomerRepository customers, AdvisoryLocks locks, Clock clock) {
		this.customers = customers;
		this.locks = locks;
		this.clock = clock;
	}

	/**
	 * Returns the guest with this email or phone, or creates one. {@code verified} marks that the guest proved
	 * control of the contact. Callers check access and normalize contacts with {@link Contacts}.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public CustomerView findOrCreate(UUID businessId, String name, String email, String phone, boolean verified) {
		if (email == null && phone == null) {
			throw ApiException.invalidField("phone", "Give an email address or a mobile number.");
		}
		if (name == null || name.isBlank()) {
			throw ApiException.invalidField("name", "Enter the guest's name.");
		}
		String key = email != null ? email : phone;
		locks.lock("customer-contact", UUID.nameUUIDFromBytes((businessId + "|" + key).getBytes()));
		Optional<Customer> existing = Optional.ofNullable(email)
			.flatMap(e -> customers.findActiveByEmail(businessId, e))
			.or(() -> Optional.ofNullable(phone).flatMap(p -> customers.findActiveByPhone(businessId, p)));
		Customer customer = existing.orElseGet(() -> customers.save(new Customer(businessId, name,
				email, phone != null && customers.findActiveByPhone(businessId, phone).isPresent() ? null : phone)));
		if (existing.isPresent()) {
			boolean phoneFree = phone == null || customers.findActiveByPhone(businessId, phone).isEmpty();
			boolean emailFree = email == null || customers.findActiveByEmail(businessId, email).isEmpty();
			customer.addMissing(emailFree ? email : null, phoneFree ? phone : null);
		}
		if (verified) {
			customer.markVerified(Instant.now(clock));
		}
		customers.flush();
		return CustomerView.of(customer);
	}

	@Transactional(readOnly = true)
	public CustomerView get(UUID businessId, UUID customerId) {
		return customers.findByIdAndBusinessId(customerId, businessId)
			.map(CustomerView::of)
			.orElseThrow(() -> ApiException.notFound("Customer"));
	}

	@Transactional(readOnly = true)
	public Map<UUID, CustomerView> byIds(UUID businessId, Collection<UUID> ids) {
		Map<UUID, CustomerView> result = new HashMap<>();
		if (!ids.isEmpty()) {
			customers.findByBusinessIdAndIdIn(businessId, ids).forEach(c -> result.put(c.getId(), CustomerView.of(c)));
		}
		return result;
	}

	public record CustomerView(UUID id, UUID businessId, String name, String email, String phone, Instant verifiedAt) {

		static CustomerView of(Customer c) {
			return new CustomerView(c.getId(), c.getBusinessId(), c.getName(), c.getEmail(), c.getPhone(),
					c.getVerifiedAt());
		}

	}

}
