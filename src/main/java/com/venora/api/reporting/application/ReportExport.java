package com.venora.api.reporting.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.venora.api.reporting.application.DetailedReports.CancellationRow;
import com.venora.api.reporting.application.DetailedReports.RefundRow;
import com.venora.api.reporting.application.DetailedReports.SourceRow;
import com.venora.api.reporting.application.ReportService.BalanceRow;
import com.venora.api.reporting.application.ReportService.CollectionRow;
import com.venora.api.reporting.application.ReportService.RefundOwedRow;
import com.venora.api.reporting.application.ReportService.RentalRow;
import com.venora.api.reporting.application.ReportService.UtilizationRow;
import com.venora.api.shared.error.ApiException;

/**
 * CSV copies of the reports, with the same access checks. Amounts are in pesos with two decimals. Text cells that a
 * spreadsheet would run as a formula are prefixed with an apostrophe.
 */
@Service
public class ReportExport {

	private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

	private final ReportService reports;

	private final DetailedReports detailed;

	ReportExport(ReportService reports, DetailedReports detailed) {
		this.reports = reports;
		this.detailed = detailed;
	}

	public CsvFile export(UUID businessId, String report, UUID branchId, LocalDate from, LocalDate to) {
		List<List<Object>> rows = new ArrayList<>();
		String name;
		switch (report == null ? "" : report) {
			case "collections" -> {
				rows.add(List.of("Date", "Branch", "Method", "Payments", "Collected (PHP)", "Refunded (PHP)",
						"Net (PHP)"));
				for (CollectionRow r : reports.collections(businessId, branchId, from, to).rows()) {
					rows.add(List.of(r.date(), r.branchName(), r.method(), r.payments(), peso(r.collected()),
							peso(r.refunded()), peso(r.net())));
				}
				name = "collections-" + from + "-to-" + to;
			}
			case "rentals" -> {
				rows.add(List.of("Date", "Branch", "Completed bookings", "Rental (PHP)", "Add-ons (PHP)",
						"Discounts (PHP)", "Fees (PHP)", "Corrections (PHP)", "Total (PHP)",
						"Cancellation fees (PHP)"));
				for (RentalRow r : reports.rentals(businessId, branchId, from, to).rows()) {
					rows.add(List.of(r.date(), r.branchName(), r.bookings(), peso(r.rental()), peso(r.addOns()),
							peso(r.discounts()), peso(r.fees()), peso(r.corrections()), peso(r.total()),
							peso(r.cancellationFees())));
				}
				name = "rentals-" + from + "-to-" + to;
			}
			case "outstanding" -> {
				var result = reports.outstanding(businessId, branchId);
				rows.add(List.of("Kind", "Reference", "Branch", "Space", "Customer", "State", "Starts", "Charges (PHP)",
						"Paid (PHP)", "Due (PHP)"));
				for (BalanceRow r : result.balances()) {
					rows.add(List.of("balance", r.reference(), r.branchName(), r.spaceName(), r.customerName(),
							r.state(), local(r.startsAt(), r.timeZone()), peso(r.charges()), peso(r.paid()),
							peso(r.balance())));
				}
				for (RefundOwedRow r : result.refundsOwed()) {
					rows.add(List.of("refund owed", r.reference(), r.branchName(), "", "", r.state(), "", "", "",
							peso(-r.amount())));
				}
				name = "outstanding-" + LocalDate.ofInstant(result.asOf(), ZoneId.of("Asia/Manila"));
			}
			case "utilization" -> {
				rows.add(List.of("Date", "Branch", "Sections", "Sellable hours", "Booked hours", "Used hours",
						"Booked utilization %", "Actual use %"));
				for (UtilizationRow r : reports.utilization(businessId, branchId, from, to).rows()) {
					rows.add(List.of(r.date(), r.branchName(), r.sections(), hours(r.sellableMinutes()),
							hours(r.bookedMinutes()), hours(r.usedMinutes()), percent(r.bookedBp()),
							percent(r.usedBp())));
				}
				name = "utilization-" + from + "-to-" + to;
			}
			case "cancellations" -> {
				rows.add(List.of("Reference", "Branch", "Space", "Channel", "State", "Starts", "Ends", "Canceled",
						"Canceled by", "Reason", "Notice hours", "Minutes", "Value (PHP)", "Fees kept (PHP)",
						"Refunded (PHP)", "Recovered minutes", "Recovered by"));
				for (CancellationRow r : detailed.cancellations(businessId, branchId, from, to).rows()) {
					rows.add(java.util.Arrays.asList(r.reference(), r.branchName(), r.spaceName(), r.source(),
							r.state(), local(r.startsAt(), r.timeZone()), local(r.endsAt(), r.timeZone()),
							r.canceledAt() == null ? null : local(r.canceledAt(), r.timeZone()), r.canceledBy(),
							r.reason(), r.noticeHours(), r.minutes(), peso(r.value()), peso(r.feesKept()),
							peso(r.refunded()), r.recoveredMinutes(), String.join(" ", r.recoveredBy())));
				}
				name = "cancellations-" + from + "-to-" + to;
			}
			case "sources" -> {
				rows.add(List.of("Date", "Branch", "Channel", "Booked", "Booked hours", "Value (PHP)",
						"Canceled or no-show", "Expired holds"));
				for (SourceRow r : detailed.sources(businessId, branchId, from, to).rows()) {
					rows.add(List.of(r.date(), r.branchName(), r.source(), r.booked(), hours(r.minutes()),
							peso(r.value()), r.lost(), r.expired()));
				}
				name = "sources-" + from + "-to-" + to;
			}
			case "refunds" -> {
				rows.add(List.of("Requested", "Reference", "Branch", "Method", "Amount (PHP)", "State", "Reason",
						"Decision note", "Decided", "Processed", "Hours to complete"));
				for (RefundRow r : detailed.refunds(businessId, branchId, from, to).rows()) {
					rows.add(java.util.Arrays.asList(local(r.requestedAt(), r.timeZone()), r.reference(),
							r.branchName(), r.method(), peso(r.amount()), r.state(), r.reason(), r.decisionNote(),
							r.decidedAt() == null ? null : local(r.decidedAt(), r.timeZone()),
							r.processedAt() == null ? null : local(r.processedAt(), r.timeZone()),
							r.hoursToComplete()));
				}
				name = "refunds-" + from + "-to-" + to;
			}
			default -> throw ApiException.notFound("Report");
		}
		StringBuilder csv = new StringBuilder();
		for (List<Object> row : rows) {
			for (int i = 0; i < row.size(); i++) {
				if (i > 0) {
					csv.append(',');
				}
				csv.append(cell(row.get(i)));
			}
			csv.append("\r\n");
		}
		return new CsvFile(name + ".csv", csv.toString());
	}

	static String cell(Object value) {
		if (value == null) {
			return "";
		}
		if (value instanceof Number || value instanceof LocalDate) {
			return value.toString();
		}
		String text = value.toString();
		if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
			text = "'" + text;
		}
		if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0
				|| text.startsWith("'")) {
			text = '"' + text.replace("\"", "\"\"") + '"';
		}
		return text;
	}

	private static BigDecimal peso(long centavos) {
		return BigDecimal.valueOf(centavos, 2);
	}

	private static BigDecimal hours(long minutes) {
		return BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP);
	}

	private static BigDecimal percent(int bp) {
		return BigDecimal.valueOf(bp, 2);
	}

	private static String local(Instant at, String zone) {
		return at.atZone(ZoneId.of(zone)).format(LOCAL);
	}

	public record CsvFile(String filename, String content) {
	}

}
