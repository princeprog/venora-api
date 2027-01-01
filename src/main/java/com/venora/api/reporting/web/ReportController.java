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

import com.venora.api.reporting.application.ActivityHistory;
import com.venora.api.reporting.application.ActivityHistory.ActivityPage;
import com.venora.api.reporting.application.ActivityHistory.ActivityQuery;
import com.venora.api.reporting.application.DetailedReports;
import com.venora.api.reporting.application.DetailedReports.CancellationsReport;
import com.venora.api.reporting.application.DetailedReports.RefundsReport;
import com.venora.api.reporting.application.DetailedReports.SourcesReport;
import com.venora.api.reporting.application.ReportExport;
import com.venora.api.reporting.application.ReportExport.CsvFile;
import com.venora.api.reporting.application.PlanChangePreview;
import com.venora.api.reporting.application.ReportService;
import com.venora.api.reporting.application.ReportService.CollectionsReport;
import com.venora.api.reporting.application.ReportService.OutstandingReport;
import com.venora.api.reporting.application.ReportService.RentalsReport;
import com.venora.api.reporting.application.ReportService.UtilizationReport;

import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Reports need {@code reports.view}; a branch-assigned person sees only their branches. Cancellations, sources and
 * refunds are detailed reports for the Professional and Business plans.
 */
@Tag(name = "Reports")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class ReportController {

	private final ReportService reports;

	private final DetailedReports detailed;

	private final ReportExport export;

	private final ActivityHistory activity;

	private final PlanChangePreview planChange;

	ReportController(ReportService reports, DetailedReports detailed, ReportExport export, ActivityHistory activity,
			PlanChangePreview planChange) {
		this.reports = reports;
		this.detailed = detailed;
		this.export = export;
		this.activity = activity;
		this.planChange = planChange;
	}

	/** Before changing plans: limits the business would be over and features that stop for new work. */
	@GetMapping("/subscription/plan-change")
	PlanChangePreview.Preview planChange(@PathVariable UUID businessId, @RequestParam String planCode) {
		return planChange.preview(businessId, planCode);
	}

	@GetMapping("/reports/collections")
	CollectionsReport collections(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.collections(businessId, branchId, from, to);
	}

	@GetMapping("/reports/rentals")
	RentalsReport rentals(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.rentals(businessId, branchId, from, to);
	}

	@GetMapping("/reports/outstanding")
	OutstandingReport outstanding(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId) {
		return reports.outstanding(businessId, branchId);
	}

	@GetMapping("/reports/utilization")
	UtilizationReport utilization(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return reports.utilization(businessId, branchId, from, to);
	}

	@GetMapping("/reports/cancellations")
	CancellationsReport cancellations(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return detailed.cancellations(businessId, branchId, from, to);
	}

	@GetMapping("/reports/sources")
	SourcesReport sources(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return detailed.sources(businessId, branchId, from, to);
	}

	@GetMapping("/reports/refunds")
	RefundsReport refunds(@PathVariable UUID businessId, @RequestParam(required = false) UUID branchId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return detailed.refunds(businessId, branchId, from, to);
	}

	/**
	 * Who changed what, newest first: recorded actions and booking state changes. Pass {@code nextCursor} back as
	 * {@code cursor} for older entries.
	 */
	@GetMapping("/activity")
	ActivityPage activity(@PathVariable UUID businessId, @RequestParam(required = false) String subjectKind,
			@RequestParam(required = false) UUID subjectId, @RequestParam(required = false) UUID actorId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return activity.list(businessId, new ActivityQuery(subjectKind, subjectId, actorId, cursor, limit));
	}

	@GetMapping("/reports/{report}/export")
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
