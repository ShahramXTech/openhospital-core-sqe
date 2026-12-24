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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.isf.OHCoreTestCase;
import org.isf.accounting.manager.BillBrowserManager;
import org.isf.accounting.model.Bill;
import org.isf.accounting.model.BillItems;
import org.isf.accounting.model.BillPayments;
import org.isf.admission.manager.AdmissionBrowserManager;
import org.isf.admission.model.Admission;
import org.isf.admtype.TestAdmissionType;
import org.isf.admtype.model.AdmissionType;
import org.isf.admtype.service.AdmissionTypeIoOperationRepository;
import org.isf.disease.TestDisease;
import org.isf.disease.model.Disease;
import org.isf.disease.service.DiseaseIoOperationRepository;
import org.isf.distype.TestDiseaseType;
import org.isf.distype.model.DiseaseType;
import org.isf.distype.service.DiseaseTypeIoOperationRepository;
import org.isf.patient.TestPatient;
import org.isf.patient.model.Patient;
import org.isf.patient.service.PatientIoOperationRepository;
import org.isf.utils.exception.OHDataValidationException;
import org.isf.utils.time.TimeTools;
import org.isf.ward.TestWard;
import org.isf.ward.model.Ward;
import org.isf.ward.service.WardIoOperationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Task 3 - Integration tests (Group 8).
 * <p>
 * Real layers are used end to end (NO mocks): Manager (business rules) -> IoOperations (service) -> JPA repositories -> H2 in-memory database.
 * <p>
 * Workflow under test: Patient -> Admission (ward bed) -> Bill (items + payments) -> settle/close bill.
 */
class PatientAdmissionBillingIntegrationTest extends OHCoreTestCase {

	@Autowired
	private AdmissionBrowserManager admissionBrowserManager;
	@Autowired
	private BillBrowserManager billBrowserManager;
	@Autowired
	private PatientIoOperationRepository patientRepository;
	@Autowired
	private WardIoOperationRepository wardRepository;
	@Autowired
	private AdmissionTypeIoOperationRepository admissionTypeRepository;
	@Autowired
	private DiseaseTypeIoOperationRepository diseaseTypeRepository;
	@Autowired
	private DiseaseIoOperationRepository diseaseRepository;

	private Patient patient;
	private Ward ward;
	private AdmissionType admissionType;
	private Disease diseaseIn;
	private Disease diseaseOut;

	@BeforeEach
	void setUp() throws Exception {
		cleanH2InMemoryDb();

		patient = new TestPatient().setup(false);
		ward = new TestWard().setup(false);
		admissionType = new TestAdmissionType().setup(false);
		DiseaseType diseaseType = new TestDiseaseType().setup(false);
		TestDisease testDisease = new TestDisease();
		diseaseIn = testDisease.setup(diseaseType, true, false, false, false);
		diseaseOut = testDisease.setup(diseaseType, false, true, false, false);
		diseaseOut.setCode("888");

		patientRepository.saveAndFlush(patient);
		wardRepository.saveAndFlush(ward);
		admissionTypeRepository.saveAndFlush(admissionType);
		diseaseTypeRepository.saveAndFlush(diseaseType);
		diseaseRepository.saveAndFlush(diseaseIn);
		diseaseRepository.saveAndFlush(diseaseOut);
	}

	// ------------------------------------------------------------ helpers

	/** Builds an OPEN admission (patient currently in the ward). */
	private Admission openAdmission() {
		Admission admission = new Admission();
		admission.setWard(ward);
		admission.setPatient(patient);
		admission.setAdmDate(TimeTools.getNow().minusDays(2));
		admission.setAdmType(admissionType);
		admission.setDiseaseIn(diseaseIn);
		admission.setAdmitted(1); // the core never sets this flag, the GUI does
		admission.setType("N");
		admission.setYProg(1);
		admission.setDeleted('N');
		return admission;
	}

	private Bill newOpenBill(Admission admission) {
		Bill bill = new Bill();
		bill.setDate(TimeTools.getNow().minusDays(1));
		bill.setUpdate(TimeTools.getNow().minusDays(1));
		bill.setIsList(false);
		bill.setIsPatient(true);
		bill.setBillPatient(patient);
		bill.setPatName(patient.getName());
		bill.setStatus("O");
		bill.setAmount(BigDecimal.ZERO);
		bill.setBalance(BigDecimal.ZERO);
		bill.setUser("admin");
		bill.setAdmission(admission);
		return bill;
	}

	private static BillItems item(String priceId, String description, String price, int quantity) {
		return new BillItems(0, null, true, priceId, description, new BigDecimal(price), quantity);
	}

	private static BillPayments payment(LocalDateTime date, String amount) {
		return new BillPayments(0, null, date, new BigDecimal(amount), "admin");
	}

	private List<BillItems> threeItems() {
		List<BillItems> items = new ArrayList<>();
		items.add(item("P1", "Consultation", "100.00", 2)); // 200.00
		items.add(item("P2", "Blood test", "50.00", 1)); // 50.00  -> total 250.00
		return items;
	}

	// ------------------------------------------------------------ tests

	@Test
	void admitPatient_shouldBeVisibleInAdmissionAndWardOccupancy() throws Exception {
		assertThat(admissionBrowserManager.getCurrentAdmission(patient)).isNull();
		assertThat(admissionBrowserManager.getUsedWardBed(ward.getCode())).isZero();

		Admission saved = admissionBrowserManager.newAdmission(openAdmission());

		assertThat(saved.getId()).isPositive();
		Admission current = admissionBrowserManager.getCurrentAdmission(patient);
		assertThat(current).isNotNull();
		assertThat(current.getId()).isEqualTo(saved.getId());
		assertThat(current.getPatient().getCode()).isEqualTo(patient.getCode());
		assertThat(current.getWard().getCode()).isEqualTo(ward.getCode());
		assertThat(admissionBrowserManager.getUsedWardBed(ward.getCode())).isEqualTo(1);
		assertThat(admissionBrowserManager.getAdmissions(patient)).hasSize(1);
	}

	@Test
	void dischargePatient_shouldFreeTheWardBed() throws Exception {
		Admission admission = admissionBrowserManager.newAdmission(openAdmission());
		assertThat(admissionBrowserManager.getUsedWardBed(ward.getCode())).isEqualTo(1);

		admission.setDisDate(TimeTools.getNow().minusMinutes(5));
		admission.setDiseaseOut1(diseaseOut);
		admission.setAdmitted(0); // GUI behaviour on discharge
		admissionBrowserManager.updateAdmission(admission);

		assertThat(admissionBrowserManager.getCurrentAdmission(patient)).isNull();
		assertThat(admissionBrowserManager.getUsedWardBed(ward.getCode())).isZero();
		Admission stored = admissionBrowserManager.getAdmission(admission.getId());
		assertThat(stored.getDisDate()).isNotNull();
		assertThat(stored.getDiseaseOut1().getCode()).isEqualTo("888");
	}

	@Test
	void createBillForAdmittedPatient_shouldPersistLinksItemsPaymentsAndTotals() throws Exception {
		Admission admission = admissionBrowserManager.newAdmission(openAdmission());
		List<BillPayments> payments = new ArrayList<>();
		payments.add(payment(TimeTools.getNow().minusHours(1), "100.00"));

		Bill created = billBrowserManager.newBill(newOpenBill(admission), threeItems(), payments);

		Bill stored = billBrowserManager.getBill(created.getId());
		// links between modules
		assertThat(stored.getBillPatient().getCode()).isEqualTo(patient.getCode());
		assertThat(stored.getAdmission().getId()).isEqualTo(admission.getId());
		// calculated values
		assertThat(stored.getAmount()).isEqualByComparingTo("250.00");
		assertThat(stored.getBalance()).isEqualByComparingTo("150.00");
		assertThat(stored.getStatus()).isEqualTo("O");
		// child rows
		assertThat(billBrowserManager.getItems(stored.getId())).hasSize(2);
		assertThat(billBrowserManager.getPayments(stored.getId())).hasSize(1);
		// shows up in the pending list of this patient
		assertThat(billBrowserManager.getPendingBills(patient.getCode()))
			.extracting(Bill::getId).containsExactly(stored.getId());
	}

	@Test
	void settleBill_shouldCloseItAndRemoveItFromPendingList() throws Exception {
		Admission admission = admissionBrowserManager.newAdmission(openAdmission());
		List<BillPayments> firstPayment = new ArrayList<>();
		firstPayment.add(payment(TimeTools.getNow().minusHours(2), "100.00"));
		Bill bill = billBrowserManager.newBill(newOpenBill(admission), threeItems(), firstPayment);
		assertThat(billBrowserManager.getPendingBills(patient.getCode())).hasSize(1);

		// payments are REPLACED on update, so the caller must send old + new payments
		List<BillPayments> allPayments = new ArrayList<>();
		allPayments.add(payment(TimeTools.getNow().minusHours(2), "100.00"));
		allPayments.add(payment(TimeTools.getNow().minusMinutes(10), "150.00"));
		bill.setStatus("C");
		Bill closed = billBrowserManager.updateBill(bill, new ArrayList<>(), allPayments);

		assertThat(closed.getStatus()).isEqualTo("C");
		assertThat(closed.getBalance()).isEqualByComparingTo("0.00");
		assertThat(closed.getAmount()).isEqualByComparingTo("250.00");
		assertThat(billBrowserManager.getPayments(closed.getId())).hasSize(2);
		assertThat(billBrowserManager.getItems(closed.getId())).hasSize(2); // items kept
		assertThat(billBrowserManager.getPendingBills(patient.getCode())).isEmpty();
	}

	@Test
	void closeBillWithUnpaidBalance_shouldBeRejectedByBusinessRule() throws Exception {
		Admission admission = admissionBrowserManager.newAdmission(openAdmission());
		List<BillPayments> payments = new ArrayList<>();
		payments.add(payment(TimeTools.getNow().minusHours(1), "100.00"));
		Bill bill = billBrowserManager.newBill(newOpenBill(admission), threeItems(), payments);

		bill.setStatus("C"); // balance would still be 150.00
		List<BillPayments> samePayments = new ArrayList<>();
		samePayments.add(payment(TimeTools.getNow().minusHours(1), "100.00"));

		assertThatThrownBy(() -> billBrowserManager.updateBill(bill, new ArrayList<>(), samePayments))
			.isInstanceOf(OHDataValidationException.class);
	}

	@Test
	void pendingBills_shouldListOnlyOpenBillsOfThePatient() throws Exception {
		Admission admission = admissionBrowserManager.newAdmission(openAdmission());

		// bill 1: open (nothing paid)
		Bill open = billBrowserManager.newBill(newOpenBill(admission), threeItems(), new ArrayList<>());

		// bill 2: fully paid and closed
		Bill closedBill = newOpenBill(admission);
		closedBill.setStatus("C");
		List<BillItems> oneItem = new ArrayList<>();
		oneItem.add(item("P3", "X-ray", "80.00", 1));
		List<BillPayments> fullPayment = new ArrayList<>();
		fullPayment.add(payment(TimeTools.getNow().minusHours(1), "80.00"));
		billBrowserManager.newBill(closedBill, oneItem, fullPayment);

		List<Bill> pending = billBrowserManager.getPendingBills(patient.getCode());
		assertThat(pending).extracting(Bill::getId).containsExactly(open.getId());
		assertThat(pending.get(0).getBalance()).isEqualByComparingTo("250.00");
	}
}
