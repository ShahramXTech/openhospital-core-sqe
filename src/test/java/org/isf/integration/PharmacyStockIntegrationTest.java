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
package org.isf.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.isf.OHCoreTestCase;
import org.isf.generaldata.GeneralData;
import org.isf.medicals.model.Medical;
import org.isf.medicals.service.MedicalsIoOperationRepository;
import org.isf.medicalstock.manager.MovBrowserManager;
import org.isf.medicalstock.manager.MovStockInsertingManager;
import org.isf.medicalstock.model.Lot;
import org.isf.medicalstock.model.Movement;
import org.isf.medstockmovtype.model.MovementType;
import org.isf.medstockmovtype.service.MedicalDsrStockMovementTypeIoOperationRepository;
import org.isf.medtype.TestMedicalType;
import org.isf.medtype.model.MedicalType;
import org.isf.medtype.service.MedicalTypeIoOperationRepository;
import org.isf.supplier.TestSupplier;
import org.isf.supplier.model.Supplier;
import org.isf.supplier.service.SupplierIoOperationRepository;
import org.isf.utils.exception.OHDataValidationException;
import org.isf.utils.time.TimeTools;
import org.isf.ward.TestWard;
import org.isf.ward.model.Ward;
import org.isf.ward.service.WardIoOperationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Task 3 - Integration tests (Group 8).
 * <p>
 * Workflow under test (Pharmacy): Supplier -> CHARGE stock (new lot) -> Medical quantities -> DISCHARGE to a ward -> critical-quantity alert.
 * Real layers, no mocks: MovStockInsertingManager -> MedicalStockIoOperations -> JPA repositories -> H2.
 */
class PharmacyStockIntegrationTest extends OHCoreTestCase {

	private static final String LOT_CODE = "LOT-IT-1";

	@Autowired
	private MovStockInsertingManager movStockInsertingManager;
	@Autowired
	private MovBrowserManager movBrowserManager;
	@Autowired
	private MedicalsIoOperationRepository medicalRepository;
	@Autowired
	private MedicalTypeIoOperationRepository medicalTypeRepository;
	@Autowired
	private SupplierIoOperationRepository supplierRepository;
	@Autowired
	private WardIoOperationRepository wardRepository;
	@Autowired
	private MedicalDsrStockMovementTypeIoOperationRepository movementTypeRepository;

	private Medical medical;
	private Supplier supplier;
	private Ward ward;
	private MovementType chargeType;
	private MovementType dischargeType;

	private boolean oldAutoIn;
	private boolean oldAutoOut;
	private boolean oldLotWithCost;

	@BeforeEach
	void setUp() throws Exception {
		cleanH2InMemoryDb();
		oldAutoIn = GeneralData.AUTOMATICLOT_IN;
		oldAutoOut = GeneralData.AUTOMATICLOT_OUT;
		oldLotWithCost = GeneralData.LOTWITHCOST;
		GeneralData.AUTOMATICLOT_IN = false; // lot code is typed by the user
		GeneralData.AUTOMATICLOT_OUT = false; // user must choose the lot to discharge
		GeneralData.LOTWITHCOST = false;

		MedicalType medicalType = new TestMedicalType().setup(false);
		medicalTypeRepository.saveAndFlush(medicalType);
		// code=null -> generated; minimum stock level = 10; nothing in stock yet
		medical = new Medical(null, medicalType, "ITPC1", "Paracetamol IT", 10, 10, 0, 0);
		medicalRepository.saveAndFlush(medical);

		supplier = new TestSupplier().setup(false);
		supplierRepository.saveAndFlush(supplier);
		ward = new TestWard().setup(false);
		wardRepository.saveAndFlush(ward);

		chargeType = new MovementType("ITCHG", "IT charge", "+", "Z");
		dischargeType = new MovementType("ITDIS", "IT discharge", "-", "Z");
		movementTypeRepository.saveAndFlush(chargeType);
		movementTypeRepository.saveAndFlush(dischargeType);
	}

	@AfterEach
	void tearDown() {
		GeneralData.AUTOMATICLOT_IN = oldAutoIn;
		GeneralData.AUTOMATICLOT_OUT = oldAutoOut;
		GeneralData.LOTWITHCOST = oldLotWithCost;
	}

	// ------------------------------------------------------------ helpers

	private List<Movement> charge(int quantity, String refNo) throws Exception {
		Lot lot = new Lot(medical, LOT_CODE, TimeTools.getNow().minusMonths(1), TimeTools.getNow().plusYears(1));
		Movement movement = new Movement(medical, chargeType, null, lot, TimeTools.getNow().minusMinutes(10), quantity, supplier, refNo);
		List<Movement> list = new ArrayList<>();
		list.add(movement);
		return movStockInsertingManager.newMultipleChargingMovements(list, refNo);
	}

	private List<Movement> discharge(int quantity, String refNo) throws Exception {
		Lot lot = movStockInsertingManager.getLot(LOT_CODE);
		Movement movement = new Movement(medical, dischargeType, ward, lot, TimeTools.getNow().minusMinutes(5), quantity, null, refNo);
		List<Movement> list = new ArrayList<>();
		list.add(movement);
		return movStockInsertingManager.newMultipleDischargingMovements(list, refNo);
	}

	// ------------------------------------------------------------ tests

	@Test
	void chargeStock_shouldUpdateMedicalQuantityLotAndMovementHistory() throws Exception {
		List<Movement> result = charge(50, "REF-IT-1");

		assertThat(result).hasSize(1);
		Medical stored = medicalRepository.findById(medical.getCode()).orElse(null);
		assertThat(stored).isNotNull();
		assertThat(stored.getInqty()).isEqualTo(50);
		assertThat(stored.getOutqty()).isZero();
		assertThat(stored.getTotalQuantity()).isEqualTo(50.0);

		assertThat(movStockInsertingManager.lotExists(LOT_CODE)).isTrue();
		assertThat(movStockInsertingManager.getLot(LOT_CODE).getMainStoreQuantity()).isEqualTo(50);

		List<Movement> history = movBrowserManager.getMovementsByReference("REF-IT-1");
		assertThat(history).hasSize(1);
		assertThat(history.get(0).getQuantity()).isEqualTo(50);
		assertThat(history.get(0).getMedical().getCode()).isEqualTo(medical.getCode());
		assertThat(history.get(0).getLot().getCode()).isEqualTo(LOT_CODE);
	}

	@Test
	void dischargeToWard_shouldReduceStockAndLotQuantity() throws Exception {
		charge(50, "REF-IT-1");

		discharge(20, "REF-IT-2");

		Medical stored = medicalRepository.findById(medical.getCode()).orElse(null);
		assertThat(stored).isNotNull();
		assertThat(stored.getInqty()).isEqualTo(50);
		assertThat(stored.getOutqty()).isEqualTo(20);
		assertThat(stored.getTotalQuantity()).isEqualTo(30.0);
		assertThat(movStockInsertingManager.getLot(LOT_CODE).getMainStoreQuantity()).isEqualTo(30);
		assertThat(movBrowserManager.getMovementsByReference("REF-IT-2")).hasSize(1);
	}

	@Test
	void criticalQuantityAlert_shouldFollowTheStockLevel() throws Exception {
		charge(50, "REF-IT-1");
		discharge(20, "REF-IT-2"); // stock = 30, minimum level = 10

		// 30 - 15 = 15  (>= 10) -> no alert ; 30 - 25 = 5 (< 10) -> alert
		assertThat(movStockInsertingManager.alertCriticalQuantity(medical, 15)).isFalse();
		assertThat(movStockInsertingManager.alertCriticalQuantity(medical, 25)).isTrue();
	}

	@Test
	void dischargeMoreThanLotQuantity_shouldBeRejectedAndStockUnchanged() throws Exception {
		charge(50, "REF-IT-1");
		discharge(20, "REF-IT-2"); // lot now holds 30

		assertThatThrownBy(() -> discharge(31, "REF-IT-3")).isInstanceOf(OHDataValidationException.class);

		Medical stored = medicalRepository.findById(medical.getCode()).orElse(null);
		assertThat(stored).isNotNull();
		assertThat(stored.getOutqty()).isEqualTo(20);
		assertThat(stored.getTotalQuantity()).isEqualTo(30.0);
		assertThat(movBrowserManager.getMovementsByReference("REF-IT-3")).isEmpty();
	}

	@Test
	void chargeWithUsedReferenceNumber_shouldBeRejected() throws Exception {
		charge(50, "REF-IT-1");

		assertThatThrownBy(() -> charge(10, "REF-IT-1")).isInstanceOf(OHDataValidationException.class);

		assertThat(medicalRepository.findById(medical.getCode()).orElseThrow().getInqty()).isEqualTo(50);
	}
}
