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

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;

import org.isf.admission.model.Admission;
import org.isf.admission.service.AdmissionIoOperations;
import org.isf.disease.manager.DiseaseBrowserManager;
import org.isf.disease.model.Disease;
import org.isf.patient.model.Patient;
import org.isf.utils.time.TimeTools;
import org.isf.ward.model.Ward;
import org.junit.jupiter.api.Test;

/**
 * Defect found by white-box (control-flow) analysis of AdmissionBrowserManager#validateAdmission, abort-date rule (maternity ward "M").
 * <p>
 * The condition {@code ... || abortDate.isBefore(visitDate) || ...} is evaluated even when {@code visitDate} is null, and
 * {@code LocalDateTime.isBefore(null)} throws a NullPointerException instead of a validation message.
 * <p>
 * This test is NOT part of the normal suite: it FAILS until the defect is fixed. Run it on its own to reproduce the bug.
 */
public class KnownDefectsWhiteBoxTest {

	@Test
	void validateAdmission_maternityWard_abortDateWithoutVisitDate_mustNotThrowNullPointerException() throws Exception {
		AdmissionIoOperations admissionIo = mock(AdmissionIoOperations.class);
		DiseaseBrowserManager diseaseManager = mock(DiseaseBrowserManager.class);
		Disease disease = mock(Disease.class);
		when(disease.getCode()).thenReturn("D1");
		when(diseaseManager.getIpdInDiseaseByCode("D1")).thenReturn(disease);
		when(admissionIo.getAdmissions(any(Patient.class))).thenReturn(new ArrayList<>());
		AdmissionBrowserManager manager = new AdmissionBrowserManager(admissionIo, diseaseManager);

		Ward maternity = mock(Ward.class);
		when(maternity.getCode()).thenReturn("M");
		Admission admission = new Admission();
		admission.setWard(maternity);
		admission.setPatient(new Patient());
		admission.setAdmDate(TimeTools.getNow().minusDays(3));
		admission.setDiseaseIn(disease);
		admission.setAbortDate(TimeTools.getNow().minusDays(1)); // abort date set, visit date NOT set

		// Expected: a normal result (valid, or a validation error). Actual: NullPointerException.
		assertThatCode(() -> manager.validateAdmission(admission, true)).doesNotThrowAnyException();
	}
}
