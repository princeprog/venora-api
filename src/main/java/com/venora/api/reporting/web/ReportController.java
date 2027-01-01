package com.venora.api.reporting.web;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.reporting.application.ReportExport;
import com.venora.api.reporting.application.ReportExport.CsvFile;
import com.venora.api.reporting.application.ReportService;
import com.venora.api.reporting.application.ReportService.CollectionsReport;
import com.venora.api.reporting.application.ReportService.OutstandingReport;
import com.venora.api.reporting.application.ReportService.RentalsReport;
import com.venora.api.reporting.application.ReportService.UtilizationReport;

import io.swagger.v3.oas.annotations.tags.Tag;

/** Reports need {@code reports.view}; a branch-assigned person sees only their branches. */
@Tag(name = "Reports")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}/reports")
class ReportController {

	private final ReportService reports;

	private final ReportExport export;

	ReportController(ReportService reports, ReportExport export) {
		this.reports = reports;
		this.export = export;
	}

	@GetMapping("/collections")
	CollectionsReport collections(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.collections(businessId, branchId, from, to);
	}

	@GetMapping("/rentals")
	RentalsReport rentals(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.rentals(businessId, branchId, from, to);
	}

	@GetMapping("/outstanding")
	OutstandingReport outstanding(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId) {
		return reports.outstanding(businessId, branchId);
	}

	@GetMapping("/utilization")
	UtilizationReport utilization(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.utilization(businessId, branchId, from, to);
	}

	@GetMapping("/{report}/export")
	ResponseEntity<byte[]> export(@PathVariable UUID businessId, @PathVariable String report,
			@RequestParam(required = false) UUID branchId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		CsvFile file = export.export(businessId, report, branchId, from, to);
		return ResponseEntity.ok()
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.cacheControl(CacheControl.noStore().cachePrivate())
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(file.filename()).build().toString())
			.header("X-Content-Type-Options", "nosniff")
			.body(file.content().getBytes(StandardCharsets.UTF_8));
	}

}
