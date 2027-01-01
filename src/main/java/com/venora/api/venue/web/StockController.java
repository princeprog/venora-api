package com.venora.api.venue.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.venue.application.StockService;
import com.venora.api.venue.application.StockService.StockChange;
import com.venora.api.venue.application.StockService.StockView;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Counted stock of consumable extras: deliveries, counts and the movements behind the number. */
@Tag(name = "Venue setup")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}/extras/{extraId}/stock")
class StockController {

	private final StockService stock;

	StockController(StockService stock) {
		this.stock = stock;
	}

	@GetMapping
	StockView get(@PathVariable UUID businessId, @PathVariable UUID extraId) {
		return stock.stock(businessId, extraId);
	}

	@PostMapping
	StockView change(@PathVariable UUID businessId, @PathVariable UUID extraId,
			@Valid @RequestBody StockRequest request) {
		return stock.change(businessId, extraId, new StockChange(request.reason(), request.quantity(), request.note()));
	}

	record StockRequest(@NotBlank String reason, @Min(0) @Max(100000) int quantity, @Size(max = 300) String note) {
	}

}
