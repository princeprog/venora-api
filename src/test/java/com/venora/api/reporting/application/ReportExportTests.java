package com.venora.api.reporting.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class ReportExportTests {

	@Test
	void cellsThatASpreadsheetWouldRunAsFormulasAreNeutralized() {
		assertThat(ReportExport.cell("=HYPERLINK(\"x\")")).isEqualTo("\"'=HYPERLINK(\"\"x\"\")\"");
		assertThat(ReportExport.cell("@SUM(A1)")).isEqualTo("\"'@SUM(A1)\"");
		assertThat(ReportExport.cell("-2+3")).isEqualTo("\"'-2+3\"");
		assertThat(ReportExport.cell("Court A, north")).isEqualTo("\"Court A, north\"");
		assertThat(ReportExport.cell(BigDecimal.valueOf(-30000, 2))).isEqualTo("-300.00");
		assertThat(ReportExport.cell(LocalDate.of(2027, 3, 1))).isEqualTo("2027-03-01");
		assertThat(ReportExport.cell(null)).isEmpty();
	}

}
