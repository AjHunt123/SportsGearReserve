package com.example.sportsgearreserve.data

import com.example.sportsgearreserve.models.BookingSlot
import com.example.sportsgearreserve.models.Equipment
import com.example.sportsgearreserve.models.Reservation
import com.example.sportsgearreserve.models.ReservationStatus
import com.example.sportsgearreserve.models.User
import com.example.sportsgearreserve.models.UserRole
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * All Firebase Authentication and Cloud Firestore calls live here.
 *
 * Collections (ID formats are in IdFormats):
 *  - users/{user_lastname_studentid}  profile + role, e.g. users/user_fornolles_23231212
 *  - uidIndex/{uid}              maps a Firebase Auth UID to its users/ document ID
 *  - counters/{reservations_yyyyMMdd}  last reservation number used that day
 *  - equipment/{equipmentId}     inventory (staff-managed)
 *  - reservations/{RES-yyyyMMdd-0001}  full reservation records (owner + staff can read)
 *  - bookingSlots/{id}           public copy of active reservations, for availability
 *  - equipmentLocks/{equipmentId} version counter that makes reservation saving
 *                                 concurrency-safe (see createReservationSafely)
 */
object FirebaseManager {

    private const val USERS = "users"
    private const val EQUIPMENT = "equipment"
    private const val RESERVATIONS = "reservations"
    private const val SLOTS = "bookingSlots"
    private const val LOCKS = "equipmentLocks"
    private const val UID_INDEX = "uidIndex"
    private const val COUNTERS = "counters"

    private const val MAX_SAVE_ATTEMPTS = 5

    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    /** Throws if Firebase is not available (for example in plain JVM unit tests). */
    fun ensureAvailable() {
        checkNotNull(auth)
        checkNotNull(db)
    }

    // ------------------------------------------------------------------
    // Authentication
    // ------------------------------------------------------------------

    fun currentUid(): String? = auth.currentUser?.uid

    fun signIn(email: String, password: String, onResult: (Result<String>) -> Unit) {
        auth.signInWithEmailAndPassword(email, password)
            .addOnSuccessListener { result ->
                val uid = result.user?.uid
                if (uid != null) onResult(Result.success(uid))
                else onResult(Result.failure(Exception("Sign-in returned no user.")))
            }
            .addOnFailureListener { e -> onResult(Result.failure(Exception(friendlyError(e)))) }
    }

    /**
     * Creates the Firebase Auth account and the profile users/user_<lastname>_<studentid>
     * with role STUDENT, plus uidIndex/{uid} pointing to it. Staff accounts are never
     * created here (see README: trusted staff setup).
     *
     * If the email already has a login but no profile (for example the profile was
     * deleted in the console), signing up again with the same password finishes the setup.
     */
    fun registerStudent(
        prefix: String,
        firstName: String,
        middleName: String,
        lastName: String,
        email: String,
        password: String,
        studentId: String,
        onResult: (Result<User>) -> Unit
    ) {
        val userDocId = IdFormats.userDocId(lastName, studentId)
        if (userDocId == null) {
            onResult(Result.failure(Exception("Last name and student ID must contain letters or numbers.")))
            return
        }

        fun saveProfile(uid: String, isNewLogin: Boolean) {
            val user = User(
                userId = userDocId,
                authUid = uid,
                prefix = prefix,
                firstName = firstName,
                middleName = middleName,
                lastName = lastName,
                email = email,
                studentId = studentId,
                role = UserRole.STUDENT
            )
            // users/{id} and uidIndex/{uid} are written together (the rules require both)
            val batch = db.batch()
            batch.set(db.collection(USERS).document(userDocId), userToMap(user))
            batch.set(
                db.collection(UID_INDEX).document(uid),
                hashMapOf("userDocId" to userDocId, "email" to email)
            )
            batch.commit()
                .addOnSuccessListener { onResult(Result.success(user)) }
                .addOnFailureListener { e ->
                    val message = if ((e as? FirebaseFirestoreException)?.code ==
                        FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) {
                        "A student with this last name and student ID is already registered."
                    } else {
                        "The profile could not be saved: ${friendlyError(e)}"
                    }
                    if (isNewLogin) {
                        // Remove the half-created login so the student can try again
                        auth.currentUser?.delete()?.addOnCompleteListener {
                            auth.signOut()
                            onResult(Result.failure(Exception(message)))
                        } ?: onResult(Result.failure(Exception(message)))
                    } else {
                        auth.signOut()
                        onResult(Result.failure(Exception(message)))
                    }
                }
        }

        auth.createUserWithEmailAndPassword(email, password)
            .addOnSuccessListener { result ->
                val uid = result.user?.uid
                if (uid == null) onResult(Result.failure(Exception("Registration returned no user.")))
                else saveProfile(uid, isNewLogin = true)
            }
            .addOnFailureListener { e ->
                if (e !is FirebaseAuthUserCollisionException) {
                    onResult(Result.failure(Exception(friendlyError(e))))
                    return@addOnFailureListener
                }
                // The email already has a login: finish setup only if it has no profile yet
                auth.signInWithEmailAndPassword(email, password)
                    .addOnSuccessListener { signIn ->
                        val uid = signIn.user?.uid ?: run {
                            onResult(Result.failure(Exception(friendlyError(e))))
                            return@addOnSuccessListener
                        }
                        db.collection(UID_INDEX).document(uid).get()
                            .addOnSuccessListener { index ->
                                if (index.exists()) {
                                    auth.signOut()
                                    onResult(Result.failure(Exception(
                                        "This email is already registered. Use the Sign In tab."
                                    )))
                                } else {
                                    saveProfile(uid, isNewLogin = false)
                                }
                            }
                            .addOnFailureListener { err ->
                                auth.signOut()
                                onResult(Result.failure(Exception(friendlyError(err))))
                            }
                    }
                    .addOnFailureListener {
                        onResult(Result.failure(Exception(
                            "An account with this email already exists. Use the Sign In tab."
                        )))
                    }
            }
    }

    /**
     * Loads the signed-in user's profile: uidIndex/{uid} gives the users/ document ID,
     * then users/{id} gives the profile. The role always comes from that document.
     */
    fun fetchUserProfile(uid: String, onResult: (Result<User>) -> Unit) {
        db.collection(UID_INDEX).document(uid).get()
            .addOnSuccessListener { index ->
                val userDocId = index.getString("userDocId")
                if (!index.exists() || userDocId.isNullOrBlank()) {
                    onResult(Result.failure(Exception(
                        "This account has no profile yet. Use the Register tab with the same email and password to finish setting it up."
                    )))
                    return@addOnSuccessListener
                }
                db.collection(USERS).document(userDocId).get()
                    .addOnSuccessListener { doc ->
                        val user = if (doc.exists()) docToUser(doc) else null
                        if (user != null) onResult(Result.success(user))
                        else onResult(Result.failure(Exception(
                            "Your user profile is missing or incomplete. Ask the sports office to fix it."
                        )))
                    }
                    .addOnFailureListener { e -> onResult(Result.failure(Exception(friendlyError(e)))) }
            }
            .addOnFailureListener { e -> onResult(Result.failure(Exception(friendlyError(e)))) }
    }

    fun signOut() {
        auth.signOut()
    }

    private fun userToMap(user: User): Map<String, Any?> = hashMapOf(
        "userId" to user.userId,
        "authUid" to user.authUid,
        "prefix" to user.prefix,
        "firstName" to user.firstName,
        "middleName" to user.middleName,
        "lastName" to user.lastName,
        "fullName" to user.fullName,
        "email" to user.email,
        "studentId" to (user.studentId ?: ""),
        "role" to user.role.name,
        "createdAt" to user.createdAt
    )

    private fun docToUser(doc: DocumentSnapshot): User? {
        val roleStr = doc.getString("role") ?: return null
        val role = try { UserRole.valueOf(roleStr) } catch (_: Exception) { return null }
        return User(
            userId = doc.id,
            authUid = doc.getString("authUid") ?: "",
            prefix = doc.getString("prefix") ?: "",
            firstName = doc.getString("firstName") ?: "",
            middleName = doc.getString("middleName") ?: "",
            lastName = doc.getString("lastName") ?: "",
            email = doc.getString("email") ?: "",
            studentId = doc.getString("studentId")?.takeIf { it.isNotBlank() },
            role = role,
            createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis()
        )
    }

    // ------------------------------------------------------------------
    // Equipment
    // ------------------------------------------------------------------

    fun listenToEquipment(onUpdate: (List<Equipment>) -> Unit, onError: (String) -> Unit): () -> Unit {
        val registration = db.collection(EQUIPMENT).addSnapshotListener { snapshot, error ->
            if (error != null) {
                onError(friendlyError(error))
                return@addSnapshotListener
            }
            if (snapshot == null) return@addSnapshotListener
            onUpdate(snapshot.documents.mapNotNull { docToEquipment(it) })
        }
        return { registration.remove() }
    }

    fun saveEquipment(equipment: Equipment, onError: (String) -> Unit) {
        val data = hashMapOf(
            "equipmentId" to equipment.equipmentId,
            "name" to equipment.name,
            "category" to equipment.category,
            "description" to equipment.description,
            "totalQuantity" to equipment.totalQuantity,
            "maxPerStudent" to equipment.maxPerStudent,
            "maxDurationHours" to equipment.maxDurationHours,
            "imageUrl" to equipment.imageUrl,
            "isActive" to equipment.isActive
        )
        db.collection(EQUIPMENT).document(equipment.equipmentId)
            .set(data, SetOptions.merge())
            .addOnFailureListener { e -> onError("Equipment not saved: ${friendlyError(e)}") }
    }

    fun deleteEquipment(equipmentId: String, onError: (String) -> Unit) {
        db.collection(EQUIPMENT).document(equipmentId)
            .delete()
            .addOnFailureListener { e -> onError("Equipment not deleted: ${friendlyError(e)}") }
    }

    private fun docToEquipment(doc: DocumentSnapshot): Equipment? {
        return try {
            Equipment(
                equipmentId = doc.id,
                name = doc.getString("name") ?: return null,
                category = doc.getString("category") ?: "",
                description = doc.getString("description") ?: "",
                totalQuantity = doc.getLong("totalQuantity")?.toInt() ?: 0,
                maxPerStudent = doc.getLong("maxPerStudent")?.toInt() ?: 1,
                maxDurationHours = doc.getLong("maxDurationHours")?.toInt() ?: 1,
                imageUrl = doc.getString("imageUrl") ?: "",
                isActive = doc.getBoolean("isActive") ?: true
            )
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------
    // Reservations
    // ------------------------------------------------------------------

    /** Staff pass ownerUid = null to receive all reservations; students receive only their own. */
    fun listenToReservations(
        ownerUid: String?,
        onUpdate: (List<Reservation>) -> Unit,
        onError: (String) -> Unit
    ): () -> Unit {
        val query = if (ownerUid == null) {
            db.collection(RESERVATIONS)
        } else {
            db.collection(RESERVATIONS).whereEqualTo("ownerUid", ownerUid)
        }
        val registration = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                onError(friendlyError(error))
                return@addSnapshotListener
            }
            if (snapshot == null) return@addSnapshotListener
            onUpdate(snapshot.documents.mapNotNull { docToReservation(it) })
        }
        return { registration.remove() }
    }

    /** Active booking slots for ALL students, used for availability. */
    fun listenToActiveSlots(onUpdate: (List<BookingSlot>) -> Unit, onError: (String) -> Unit): () -> Unit {
        val registration = db.collection(SLOTS)
            .whereEqualTo("active", true)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(friendlyError(error))
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                onUpdate(snapshot.documents.mapNotNull { docToSlot(it) })
            }
        return { registration.remove() }
    }

    /**
     * Saves a new reservation without overbooking, even when two phones submit at once.
     *
     * 1. Read the equipment's lock version from the server.
     * 2. Read every active booking slot for that equipment and re-check the quantity.
     * 3. In ONE transaction: confirm the lock version is unchanged, bump it, take the next
     *    number from counters/reservations_<yyyyMMdd>, and write the reservation
     *    RES-<yyyyMMdd>-<0001> + its booking slot. If another booking was saved in between,
     *    the transaction aborts and we start again from step 1.
     *
     * The Firestore rules require the lock bump, the counter bump and the matching slot,
     * so every saved reservation goes through this check. The saved reservation (with its
     * final ID) is returned through onResult.
     */
    fun createReservationSafely(
        reservation: Reservation,
        totalQuantity: Int,
        onResult: (Result<Reservation>) -> Unit,
        attempt: Int = 1
    ) {
        val lockRef = db.collection(LOCKS).document(reservation.equipmentId)
        val dateKey = IdFormats.dateKey(reservation.createdAt)
        val counterRef = db.collection(COUNTERS).document(IdFormats.counterDocId(dateKey))

        lockRef.get(Source.SERVER)
            .addOnSuccessListener { lockSnapshot ->
                val observedVersion = lockSnapshot.getLong("version") ?: 0L

                db.collection(SLOTS)
                    .whereEqualTo("equipmentId", reservation.equipmentId)
                    .whereEqualTo("active", true)
                    .get(Source.SERVER)
                    .addOnSuccessListener { slotSnapshot ->
                        val used = slotSnapshot.documents
                            .mapNotNull { docToSlot(it) }
                            .filter { it.overlaps(reservation.startAt, reservation.endAt) }
                            .sumOf { it.quantity }
                        val available = (totalQuantity - used).coerceAtLeast(0)
                        if (reservation.quantity > available) {
                            onResult(Result.failure(IllegalStateException(
                                "Insufficient stock for the requested time window. Available units: $available."
                            )))
                            return@addOnSuccessListener
                        }

                        db.runTransaction { transaction ->
                            // All reads first, then writes (Firestore transaction rule)
                            val currentVersion = transaction.get(lockRef).getLong("version") ?: 0L
                            val lastNumber = transaction.get(counterRef).getLong("lastNumber") ?: 0L
                            if (currentVersion != observedVersion) {
                                throw FirebaseFirestoreException(
                                    "Another reservation was saved at the same time.",
                                    FirebaseFirestoreException.Code.ABORTED
                                )
                            }
                            val number = lastNumber + 1
                            val saved = reservation.copy(
                                reservationId = IdFormats.reservationId(dateKey, number)
                            )
                            transaction.set(lockRef, hashMapOf("version" to observedVersion + 1))
                            transaction.set(
                                counterRef,
                                hashMapOf(
                                    "date" to dateKey,
                                    "lastNumber" to number,
                                    "lastId" to saved.reservationId
                                )
                            )
                            transaction.set(
                                db.collection(RESERVATIONS).document(saved.reservationId),
                                reservationToMap(saved)
                            )
                            transaction.set(
                                db.collection(SLOTS).document(saved.reservationId),
                                slotToMap(BookingSlot.from(saved))
                            )
                            saved
                        }
                            .addOnSuccessListener { saved -> onResult(Result.success(saved)) }
                            .addOnFailureListener { e ->
                                val isConflict = (e as? FirebaseFirestoreException)?.code ==
                                    FirebaseFirestoreException.Code.ABORTED
                                if (isConflict && attempt < MAX_SAVE_ATTEMPTS) {
                                    createReservationSafely(reservation, totalQuantity, onResult, attempt + 1)
                                } else {
                                    onResult(Result.failure(Exception(friendlyError(e))))
                                }
                            }
                    }
                    .addOnFailureListener { e -> onResult(Result.failure(Exception(friendlyError(e)))) }
            }
            .addOnFailureListener { e -> onResult(Result.failure(Exception(friendlyError(e)))) }
    }

    /**
     * Updates only the given status fields of a reservation. When the reservation is
     * cancelled or returned, its booking slot is deactivated in the same batch so the
     * units become available again.
     */
    fun updateReservation(
        reservationId: String,
        fields: Map<String, Any?>,
        deactivateSlot: Boolean,
        onError: (String) -> Unit
    ) {
        val batch = db.batch()
        batch.update(db.collection(RESERVATIONS).document(reservationId), fields)
        if (deactivateSlot) {
            batch.update(db.collection(SLOTS).document(reservationId), "active", false)
        }
        batch.commit().addOnFailureListener { e -> onError("Reservation not updated: ${friendlyError(e)}") }
    }

    fun deleteReservation(reservationId: String, onError: (String) -> Unit) {
        val batch = db.batch()
        batch.delete(db.collection(RESERVATIONS).document(reservationId))
        batch.delete(db.collection(SLOTS).document(reservationId))
        batch.commit().addOnFailureListener { e -> onError("Record not deleted: ${friendlyError(e)}") }
    }

    private fun formatDateTime(timeMs: Long): String =
        SimpleDateFormat("MMM dd, yyyy h:mm a", Locale.getDefault()).format(Date(timeMs))

    private fun reservationToMap(reservation: Reservation): Map<String, Any?> {
        val startFormatted = formatDateTime(reservation.startAt)
        val endFormatted = formatDateTime(reservation.endAt)
        return hashMapOf(
            "reservationId" to reservation.reservationId,
            "userId" to reservation.userId,
            "ownerUid" to reservation.ownerUid,
            "studentName" to reservation.studentName,
            "equipmentId" to reservation.equipmentId,
            "equipmentName" to reservation.equipmentName,
            "quantity" to reservation.quantity,
            "startAt" to reservation.startAt,
            "endAt" to reservation.endAt,
            "startTime" to startFormatted,
            "endTime" to endFormatted,
            "timeWindow" to "$startFormatted – $endFormatted",
            "status" to reservation.status.name,
            "createdAt" to reservation.createdAt,
            "issuedAt" to reservation.issuedAt,
            "returnedAt" to reservation.returnedAt,
            "cancelReason" to reservation.cancelReason
        )
    }

    private fun docToReservation(doc: DocumentSnapshot): Reservation? {
        return try {
            val status = try {
                ReservationStatus.valueOf(doc.getString("status") ?: return null)
            } catch (_: Exception) {
                return null
            }
            Reservation(
                reservationId = doc.id,
                userId = doc.getString("userId") ?: "",
                studentName = doc.getString("studentName") ?: "",
                equipmentId = doc.getString("equipmentId") ?: return null,
                equipmentName = doc.getString("equipmentName") ?: "",
                quantity = doc.getLong("quantity")?.toInt() ?: return null,
                startAt = doc.getLong("startAt") ?: return null,
                endAt = doc.getLong("endAt") ?: return null,
                status = status,
                createdAt = doc.getLong("createdAt") ?: 0L,
                issuedAt = doc.getLong("issuedAt"),
                returnedAt = doc.getLong("returnedAt"),
                cancelReason = doc.getString("cancelReason"),
                ownerUid = doc.getString("ownerUid") ?: ""
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun slotToMap(slot: BookingSlot): Map<String, Any?> = hashMapOf(
        "reservationId" to slot.reservationId,
        "ownerUid" to slot.ownerUid,
        "equipmentId" to slot.equipmentId,
        "quantity" to slot.quantity,
        "startAt" to slot.startAt,
        "endAt" to slot.endAt,
        "active" to slot.active
    )

    private fun docToSlot(doc: DocumentSnapshot): BookingSlot? {
        return try {
            BookingSlot(
                reservationId = doc.id,
                ownerUid = doc.getString("ownerUid") ?: "",
                equipmentId = doc.getString("equipmentId") ?: return null,
                quantity = doc.getLong("quantity")?.toInt() ?: return null,
                startAt = doc.getLong("startAt") ?: return null,
                endAt = doc.getLong("endAt") ?: return null,
                active = doc.getBoolean("active") ?: false
            )
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------
    // Error messages
    // ------------------------------------------------------------------

    fun friendlyError(e: Exception): String = when (e) {
        // WeakPassword is a subclass of InvalidCredentials, so it must be checked first
        is FirebaseAuthWeakPasswordException -> "Password is too weak. Use at least 8 characters."
        is FirebaseAuthInvalidUserException -> "No account found with that email, or the account is disabled."
        is FirebaseAuthInvalidCredentialsException -> "Incorrect email or password."
        is FirebaseAuthUserCollisionException -> "An account with this email already exists."
        is FirebaseNetworkException -> "No internet connection. Check your network and try again."
        is FirebaseFirestoreException -> when (e.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> "You don't have permission to do that."
            FirebaseFirestoreException.Code.UNAVAILABLE -> "Can't reach the server. Check your internet connection."
            FirebaseFirestoreException.Code.ABORTED -> "Too many people are booking right now. Please try again."
            else -> e.message ?: "Database error."
        }
        else -> e.message ?: "Something went wrong."
    }
}
