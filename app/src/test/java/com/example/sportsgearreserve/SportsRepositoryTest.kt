package com.example.sportsgearreserve

import com.example.sportsgearreserve.data.IdFormats
import com.example.sportsgearreserve.data.SportsRepository
import com.example.sportsgearreserve.models.Reservation
import com.example.sportsgearreserve.models.ReservationStatus
import com.example.sportsgearreserve.models.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Phase 1 / Phase 4 tests for the reservation rules in the proposal:
 * overlapping windows (different dates, back-to-back), stock limits, invalid times and
 * quantities, cancellation permissions, status transitions, overdue display,
 * deactivation, and deletion restrictions.
 *
 * These run in the repository's local mode (no Firebase), with fresh sample data per test.
 */
class SportsRepositoryTest {

    companion object {
        private const val STUDENT_1 = "user_fornolles_17425546"
        private const val STUDENT_2 = "user_santos_17425001"
        private val RES_ID_FORMAT = Regex("RES-\\d{8}-\\d{4}")
    }

    private val hourMs = 3_600_000L
    private var now = 0L

    @Before
    fun setUp() {
        SportsRepository.resetLocalDataForTests()
        now = System.currentTimeMillis()
    }

    /** Calls createReservation and returns its result (delivered immediately in local mode). */
    private fun reserve(
        userId: String,
        equipmentId: String,
        quantity: Int,
        startAt: Long,
        endAt: Long
    ): Result<Reservation> {
        var captured: Result<Reservation>? = null
        SportsRepository.createReservation(userId, "Test Student $userId", equipmentId, quantity, startAt, endAt) {
            captured = it
        }
        return checkNotNull(captured) { "createReservation did not deliver a result" }
    }

    /** Sample reservation n (1-5) from the seed data; IDs follow RES-yyyyMMdd-NNNN. */
    private fun res(n: Int): String = SportsRepository.sampleReservationIds[n - 1]

    private fun find(reservationId: String): Reservation =
        SportsRepository.getAllReservations().first { it.reservationId == reservationId }

    // ------------------------------------------------------------------ sample data

    @Test
    fun seedDataLoaded() {
        assertEquals(3, SportsRepository.getUsers().size)
        assertTrue(SportsRepository.getUsers().any { it.role == UserRole.STAFF })
        assertEquals(6, SportsRepository.getAllEquipment(includeInactive = true).size)
        assertEquals(5, SportsRepository.getAllReservations().size)
    }

    // ------------------------------------------------------------------ availability (FR-04, BR-01, BR-02)

    @Test
    fun overlappingWindowDeductsReservedQuantity() {
        // sample 1: eq_1 (10 units), 2 units RESERVED from now+2h to now+5h
        val available = SportsRepository.calculateAvailableQuantity("eq_1", now + 3 * hourMs, now + 4 * hourMs)
        assertEquals(8, available)
    }

    @Test
    fun nonOverlappingWindowHasFullQuantity() {
        val available = SportsRepository.calculateAvailableQuantity("eq_1", now + 10 * hourMs, now + 12 * hourMs)
        assertEquals(10, available)
    }

    @Test
    fun backToBackWindowsDoNotOverlap() {
        // Starts exactly when sample 1 ends, and ends exactly when sample 1 starts
        assertEquals(10, SportsRepository.calculateAvailableQuantity("eq_1", now + 5 * hourMs, now + 7 * hourMs))
        assertEquals(10, SportsRepository.calculateAvailableQuantity("eq_1", now, now + 2 * hourMs))
    }

    @Test
    fun sameTimeOnDifferentDateDoesNotOverlap() {
        val nextDayStart = now + 2 * hourMs + 24 * hourMs
        val available = SportsRepository.calculateAvailableQuantity("eq_1", nextDayStart, nextDayStart + 3 * hourMs)
        assertEquals(10, available)
    }

    @Test
    fun issuedReservationsCountButCancelledAndReturnedDoNot() {
        // sample 2 ISSUED 1 unit of eq_3 (12 units) from now-1h to now+2h
        assertEquals(11, SportsRepository.calculateAvailableQuantity("eq_3", now, now + hourMs))
        // sample 5 CANCELLED eq_5 from now+24h to now+26h -> not counted
        assertEquals(5, SportsRepository.calculateAvailableQuantity("eq_5", now + 24 * hourMs, now + 25 * hourMs))
        // sample 4 RETURNED eq_4 -> not counted
        assertEquals(6, SportsRepository.calculateAvailableQuantity("eq_4", now - 23 * hourMs, now - 22 * hourMs))
    }

    // ------------------------------------------------------------------ creating reservations (FR-05)

    @Test
    fun createReservationSucceedsAndReducesAvailability() {
        val start = now + 30 * hourMs
        val result = reserve(STUDENT_1, "eq_3", 2, start, start + 2 * hourMs)

        assertTrue(result.isSuccess)
        val res = result.getOrThrow()
        assertEquals(ReservationStatus.RESERVED, res.status)
        assertEquals("eq_3", res.equipmentId)
        assertEquals(10, SportsRepository.calculateAvailableQuantity("eq_3", start, start + 2 * hourMs))
        assertTrue(SportsRepository.getReservationsForUser(STUDENT_1).any { it.reservationId == res.reservationId })
    }

    @Test
    fun reservationRejectedWhenStockRunsOut() {
        // eq_6 has 4 units, max 1 per student
        val start = now + 40 * hourMs
        val end = start + 2 * hourMs
        for (i in 1..4) {
            assertTrue("Booking $i should succeed", reserve("student_$i", "eq_6", 1, start, end).isSuccess)
        }
        val fifth = reserve("student_5", "eq_6", 1, start, end)
        assertTrue(fifth.isFailure)
        assertTrue(fifth.exceptionOrNull()!!.message!!.contains("Available units: 0"))
        assertEquals(0, SportsRepository.calculateAvailableQuantity("eq_6", start, end))
    }

    @Test
    fun partialOverlapAlsoCountsAgainstStock() {
        val start = now + 40 * hourMs
        for (i in 1..4) reserve("student_$i", "eq_6", 1, start, start + 2 * hourMs)
        // Overlaps the last hour of the full window
        val result = reserve("student_9", "eq_6", 1, start + hourMs, start + 3 * hourMs)
        assertTrue(result.isFailure)
    }

    @Test
    fun twoBookingsForSameItemAndTimeGetDifferentIds() {
        val start = now + 50 * hourMs
        val first = reserve(STUDENT_1, "eq_1", 1, start, start + hourMs).getOrThrow()
        val second = reserve(STUDENT_2, "eq_1", 1, start, start + hourMs).getOrThrow()
        assertNotEquals(first.reservationId, second.reservationId)
        assertEquals(8, SportsRepository.calculateAvailableQuantity("eq_1", start, start + hourMs))
    }

    // ------------------------------------------------------------------ validation (BR-03, BR-04)

    @Test
    fun quantityAboveMaxPerStudentIsRejected() {
        val start = now + 30 * hourMs
        val result = reserve(STUDENT_1, "eq_3", 3, start, start + hourMs) // max 2
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("maximum limit per student"))
    }

    @Test
    fun quantityBelowOneIsRejected() {
        val start = now + 30 * hourMs
        assertTrue(reserve(STUDENT_1, "eq_3", 0, start, start + hourMs).isFailure)
        assertTrue(reserve(STUDENT_1, "eq_3", -1, start, start + hourMs).isFailure)
    }

    @Test
    fun durationAboveMaximumIsRejected() {
        val start = now + 30 * hourMs
        val result = reserve(STUDENT_1, "eq_3", 1, start, start + 4 * hourMs) // max 3h
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("duration exceeds"))
    }

    @Test
    fun startTimeInThePastIsRejected() {
        val result = reserve(STUDENT_1, "eq_1", 1, now - 2 * hourMs, now - hourMs)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("future"))
    }

    @Test
    fun endTimeNotAfterStartIsRejected() {
        val start = now + 30 * hourMs
        assertTrue(reserve(STUDENT_1, "eq_1", 1, start, start).isFailure)
        assertTrue(reserve(STUDENT_1, "eq_1", 1, start, start - hourMs).isFailure)
    }

    @Test
    fun unknownEquipmentIsRejected() {
        val start = now + 30 * hourMs
        assertTrue(reserve(STUDENT_1, "eq_missing", 1, start, start + hourMs).isFailure)
    }

    // ------------------------------------------------------------------ deactivation (FR-08, BR-06)

    @Test
    fun deactivatedEquipmentCannotBeReservedButKeepsHistory() {
        val start = now + 30 * hourMs
        SportsRepository.toggleEquipmentActive("eq_1")

        assertFalse(SportsRepository.getEquipmentById("eq_1")!!.isActive)
        assertFalse(SportsRepository.getAllEquipment().any { it.equipmentId == "eq_1" })
        assertEquals(0, SportsRepository.calculateAvailableQuantity("eq_1", start, start + hourMs))
        assertTrue(reserve(STUDENT_1, "eq_1", 1, start, start + hourMs).isFailure)
        // Existing reservation history is preserved
        assertNotNull(find(res(1)))

        SportsRepository.toggleEquipmentActive("eq_1")
        assertTrue(reserve(STUDENT_1, "eq_1", 1, start, start + hourMs).isSuccess)
    }

    // ------------------------------------------------------------------ cancellation (FR-07, FR-12, BR-06)

    @Test
    fun studentCanCancelOwnReservationBeforeStartAndUnitsAreFreed() {
        val result = SportsRepository.cancelReservationByStudent(res(1), STUDENT_1)
        assertTrue(result.isSuccess)
        assertEquals(ReservationStatus.CANCELLED, find(res(1)).status)
        assertEquals(10, SportsRepository.calculateAvailableQuantity("eq_1", now + 3 * hourMs, now + 4 * hourMs))
    }

    @Test
    fun studentCannotCancelSomeoneElsesReservation() {
        val result = SportsRepository.cancelReservationByStudent(res(1), STUDENT_2)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(ReservationStatus.RESERVED, find(res(1)).status)
    }

    @Test
    fun studentCannotCancelAfterStartTime() {
        SportsRepository.insertReservationForTests(
            Reservation(
                reservationId = "res_started",
                userId = STUDENT_1,
                studentName = "Test",
                equipmentId = "eq_1",
                equipmentName = "Basketball (Molten GG7X)",
                quantity = 1,
                startAt = now - hourMs,
                endAt = now + hourMs,
                status = ReservationStatus.RESERVED
            )
        )
        val result = SportsRepository.cancelReservationByStudent("res_started", STUDENT_1)
        assertTrue(result.isFailure)
        assertEquals(ReservationStatus.RESERVED, find("res_started").status)
    }

    @Test
    fun issuedReservationCannotBeCancelled() {
        assertTrue(SportsRepository.cancelReservationByStudent(res(2), STUDENT_1).isFailure)
        assertTrue(SportsRepository.cancelReservationByStaff(res(2), "Changed plans").isFailure)
        assertEquals(ReservationStatus.ISSUED, find(res(2)).status)
    }

    @Test
    fun staffCancellationRequiresReasonAndStoresIt() {
        assertTrue(SportsRepository.cancelReservationByStaff(res(1), "   ").isFailure)
        assertEquals(ReservationStatus.RESERVED, find(res(1)).status)

        assertTrue(SportsRepository.cancelReservationByStaff(res(1), "Court closed for maintenance").isSuccess)
        val res = find(res(1))
        assertEquals(ReservationStatus.CANCELLED, res.status)
        assertEquals("Court closed for maintenance", res.cancelReason)
    }

    // ------------------------------------------------------------------ status transitions (FR-10, BR-05)

    @Test
    fun validTransitionsReservedToIssuedToReturned() {
        assertTrue(SportsRepository.issueReservation(res(1)).isSuccess)
        assertEquals(ReservationStatus.ISSUED, find(res(1)).status)
        assertNotNull(find(res(1)).issuedAt)

        assertTrue(SportsRepository.returnReservation(res(1)).isSuccess)
        assertEquals(ReservationStatus.RETURNED, find(res(1)).status)
        assertNotNull(find(res(1)).returnedAt)
        // Returned units are available again
        assertEquals(10, SportsRepository.calculateAvailableQuantity("eq_1", now + 3 * hourMs, now + 4 * hourMs))
    }

    @Test
    fun invalidTransitionsAreRejected() {
        // Cannot return something that was never issued
        assertTrue(SportsRepository.returnReservation(res(1)).isFailure)
        // Cannot issue something already issued
        assertTrue(SportsRepository.issueReservation(res(2)).isFailure)
        // RETURNED and CANCELLED are terminal
        assertTrue(SportsRepository.issueReservation(res(4)).isFailure)
        assertTrue(SportsRepository.returnReservation(res(4)).isFailure)
        assertTrue(SportsRepository.issueReservation(res(5)).isFailure)
        assertTrue(SportsRepository.cancelReservationByStaff(res(5), "Again").isFailure)
    }

    // ------------------------------------------------------------------ overdue (FR-11)

    @Test
    fun overdueIsDerivedFromIssuedAndPastEndTime() {
        assertTrue(find(res(3)).isOverdue)           // ISSUED, ended 2h ago
        assertEquals("OVERDUE", find(res(3)).displayStatus)
        assertFalse(find(res(2)).isOverdue)          // ISSUED, ends in 2h
        assertFalse(find(res(4)).isOverdue)          // RETURNED
        assertEquals(ReservationStatus.ISSUED, find(res(3)).status) // OVERDUE is not stored

        SportsRepository.returnReservation(res(3))
        assertFalse(find(res(3)).isOverdue)
    }

    // ------------------------------------------------------------------ deletion (FR-08)

    @Test
    fun equipmentWithReservationsCannotBeDeleted() {
        val result = SportsRepository.deleteEquipment("eq_1")
        assertTrue(result.isFailure)
        assertNotNull(SportsRepository.getEquipmentById("eq_1"))
    }

    @Test
    fun equipmentWithoutReservationsCanBeDeleted() {
        // eq_6 has no reservations in the sample data
        assertTrue(SportsRepository.deleteEquipment("eq_6").isSuccess)
        assertEquals(null, SportsRepository.getEquipmentById("eq_6"))
    }

    @Test
    fun onlyFinishedReservationsCanBeDeleted() {
        assertTrue(SportsRepository.deleteReservation(res(1)).isFailure) // RESERVED
        assertTrue(SportsRepository.deleteReservation(res(2)).isFailure) // ISSUED
        assertTrue(SportsRepository.deleteReservation(res(4)).isSuccess) // RETURNED
        assertTrue(SportsRepository.deleteReservation(res(5)).isSuccess) // CANCELLED
        assertEquals(3, SportsRepository.getAllReservations().size)
    }

    // ------------------------------------------------------------------ equipment management (FR-08)

    @Test
    fun equipmentValidation() {
        assertTrue(SportsRepository.saveEquipment(null, "", "Balls", "", 5, 1, 2).isFailure)
        assertTrue(SportsRepository.saveEquipment(null, "Football", "Balls", "", 0, 1, 2).isFailure)
        assertTrue(SportsRepository.saveEquipment(null, "Football", "Balls", "", 3, 5, 2).isFailure)

        val created = SportsRepository.saveEquipment(null, "Football", "Balls", "Size 5", 6, 2, 3)
        assertTrue(created.isSuccess)
        val id = created.getOrThrow().equipmentId
        assertTrue(SportsRepository.getAllEquipment().any { it.equipmentId == id })

        val edited = SportsRepository.saveEquipment(id, "Football", "Balls", "Size 5", 8, 2, 3)
        assertEquals(8, edited.getOrThrow().totalQuantity)
    }

    // ------------------------------------------------------------------ naming conventions

    @Test
    fun userDocumentIdsAreReadable() {
        assertEquals("user_fornolles_23231212", IdFormats.userDocId("Fornolles", "23231212"))
        assertEquals("user_delacruz_232312121", IdFormats.userDocId("Dela Cruz", "23-2312-121"))
        assertEquals("user_nino_17425546", IdFormats.userDocId("Niño", "17425546"))
        assertNull(IdFormats.userDocId("   ", "17425546"))
        assertNull(IdFormats.userDocId("Santos", "--"))
        assertTrue(SportsRepository.getUsers().all { it.userId.matches(Regex("user_[a-z0-9]+_[a-z0-9]+")) })
    }

    @Test
    fun reservationIdsFollowFormat() {
        assertEquals("RES-20261203-0001", IdFormats.reservationId("20261203", 1))
        assertEquals("RES-20261203-0042", IdFormats.reservationId("20261203", 42))
        assertEquals("reservations_20261203", IdFormats.counterDocId("20261203"))
        assertEquals(7L, IdFormats.reservationNumber("RES-20261203-0007", "20261203"))
        assertNull(IdFormats.reservationNumber("RES-20261204-0007", "20261203"))
        assertTrue(SportsRepository.getAllReservations().all { it.reservationId.matches(RES_ID_FORMAT) })
    }

    @Test
    fun newReservationsGetNextNumberForTheDay() {
        val start = now + 30 * hourMs
        val first = reserve(STUDENT_1, "eq_6", 1, start, start + hourMs).getOrThrow()
        val second = reserve(STUDENT_2, "eq_6", 1, start, start + hourMs).getOrThrow()
        val today = IdFormats.dateKey(first.createdAt)

        assertTrue(first.reservationId.matches(RES_ID_FORMAT))
        assertTrue(first.reservationId.startsWith("RES-$today-"))
        val n1 = checkNotNull(IdFormats.reservationNumber(first.reservationId, today))
        val n2 = checkNotNull(IdFormats.reservationNumber(second.reservationId, today))
        assertEquals(n1 + 1, n2)
    }
}
