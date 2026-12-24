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
package org.isf.medicalstock.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;

import org.isf.generaldata.GeneralData;
import org.isf.medicals.model.Medical;
import org.isf.medicals.service.MedicalsIoOperations;
import org.isf.medicalstock.model.Lot;
import org.isf.medicalstock.model.Movement;
import org.isf.medicalstock.service.LotIoOperationRepository;
import org.isf.medicalstock.service.MedicalStockIoOperations;
import org.isf.medstockmovtype.model.MovementType;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.isf.utils.exception.OHDataValidationException;
import org.isf.utils.time.TimeTools;
import org.isf.ward.model.Ward;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * White-box unit tests (Group 8 - Pharmacy stock threshold) for {@link MovStockInsertingManager}.
 * <p>
 * Targets: alertCriticalQuantity (threshold decision) and validateMovement / validateLot (many independent decisions).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class MovStockInsertingManagerWhiteBoxTest {

	@Mock
	private MedicalStockIoOperations stockIo;
	@Mock
	private MedicalsIoOperations medicalsIo;
	@Mock
	private LotIoOperationRepository lotRepository;

	private MovStockInsertingManager manager;

	private boolean oldAutomaticLotIn;
	private boolean oldAutomaticLotOut;
	private boolean oldLotWithCost;

	@BeforeEach
	void setUp() {
		manager = new MovStockInsertingManager(stockIo, medicalsIo, lotRepository);
		// remember global settings, then force a known configuration
		oldAutomaticLotIn = GeneralData.AUTOMATICLOT_IN;
		oldAutomaticLotOut = GeneralData.AUTOMATICLOT_OUT;
		oldLotWithCost = GeneralData.LOTWITHCOST;
		GeneralData.AUTOMATICLOT_IN = false;
		GeneralData.AUTOMATICLOT_OUT = false;
		GeneralData.LOTWITHCOST = false;
	}

	@AfterEach
	void tearDown() {
		GeneralData.AUTOMATICLOT_IN = oldAutomaticLotIn;
		GeneralData.AUTOMATICLOT_OUT = oldAutomaticLotOut;
		GeneralData.LOTWITHCOST = oldLotWithCost;
		reset(stockIo, medicalsIo, lotRepository);
	}

	// ---------------------------------------------------------------- helpers

	private static Medical medical() {
		// code 1, minimum quantity 10, 50 pieces in, 0 out -> total stock 50
		return new Medical(1, null, "P001", "Paracetamol", 10, 10, 50, 0);
	}

	private static Lot lot(Medical medical, LocalDateTime preparation, LocalDateTime due, int mainStoreQuantity) {
		Lot lot = new Lot(medical, "LOT-1", preparation, due);
		lot.setMainStoreQuantity(mainStoreQuantity);
		return lot;
	}

	private static MovementType charge() {
		return new MovementType("C1", "Charge", "+", "CATEGORY");
	}

	private static MovementType discharge() {
		return new MovementType("D1", "Discharge", "-", "CATEGORY");
	}

	// ------------------------------------------- 1. alertCriticalQuantity (threshold)

	@ParameterizedTest(name = "stock 50, minimum 10, withdraw {0} -> alert = {1}")
	@CsvSource({ "39,false", "40,false", "41,true" })
	void alertCriticalQuantity_thresholdBoundary(int withdraw, boolean expectedAlert) throws Exception {
		Medical medical = medical();
		when(medicalsIo.getMedical(1)).thenReturn(medical);

		// residual = 50 - withdraw ; alert only when residual < 10 (strictly under the minimum)
		assertThat(manager.alertCriticalQuantity(medical, withdraw)).isEqualTo(expectedAlert);
	}

	// ------------------------------------------------ 2. validateMovement (branches)

	@Test
	void validateMovement_missingMandatoryFields_collectsAllErrors() {
		Movement movement = new Movement();
		movement.setDate(TimeTools.getNow().minusHours(1));
		// type = null, quantity = 0, medical = null, lot = null

		assertThat(errorCount(() -> manager.validateMovement(movement, false))).isEqualTo(4);
	}

	@ParameterizedTest(name = "discharge {0} from a lot holding 10 -> rejected = {1}")
	@CsvSource({ "10,false", "11,true" })
	void validateMovement_dischargeQuantityVersusLotStock(int quantity, boolean rejected) {
		Medical medical = medical();
		LocalDateTime now = TimeTools.getNow();
		Lot lot = lot(medical, now.minusDays(30), now.plusDays(30), 10);
		Movement movement = new Movement(medical, discharge(), mock(Ward.class), lot, now.minusHours(1), quantity, null, "REF-1");

		if (rejected) {
			assertThat(errorCount(() -> manager.validateMovement(movement, false))).isEqualTo(1);
		} else {
			assertThatCode(() -> manager.validateMovement(movement, false)).doesNotThrowAnyException();
		}
	}

	@Test
	void validateMovement_chargeWithoutSupplierAndInvertedLotDates_throwsTwoErrors() {
		Medical medical = medical();
		LocalDateTime now = TimeTools.getNow();
		Lot invertedLot = lot(medical, now.plusDays(10), now.minusDays(10), 0); // preparation AFTER due date
		Movement movement = new Movement(medical, charge(), null, invertedLot, now.minusHours(1), 5, null, "REF-2"); // supplier = null

		assertThat(errorCount(() -> manager.validateMovement(movement, false))).isEqualTo(2);
	}

	/** Runs the call, checks it fails with a validation exception and returns how many error messages it carries. */
	private static int errorCount(ThrowingCallable call) {
		Throwable thrown = catchThrowable(call);
		assertThat(thrown).isInstanceOf(OHDataValidationException.class);
		return ((OHDataValidationException) thrown).getMessages().size();
	}
}
