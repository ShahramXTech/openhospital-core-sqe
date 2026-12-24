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
package org.isf.patient.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.LocalDate;
import java.util.stream.Stream;

import org.isf.accounting.manager.BillBrowserManager;
import org.isf.admission.manager.AdmissionBrowserManager;
import org.isf.patient.model.Patient;
import org.isf.patient.service.PatientIoOperations;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.isf.utils.exception.OHDataValidationException;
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
 * White-box unit tests (Group 8 - Patient age logic) for {@link PatientBrowserManager}.
 * <p>
 * Targets: validatePatient (4 decisions) and the private checkAge rule (age 0..200 and birth date not null / not in the future).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class PatientBrowserManagerWhiteBoxTest {

	@Mock
	private PatientIoOperations patientIo;
	@Mock
	private AdmissionBrowserManager admissionManager;
	@Mock
	private BillBrowserManager billManager;

	private PatientBrowserManager manager;

	@BeforeEach
	void setUp() {
		manager = new PatientBrowserManager(patientIo, admissionManager, billManager, java.util.List.of());
	}

	@AfterEach
	void tearDown() {
		manager = null;
	}

	private static Patient patient(String first, String second, char sex, LocalDate birthDate) {
		Patient patient = new Patient();
		patient.setFirstName(first);
		patient.setSecondName(second);
		patient.setSex(sex);
		patient.setBirthDate(birthDate);
		return patient;
	}

	@Test
	void validatePatient_validPatient_noException() {
		Patient patient = patient("Ali", "Khan", 'M', LocalDate.now().minusYears(30));

		assertThatCode(() -> manager.validatePatient(patient)).doesNotThrowAnyException();
		assertThat(patient.getAge()).isEqualTo(30);
	}

	static Stream<Arguments> birthDates() {
		LocalDate today = LocalDate.now();
		return Stream.of(
						Arguments.of("born today (age 0)", today, true),
						Arguments.of("age 1", today.minusYears(1), true),
						Arguments.of("age 200 (upper boundary)", today.minusYears(200), true),
						Arguments.of("age 201 (just over)", today.minusYears(201), false),
						Arguments.of("born tomorrow (future)", today.plusDays(1), false),
						Arguments.of("no birth date", null, false));
	}

	@ParameterizedTest(name = "{0} -> valid = {2}")
	@MethodSource("birthDates")
	void validatePatient_ageBoundaries(String scenario, LocalDate birthDate, boolean valid) {
		Patient patient = patient("Ali", "Khan", 'M', birthDate);

		if (valid) {
			assertThatCode(() -> manager.validatePatient(patient)).doesNotThrowAnyException();
		} else {
			assertThat(errorCount(() -> manager.validatePatient(patient))).isEqualTo(1);
		}
	}

	@Test
	void validatePatient_allMandatoryFieldsMissing_collectsFourErrors() {
		// empty first name, empty second name, no birth date (invalid age), sex not selected
		Patient patient = patient("", "", ' ', null);

		assertThat(errorCount(() -> manager.validatePatient(patient))).isEqualTo(4);
	}

	/** Runs the call, checks it fails with a validation exception and returns how many error messages it carries. */
	private static int errorCount(ThrowingCallable call) {
		Throwable thrown = catchThrowable(call);
		assertThat(thrown).isInstanceOf(OHDataValidationException.class);
		return ((OHDataValidationException) thrown).getMessages().size();
	}
}
