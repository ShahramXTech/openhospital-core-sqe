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
package org.isf.admission.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.isf.admission.model.Admission;
import org.isf.admission.service.AdmissionIoOperations;
import org.isf.disease.manager.DiseaseBrowserManager;
import org.isf.disease.model.Disease;
import org.isf.patient.model.Patient;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.isf.utils.exception.OHDataValidationException;
import org.isf.utils.time.TimeTools;
import org.isf.ward.model.Ward;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * White-box unit tests (Group 8 - Admission logic) for {@link AdmissionBrowserManager#validateAdmission(Admission, boolean)}.
 * <p>
 * Targets: null checks, date rules (future / discharge before admission), overlap with an earlier admission, diagnosis checks.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class AdmissionBrowserManagerWhiteBoxTest {

	@Mock
	private AdmissionIoOperations admissionIo;
	@Mock
	private DiseaseBrowserManager diseaseManager;

	private AdmissionBrowserManager manager;
	private Patient patient;
	private Disease disease;

	@BeforeEach
	void setUp() throws Exception {
		manager = new AdmissionBrowserManager(admissionIo, diseaseManager);
		patient = new Patient();
		disease = mock(Disease.class);
		when(disease.getCode()).thenReturn("D1");
		when(diseaseManager.getIpdInDiseaseByCode("D1")).thenReturn(disease);
		when(diseaseManager.getIpdOutDiseaseByCode("D1")).thenReturn(disease);
		when(admissionIo.getAdmissions(any(Patient.class))).thenReturn(new ArrayList<>());
	}

	@AfterEach
	void tearDown() {
		reset(admissionIo, diseaseManager);
		manager = null;
	}

	/** A valid, still-open admission (no discharge) of a normal ward, admitted two days ago. */
	private Admission openAdmission(LocalDateTime admissionDate) {
		Ward ward = mock(Ward.class);
		when(ward.getCode()).thenReturn("A");
		Admission admission = new Admission();
		admission.setWard(ward);
		admission.setPatient(patient);
		admission.setAdmDate(admissionDate);
		admission.setDiseaseIn(disease);
		return admission;
	}

	@Test
	void validateAdmission_validOpenAdmission_noException() {
		Admission admission = openAdmission(TimeTools.getNow().minusDays(2));

		assertThatCode(() -> manager.validateAdmission(admission, true)).doesNotThrowAnyException();
	}

	@Test
	void validateAdmission_missingWardDateAndPatient_throwsThreeErrors() {
		Admission admission = new Admission(); // ward, admission date and patient are all null

		assertThat(errorCount(() -> manager.validateAdmission(admission, true))).isEqualTo(3);
	}

	static Stream<Arguments> invalidDates() {
		// scenario, admission offset (days), discharge offset (days)
		return Stream.of(
						Arguments.of("admission date in the future", 2L, null),
						Arguments.of("discharge before admission", -2L, -3L),
						Arguments.of("discharge date in the future", -2L, 3L));
	}

	@ParameterizedTest(name = "{0} -> 1 error")
	@MethodSource("invalidDates")
	void validateAdmission_invalidDates_throwsOneError(String scenario, long admissionOffset, Long dischargeOffset) {
		Admission admission = openAdmission(TimeTools.getNow().plusDays(admissionOffset));
		if (dischargeOffset != null) {
			admission.setDisDate(TimeTools.getNow().plusDays(dischargeOffset));
			admission.setDiseaseOut1(disease); // a discharge needs a first diagnosis-out
		}

		assertThat(errorCount(() -> manager.validateAdmission(admission, true))).isEqualTo(1);
	}

	@Test
	void validateAdmission_overlapsPreviousAdmission_throwsOneError() throws Exception {
		// earlier stay: 10 days ago -> 5 days ago
		Admission previous = openAdmission(TimeTools.getNow().minusDays(10));
		previous.setId(1);
		previous.setDisDate(TimeTools.getNow().minusDays(5));
		when(admissionIo.getAdmissions(any(Patient.class))).thenReturn(List.of(previous));

		// new admission 7 days ago = inside the earlier stay
		Admission overlapping = openAdmission(TimeTools.getNow().minusDays(7));

		assertThat(errorCount(() -> manager.validateAdmission(overlapping, true))).isEqualTo(1);
	}

	/** Runs the call, checks it fails with a validation exception and returns how many error messages it carries. */
	private static int errorCount(ThrowingCallable call) {
		Throwable thrown = catchThrowable(call);
		assertThat(thrown).isInstanceOf(OHDataValidationException.class);
		return ((OHDataValidationException) thrown).getMessages().size();
	}
}
