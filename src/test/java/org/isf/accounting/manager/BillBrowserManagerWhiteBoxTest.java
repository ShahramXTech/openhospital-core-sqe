/*
 * Open Hospital (www.open-hospital.org)
 * Copyright © 2006-2026 Informatici Senza Frontiere (info@informaticisenzafrontiere.org)
 *
 * Open Hospital is a free and open source software for healthcare data management.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * https://www.gnu.org/licenses/gpl-3.0-standalone.html
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.isf.accounting.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.isf.accounting.model.Bill;
import org.isf.accounting.model.BillItems;
import org.isf.accounting.model.BillPayments;
import org.isf.accounting.service.AccountingIoOperations;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.isf.utils.exception.OHDataValidationException;
import org.isf.utils.time.TimeTools;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * White-box unit tests (Group 8 - Billing calculation) for {@link BillBrowserManager}.
 * <p>
 * Targets: validateBill (6 decisions), recalculateTotals (loops + merge/amount decisions), validateClosedBillBalance (balance rule) and the
 * "empty items" decision inside updateBill. The database layer is mocked, so no Spring context is needed.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
 public class BillBrowserManagerWhiteBoxTest {

	@Mock
	private AccountingIoOperations ioOperations;

	private BillBrowserManager manager;

	@BeforeEach
	void setUp() throws Exception {
		manager = new BillBrowserManager(ioOperations);
		when(ioOperations.newBill(any(Bill.class))).thenAnswer(inv -> inv.getArgument(0));
		when(ioOperations.updateBill(any(Bill.class))).thenAnswer(inv -> inv.getArgument(0));
		when(ioOperations.getBill(anyInt())).thenReturn(new Bill());
	}

	@AfterEach
	void tearDown() {
		reset(ioOperations);
		manager = null;
	}

	// ---------------------------------------------------------------- helpers

	private static Bill bill(String patientName, String status, LocalDateTime date) {
		Bill bill = new Bill();
		bill.setPatName(patientName);
		bill.setStatus(status);
		bill.setDate(date);
		return bill;
	}

	private static BillItems item(String priceId, String description, String amount, int quantity) {
		return new BillItems(0, null, true, priceId, description, new BigDecimal(amount), quantity);
	}

	private static BillPayments payment(LocalDateTime date, String amount) {
		return new BillPayments(0, null, date, new BigDecimal(amount), "admin");
	}

	private static LocalDateTime daysFromNow(long days) {
		return TimeTools.getNow().plusDays(days);
	}

	// ------------------------------------------------- 1. validateBill (branches)

	@Test
	void validateBill_validBill_passesAndSetsUpdateDate() {
		LocalDateTime paymentDate = daysFromNow(-1);

		// Path A: bill WITH payments -> update date = last payment date
		Bill withPayments = bill("John Doe", "O", daysFromNow(-2));
		List<BillPayments> payments = List.of(payment(paymentDate, "10.00"));
		assertThatCode(() -> manager.validateBill(withPayments, List.of(item("P1", "Consultation", "100.00", 1)), payments))
						.doesNotThrowAnyException();
		assertThat(withPayments.getUpdate()).isEqualTo(paymentDate.withNano(0));

		// Path B: bill WITHOUT payments -> update date = bill date
		Bill withoutPayments = bill("John Doe", "O", daysFromNow(-2));
		assertThatCode(() -> manager.validateBill(withoutPayments, List.of(item("P1", "Consultation", "100.00", 1)), new ArrayList<>()))
						.doesNotThrowAnyException();
		assertThat(withoutPayments.getUpdate()).isEqualTo(withoutPayments.getDate());
	}

	static Stream<Arguments> invalidBills() {
		// scenario, billDate offset (days), payment offset (days, null = no payment), patient name, has item, expected number of errors
		return Stream.of(
						Arguments.of("no items", -2L, null, "Jane", false, 1),
						Arguments.of("bill date in the future", 1L, null, "Jane", true, 2), // future date + "after first payment" (see notes)
						Arguments.of("payment date in the future", -2L, 1L, "Jane", true, 1),
						Arguments.of("bill date after first payment", -1L, -2L, "Jane", true, 1),
						Arguments.of("empty patient name", -2L, null, "", true, 1));
	}

	@ParameterizedTest(name = "{0} -> {5} error(s)")
	@MethodSource("invalidBills")
	void validateBill_invalidInput_throwsWithExpectedNumberOfErrors(String scenario, long billOffset, Long paymentOffset, String patientName,
					boolean hasItem, int expectedErrors) {
		Bill bill = bill(patientName, "O", daysFromNow(billOffset));
		List<BillItems> items = hasItem ? List.of(item("P1", "Consultation", "100.00", 1)) : new ArrayList<>();
		List<BillPayments> payments = paymentOffset == null ? new ArrayList<>() : List.of(payment(daysFromNow(paymentOffset), "10.00"));

		assertThat(errorCount(() -> manager.validateBill(bill, items, payments))).isEqualTo(expectedErrors);
	}

	// ------------------------------------------ 2. recalculateTotals (via newBill)

	@Test
	void newBill_calculatesAmountAndBalance() throws Exception {
		Bill bill = bill("John Doe", "O", daysFromNow(-2));
		List<BillItems> items = List.of(
						item("P1", "Consultation", "100.00", 2), // 200.00
						item("P2", "X-Ray", "50.00", 1)); // 50.00
		List<BillPayments> payments = List.of(payment(daysFromNow(-1), "120.00"));

		Bill saved = manager.newBill(bill, items, payments);

		assertThat(saved.getAmount()).isEqualByComparingTo("250.00");
		assertThat(saved.getBalance()).isEqualByComparingTo("130.00"); // 250 - 120
	}

	@Test
	void newBill_negativeLine_isExcludedFromAmountButReducesBalance() throws Exception {
		// Observed behaviour: a line with a price <= 0 (e.g. a discount) is NOT added to BLL_AMOUNT but IS subtracted in BLL_BALANCE.
		Bill bill = bill("John Doe", "O", daysFromNow(-2));
		List<BillItems> items = List.of(
						item("P1", "Consultation", "100.00", 1),
						item("D1", "Discount", "-20.00", 1));

		Bill saved = manager.newBill(bill, items, new ArrayList<>());

		assertThat(saved.getAmount()).isEqualByComparingTo("100.00");
		assertThat(saved.getBalance()).isEqualByComparingTo("80.00");
	}

	@Test
	void newBill_duplicateLinesAreMerged_andZeroQuantityLineIsIgnored() throws Exception {
		// the same price id + description twice -> merged into ONE group (1 + 2 = 3 units); a line with quantity 0 adds nothing
		Bill bill = bill("John Doe", "O", daysFromNow(-2));
		List<BillItems> items = List.of(
						item("P1", "Consultation", "100.00", 1),
						item("P1", "Consultation", "100.00", 2),
						item("P3", "Cancelled service", "100.00", 0));

		Bill saved = manager.newBill(bill, items, new ArrayList<>());

		assertThat(saved.getAmount()).isEqualByComparingTo("300.00");
		assertThat(saved.getBalance()).isEqualByComparingTo("300.00");
	}

	// ---------------------------------------- 3. validateClosedBillBalance (boundary)

	@ParameterizedTest(name = "closed bill of 250.00 paid {0} -> rejected = {1}")
	@CsvSource({ "249.99,true", "250.00,false", "250.01,true" })
	void newBill_closedBill_balanceBoundary(String paid, boolean rejected) {
		Bill bill = bill("John Doe", "C", daysFromNow(-2));
		List<BillItems> items = List.of(item("P1", "Consultation", "250.00", 1));
		List<BillPayments> payments = List.of(payment(daysFromNow(-1), paid));

		if (rejected) {
			assertThatThrownBy(() -> manager.newBill(bill, items, payments)).isInstanceOf(OHDataValidationException.class);
		} else {
			assertThatCode(() -> manager.newBill(bill, items, payments)).doesNotThrowAnyException();
		}
	}

	// --------------------------------------------- 4. updateBill decision (empty items)

	@Test
	void updateBill_paymentOnly_loadsExistingItemsFromDatabase() throws Exception {
		Bill bill = bill("John Doe", "O", daysFromNow(-2));
		bill.setId(7);
		when(ioOperations.getItems(7)).thenReturn(List.of(item("P1", "Consultation", "100.00", 1)));
		List<BillPayments> payments = List.of(payment(daysFromNow(-1), "30.00"));

		Bill updated = manager.updateBill(bill, new ArrayList<>(), payments);

		verify(ioOperations).getItems(7); // items were read from DB
		verify(ioOperations, never()).newBillItems(any(Bill.class), anyList()); // and NOT re-inserted
		assertThat(updated.getBalance()).isEqualByComparingTo("70.00");
	}

	/** Runs the call, checks it fails with a validation exception and returns how many error messages it carries. */
	private static int errorCount(ThrowingCallable call) {
		Throwable thrown = catchThrowable(call);
		assertThat(thrown).isInstanceOf(OHDataValidationException.class);
		return ((OHDataValidationException) thrown).getMessages().size();
	}
}
