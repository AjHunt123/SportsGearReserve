package com.example.sportsgearreserve.data

import com.example.sportsgearreserve.models.BookingSlot
import com.example.sportsgearreserve.models.Equipment
import com.example.sportsgearreserve.models.Reservation
import com.example.sportsgearreserve.models.ReservationStatus
import com.example.sportsgearreserve.models.User
import com.example.sportsgearreserve.models.UserRole
import java.util.UUID

/**
 * Single source of data for the screens.
 *
 * - On a phone (Firebase available): lists are filled by Firestore listeners that start
 *   when a user signs in (startSession) and stop when they sign out (endSession).
 *   Firestore is the source of truth; nothing is seeded or uploaded automatically.
 * - In plain JVM unit tests (Firebase not available): the repository runs in local mode
 *   with in-memory sample data, so every business rule can be tested without a device.
 *
 * All business rules (BR-01 to BR-06) are checked here before anything is written, and
 * the Firestore security rules enforce them again on the server.
 */
object SportsRepository {

    private val users = mutableListOf<User>()
    private val equipmentList = mutableListOf<Equipment>()
    private val reservations = mutableListOf<Reservation>()
    private val activeSlots = mutableListOf<BookingSlot>()

    // Declared before init {} so seedMockData() is not overwritten by this initializer
    /** IDs of the 5 sample reservations, in the order listed in seedMockData (tests use these). */
    internal var sampleReservationIds: List<String> = emptyList()
        private set

    // Screens register here so they can redraw when Firestore sends new data
    private val changeListeners = mutableListOf<() -> Unit>()

    /** Set by the main activities to show background save errors as a Toast. */
    var onSyncError: ((String) -> Unit)? = null

    private val firebaseMode: Boolean
    private var sessionUser: User? = null
    private val listenerRemovers = mutableListOf<() -> Unit>()

    init {
        firebaseMode = try {
            FirebaseManager.ensureAvailable()
            true
        } catch (_: Throwable) {
            false
        }
        if (!firebaseMode) seedMockData()
    }

    fun isUsingFirebase(): Boolean = firebaseMode

    // ------------------------------------------------------------------
    // Change listeners
    // ------------------------------------------------------------------

    fun addChangeListener(listener: () -> Unit) {
        if (!changeListeners.contains(listener)) changeListeners.add(listener)
    }

    fun removeChangeListener(listener: () -> Unit) {
        changeListeners.remove(listener)
    }

    private fun notifyChanged() {
        changeListeners.toList().forEach { it() }
    }

    private fun reportError(message: String) {
        onSyncError?.invoke(message)
    }

    // ------------------------------------------------------------------
    // Session (Firestore listeners)
    // ------------------------------------------------------------------

    /**
     * Starts listening to Firestore for the signed-in user. Staff receive all
     * reservations; students receive only their own. Safe to call more than once.
     */
    fun startSession(user: User) {
        if (!firebaseMode) return
        if (sessionUser?.userId == user.userId && listenerRemovers.isNotEmpty()) return
        endSession()
        sessionUser = user

        listenerRemovers += FirebaseManager.listenToEquipment(
            onUpdate = { list ->
                equipmentList.replaceWith(list)
                notifyChanged()
            },
            onError = ::reportError
        )
        listenerRemovers += FirebaseManager.listenToReservations(
            ownerUid = if (user.role == UserRole.STAFF) null else user.authUid,
            onUpdate = { list ->
                reservations.replaceWith(list)
                notifyChanged()
            },
            onError = ::reportError
        )
        listenerRemovers += FirebaseManager.listenToActiveSlots(
            onUpdate = { list ->
                activeSlots.replaceWith(list)
                notifyChanged()
            },
            onError = ::reportError
        )
    }

    /** Stops all listeners and clears cached data (called on logout). */
    fun endSession() {
        listenerRemovers.forEach { remove -> remove() }
        listenerRemovers.clear()
        sessionUser = null
        if (firebaseMode) {
            equipmentList.clear()
            reservations.clear()
            activeSlots.clear()
        }
    }

    private fun <T> MutableList<T>.replaceWith(items: List<T>) {
        clear()
        addAll(items)
    }

    // ------------------------------------------------------------------
    // Users (local/test mode only; real accounts live in Firebase)
    // ------------------------------------------------------------------

    fun getUsers(): List<User> = users.toList()

    // ------------------------------------------------------------------
    // Equipment
    // ------------------------------------------------------------------

    fun getAllEquipment(includeInactive: Boolean = false): List<Equipment> {
        val sorted = equipmentList.sortedBy { it.name.lowercase() }
        return if (includeInactive) sorted else sorted.filter { it.isActive }
    }

    fun getEquipmentById(equipmentId: String): Equipment? =
        equipmentList.find { it.equipmentId == equipmentId }

    fun getCategories(): List<String> {
        val categories = equipmentList.filter { it.isActive }.map { it.category }.distinct().sorted()
        return listOf("All") + categories
    }

    fun saveEquipment(
        equipmentId: String?,
        name: String,
        category: String,
        description: String,
        totalQuantity: Int,
        maxPerStudent: Int,
        maxDurationHours: Int
    ): Result<Equipment> {
        if (name.isBlank() || category.isBlank()) {
            return Result.failure(IllegalArgumentException("Name and category are required."))
        }
        if (totalQuantity <= 0 || maxPerStudent <= 0 || maxDurationHours <= 0) {
            return Result.failure(IllegalArgumentException("Quantities and duration limits must be greater than zero."))
        }
        if (maxPerStudent > totalQuantity) {
            return Result.failure(IllegalArgumentException("Max per student cannot be greater than the total quantity."))
        }

        val saved = if (equipmentId.isNullOrBlank()) {
            Equipment(
                equipmentId = "eq_${UUID.randomUUID().toString().take(6)}",
                name = name.trim(),
                category = category.trim(),
                description = description.trim(),
                totalQuantity = totalQuantity,
                maxPerStudent = maxPerStudent,
                maxDurationHours = maxDurationHours,
                isActive = true
            ).also { equipmentList.add(it) }
        } else {
            val index = equipmentList.indexOfFirst { it.equipmentId == equipmentId }
            if (index == -1) return Result.failure(IllegalArgumentException("Equipment not found."))
            equipmentList[index].copy(
                name = name.trim(),
                category = category.trim(),
                description = description.trim(),
                totalQuantity = totalQuantity,
                maxPerStudent = maxPerStudent,
                maxDurationHours = maxDurationHours
            ).also { equipmentList[index] = it }
        }

        if (firebaseMode) FirebaseManager.saveEquipment(saved, ::reportError)
        return Result.success(saved)
    }

    /** Deactivated equipment cannot be reserved, but its reservation history is kept (BR-06). */
    fun toggleEquipmentActive(equipmentId: String): Result<Equipment> {
        val index = equipmentList.indexOfFirst { it.equipmentId == equipmentId }
        if (index == -1) return Result.failure(IllegalArgumentException("Equipment not found."))

        val updated = equipmentList[index].let { it.copy(isActive = !it.isActive) }
        equipmentList[index] = updated
        if (firebaseMode) FirebaseManager.saveEquipment(updated, ::reportError)
        return Result.success(updated)
    }

    /** Equipment can be deleted only when no reservation record refers to it (FR-08, BR-06). */
    fun deleteEquipment(equipmentId: String): Result<Unit> {
        if (equipmentList.none { it.equipmentId == equipmentId }) {
            return Result.failure(IllegalArgumentException("Equipment not found."))
        }
        val isReferenced = reservations.any { it.equipmentId == equipmentId } ||
            activeSlots.any { it.equipmentId == equipmentId }
        if (isReferenced) {
            return Result.failure(IllegalStateException("Cannot delete equipment because existing reservation records refer to it. Deactivate the equipment instead."))
        }
        equipmentList.removeAll { it.equipmentId == equipmentId }
        if (firebaseMode) FirebaseManager.deleteEquipment(equipmentId, ::reportError)
        return Result.success(Unit)
    }

    // ------------------------------------------------------------------
    // Availability (FR-03, FR-04, BR-01, BR-02)
    // ------------------------------------------------------------------

    /**
     * Available = totalQuantity minus the quantities of RESERVED and ISSUED bookings for
     * the same equipment whose windows overlap [startAt, endAt). Back-to-back windows do
     * not overlap. CANCELLED and RETURNED bookings are not counted.
     */
    fun calculateAvailableQuantity(
        equipmentId: String,
        startAt: Long,
        endAt: Long,
        excludeReservationId: String? = null
    ): Int {
        val eq = getEquipmentById(equipmentId) ?: return 0
        if (!eq.isActive) return 0

        val bookings = if (firebaseMode) {
            activeSlots.toList()
        } else {
            reservations.map { BookingSlot.from(it) }.filter { it.active }
        }
        val used = bookings
            .filter { it.equipmentId == equipmentId && it.reservationId != excludeReservationId }
            .filter { it.overlaps(startAt, endAt) }
            .sumOf { it.quantity }
        return (eq.totalQuantity - used).coerceAtLeast(0)
    }

    /**
     * Checks BR-03 and BR-04 for a new reservation. Returns an error message, or null if
     * the request is valid. Availability (BR-01) is checked separately.
     */
    fun validateReservationRequest(
        equipment: Equipment,
        quantity: Int,
        startAt: Long,
        endAt: Long,
        now: Long = System.currentTimeMillis()
    ): String? {
        if (!equipment.isActive) return "Equipment is deactivated and unavailable for reservation."
        if (startAt < now - 60_000) return "Reservation start time must be in the future."
        if (endAt <= startAt) return "End time must be later than start time."
        if ((endAt - startAt) > equipment.maxDurationHours * 3_600_000L) {
            return "Reservation duration exceeds maximum allowed (${equipment.maxDurationHours} hours)."
        }
        if (quantity < 1) return "Quantity must be at least 1."
        if (quantity > equipment.maxPerStudent) {
            return "Requested quantity exceeds maximum limit per student (${equipment.maxPerStudent} units)."
        }
        return null
    }

    // ------------------------------------------------------------------
    // Reservations
    // ------------------------------------------------------------------

    fun getReservationsForUser(userId: String): List<Reservation> =
        reservations.filter { it.userId == userId }.sortedByDescending { it.createdAt }

    fun getAllReservations(): List<Reservation> =
        reservations.sortedByDescending { it.createdAt }

    /**
     * Creates a reservation (FR-05). Rules are checked locally first for a fast answer;
     * on a phone the save then goes through FirebaseManager.createReservationSafely,
     * which re-checks stock on the server inside a transaction. The result is delivered
     * through onResult (immediately in local mode).
     */
    fun createReservation(
        userId: String,
        studentName: String,
        equipmentId: String,
        quantity: Int,
        startAt: Long,
        endAt: Long,
        ownerUid: String = "",
        onResult: (Result<Reservation>) -> Unit
    ) {
        val eq = getEquipmentById(equipmentId)
        if (eq == null) {
            onResult(Result.failure(IllegalArgumentException("Equipment not found.")))
            return
        }

        val error = validateReservationRequest(eq, quantity, startAt, endAt)
        if (error != null) {
            onResult(Result.failure(IllegalArgumentException(error)))
            return
        }

        val availableStock = calculateAvailableQuantity(equipmentId, startAt, endAt)
        if (quantity > availableStock) {
            onResult(Result.failure(IllegalStateException(
                "Insufficient stock available for the requested time window. Available units: $availableStock."
            )))
            return
        }

        val now = System.currentTimeMillis()
        val newReservation = Reservation(
            // Final RES-yyyyMMdd-NNNN number is assigned when it is saved
            reservationId = if (firebaseMode) "" else nextLocalReservationId(now),
            userId = userId,
            ownerUid = ownerUid,
            studentName = studentName,
            equipmentId = equipmentId,
            equipmentName = eq.name,
            quantity = quantity,
            startAt = startAt,
            endAt = endAt,
            status = ReservationStatus.RESERVED,
            createdAt = now
        )

        if (!firebaseMode) {
            reservations.add(0, newReservation)
            onResult(Result.success(newReservation))
            return
        }

        FirebaseManager.createReservationSafely(newReservation, eq.totalQuantity, onResult = { result ->
            result.fold(
                onSuccess = { saved ->
                    // Show it right away; the Firestore listener will confirm it shortly.
                    if (reservations.none { it.reservationId == saved.reservationId }) {
                        reservations.add(0, saved)
                    }
                    if (activeSlots.none { it.reservationId == saved.reservationId }) {
                        activeSlots.add(BookingSlot.from(saved))
                    }
                    notifyChanged()
                    onResult(Result.success(saved))
                },
                onFailure = { e -> onResult(Result.failure(e)) }
            )
        })
    }

    /**
     * Local/test mode only: next RES-yyyyMMdd-NNNN for the day the booking is made.
     * (On a phone the number comes from Firestore counters/ inside the save transaction.)
     */
    private fun nextLocalReservationId(createdAt: Long): String {
        val dateKey = IdFormats.dateKey(createdAt)
        val last = reservations.mapNotNull { IdFormats.reservationNumber(it.reservationId, dateKey) }
            .maxOrNull() ?: 0L
        return IdFormats.reservationId(dateKey, last + 1)
    }

    /** Student cancels their own RESERVED booking before startAt (FR-07, BR-05, BR-06). */
    fun cancelReservationByStudent(reservationId: String, userId: String): Result<Unit> {
        val index = reservations.indexOfFirst { it.reservationId == reservationId }
        if (index == -1) return Result.failure(IllegalArgumentException("Reservation not found."))

        val res = reservations[index]
        if (res.userId != userId) {
            return Result.failure(SecurityException("You can only cancel your own reservations."))
        }
        if (res.status != ReservationStatus.RESERVED) {
            return Result.failure(IllegalStateException("Only RESERVED bookings can be cancelled."))
        }
        if (res.startAt <= System.currentTimeMillis()) {
            return Result.failure(IllegalStateException("Cannot cancel a reservation that has already reached or passed its start time."))
        }

        val reason = "Cancelled by student before start time"
        applyStatusChange(
            index,
            res.copy(status = ReservationStatus.CANCELLED, cancelReason = reason),
            mapOf("status" to ReservationStatus.CANCELLED.name, "cancelReason" to reason),
            freesUnits = true
        )
        return Result.success(Unit)
    }

    /** Staff marks RESERVED as ISSUED at pickup (FR-10, BR-05). */
    fun issueReservation(reservationId: String): Result<Unit> {
        val index = reservations.indexOfFirst { it.reservationId == reservationId }
        if (index == -1) return Result.failure(IllegalArgumentException("Reservation not found."))

        val res = reservations[index]
        if (res.status != ReservationStatus.RESERVED) {
            return Result.failure(IllegalStateException("Only RESERVED bookings can be marked as ISSUED."))
        }

        val now = System.currentTimeMillis()
        applyStatusChange(
            index,
            res.copy(status = ReservationStatus.ISSUED, issuedAt = now),
            mapOf("status" to ReservationStatus.ISSUED.name, "issuedAt" to now),
            freesUnits = false
        )
        return Result.success(Unit)
    }

    /** Staff marks ISSUED as RETURNED when the equipment comes back (FR-10, BR-05). */
    fun returnReservation(reservationId: String): Result<Unit> {
        val index = reservations.indexOfFirst { it.reservationId == reservationId }
        if (index == -1) return Result.failure(IllegalArgumentException("Reservation not found."))

        val res = reservations[index]
        if (res.status != ReservationStatus.ISSUED) {
            return Result.failure(IllegalStateException("Only ISSUED equipment can be marked as RETURNED."))
        }

        val now = System.currentTimeMillis()
        applyStatusChange(
            index,
            res.copy(status = ReservationStatus.RETURNED, returnedAt = now),
            mapOf("status" to ReservationStatus.RETURNED.name, "returnedAt" to now),
            freesUnits = true
        )
        return Result.success(Unit)
    }

    /** Staff cancels a RESERVED booking with a reason shown to the student (FR-12). */
    fun cancelReservationByStaff(reservationId: String, reason: String): Result<Unit> {
        if (reason.isBlank()) {
            return Result.failure(IllegalArgumentException("A cancellation reason must be provided."))
        }
        val index = reservations.indexOfFirst { it.reservationId == reservationId }
        if (index == -1) return Result.failure(IllegalArgumentException("Reservation not found."))

        val res = reservations[index]
        if (res.status != ReservationStatus.RESERVED) {
            return Result.failure(IllegalStateException("Only RESERVED bookings can be cancelled."))
        }

        val cleanReason = reason.trim()
        applyStatusChange(
            index,
            res.copy(status = ReservationStatus.CANCELLED, cancelReason = cleanReason),
            mapOf("status" to ReservationStatus.CANCELLED.name, "cancelReason" to cleanReason),
            freesUnits = true
        )
        return Result.success(Unit)
    }

    /** Staff removes a finished (RETURNED or CANCELLED) record. */
    fun deleteReservation(reservationId: String): Result<Unit> {
        val index = reservations.indexOfFirst { it.reservationId == reservationId }
        if (index == -1) return Result.failure(IllegalArgumentException("Reservation not found."))

        val res = reservations[index]
        if (res.status != ReservationStatus.RETURNED && res.status != ReservationStatus.CANCELLED) {
            return Result.failure(IllegalStateException("Only CANCELLED or RETURNED activity records can be deleted."))
        }

        reservations.removeAt(index)
        if (firebaseMode) FirebaseManager.deleteReservation(reservationId, ::reportError)
        return Result.success(Unit)
    }

    private fun applyStatusChange(
        index: Int,
        updated: Reservation,
        firestoreFields: Map<String, Any?>,
        freesUnits: Boolean
    ) {
        reservations[index] = updated
        if (!firebaseMode) return

        val hasActiveSlot = activeSlots.any { it.reservationId == updated.reservationId }
        if (freesUnits) activeSlots.removeAll { it.reservationId == updated.reservationId }
        FirebaseManager.updateReservation(
            reservationId = updated.reservationId,
            fields = firestoreFields,
            deactivateSlot = freesUnits && hasActiveSlot,
            onError = ::reportError
        )
    }

    // ------------------------------------------------------------------
    // Local sample data (unit tests / no Firebase only)
    // ------------------------------------------------------------------

    /** Resets the in-memory sample data so each unit test starts clean. Local mode only. */
    internal fun resetLocalDataForTests() {
        if (firebaseMode) return
        users.clear()
        equipmentList.clear()
        reservations.clear()
        seedMockData()
    }

    /** Adds a reservation directly (for test cases such as "already started"). Local mode only. */
    internal fun insertReservationForTests(reservation: Reservation) {
        if (firebaseMode) return
        reservations.add(reservation)
    }

    private fun seedMockData() {
        val student1 = User(
            userId = "user_fornolles_17425546",
            authUid = "uid_sample_student_1",
            prefix = "Mr.",
            firstName = "Aljohn",
            lastName = "Fornolles",
            email = "student@uc.edu.ph",
            studentId = "17425546",
            role = UserRole.STUDENT
        )
        val student2 = User(
            userId = "user_santos_17425001",
            authUid = "uid_sample_student_2",
            prefix = "Ms.",
            firstName = "Maria",
            middleName = "Clara",
            lastName = "Santos",
            email = "maria@uc.edu.ph",
            studentId = "17425001",
            role = UserRole.STUDENT
        )
        val staff1 = User(
            userId = "user_admin_staff0001",
            authUid = "uid_sample_staff_1",
            prefix = "Mr.",
            firstName = "Sports Office",
            lastName = "Admin",
            email = "staff@uc.edu.ph",
            role = UserRole.STAFF
        )
        users.addAll(listOf(student1, student2, staff1))

        val eq1 = Equipment("eq_1", "Basketball (Molten GG7X)", "Balls",
            "Official size 7 indoor/outdoor synthetic leather basketball.", totalQuantity = 10, maxPerStudent = 2, maxDurationHours = 4)
        val eq2 = Equipment("eq_2", "Volleyball (Mikasa V200W)", "Balls",
            "Official competition 18-panel aerodynamically designed volleyball.", totalQuantity = 8, maxPerStudent = 2, maxDurationHours = 4)
        val eq3 = Equipment("eq_3", "Badminton Racket (Yonex Astrox)", "Rackets",
            "Lightweight graphite badminton racket suitable for practice.", totalQuantity = 12, maxPerStudent = 2, maxDurationHours = 3)
        val eq4 = Equipment("eq_4", "Table Tennis Paddle (Butterfly)", "Rackets",
            "Standard table tennis paddle with ITTF-approved rubber.", totalQuantity = 6, maxPerStudent = 2, maxDurationHours = 2)
        val eq5 = Equipment("eq_5", "Tournament Chess Set", "Board Games",
            "Weighted plastic chess pieces with foldable vinyl board.", totalQuantity = 5, maxPerStudent = 1, maxDurationHours = 4)
        val eq6 = Equipment("eq_6", "Fencing Protective Mask", "Protective Gear",
            "CE 350N rated mesh fencing mask for PE practice.", totalQuantity = 4, maxPerStudent = 1, maxDurationHours = 3)
        equipmentList.addAll(listOf(eq1, eq2, eq3, eq4, eq5, eq6))

        val now = System.currentTimeMillis()
        val hourMs = 3_600_000L

        // Sample bookings, numbered RES-<yyyyMMdd>-<NNNN> by the day each was made
        fun sample(
            student: User, eq: Equipment, qty: Int, start: Long, end: Long,
            status: ReservationStatus, createdAt: Long,
            issuedAt: Long? = null, returnedAt: Long? = null, cancelReason: String? = null
        ): Reservation = Reservation(
            nextLocalReservationId(createdAt), student.userId, student.fullName,
            eq.equipmentId, eq.name, qty, start, end, status, createdAt,
            issuedAt, returnedAt, cancelReason, ownerUid = student.authUid
        ).also { reservations.add(it) }

        sampleReservationIds = listOf(
            // [0] Upcoming RESERVED
            sample(student1, eq1, 2, now + 2 * hourMs, now + 5 * hourMs,
                ReservationStatus.RESERVED, createdAt = now - hourMs),
            // [1] Currently ISSUED
            sample(student1, eq3, 1, now - hourMs, now + 2 * hourMs,
                ReservationStatus.ISSUED, createdAt = now - 3 * hourMs, issuedAt = now - hourMs),
            // [2] OVERDUE (ISSUED, end time passed, not returned)
            sample(student2, eq2, 2, now - 5 * hourMs, now - 2 * hourMs,
                ReservationStatus.ISSUED, createdAt = now - 6 * hourMs, issuedAt = now - 5 * hourMs),
            // [3] RETURNED
            sample(student1, eq4, 1, now - 24 * hourMs, now - 22 * hourMs,
                ReservationStatus.RETURNED, createdAt = now - 25 * hourMs,
                issuedAt = now - 24 * hourMs, returnedAt = now - 22 * hourMs),
            // [4] CANCELLED
            sample(student2, eq5, 1, now + 24 * hourMs, now + 26 * hourMs,
                ReservationStatus.CANCELLED, createdAt = now - 2 * hourMs,
                cancelReason = "Student schedule conflict")
        ).map { it.reservationId }
    }
}
