package com.example.sportsgearreserve.data

import com.example.sportsgearreserve.models.Equipment
import com.example.sportsgearreserve.models.Reservation
import com.example.sportsgearreserve.models.ReservationStatus
import com.example.sportsgearreserve.models.User
import com.example.sportsgearreserve.models.UserRole
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FirebaseManager {

    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    // --- Firebase Authentication ---

    @Suppress("unused")
    fun getCurrentUser(): FirebaseUser? = auth.currentUser

    fun signIn(
        email: String,
        pass: String,
        onResult: (Result<FirebaseUser>) -> Unit
    ) {
        auth.signInWithEmailAndPassword(email, pass)
            .addOnSuccessListener { result ->
                result.user?.let { onResult(Result.success(it)) }
                    ?: onResult(Result.failure(Exception("User payload empty.")))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(exception))
            }
    }

    fun signUp(
        email: String,
        pass: String,
        onResult: (Result<FirebaseUser>) -> Unit
    ) {
        auth.createUserWithEmailAndPassword(email, pass)
            .addOnSuccessListener { result ->
                result.user?.let { onResult(Result.success(it)) }
                    ?: onResult(Result.failure(Exception("Registration returned empty user.")))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(exception))
            }
    }

    fun updateAuthPassword(
        email: String,
        oldPass: String,
        newPass: String,
        onResult: ((Result<Unit>) -> Unit)? = null
    ) {
        auth.signInWithEmailAndPassword(email, oldPass)
            .addOnSuccessListener { result ->
                result.user?.updatePassword(newPass)
                    ?.addOnSuccessListener { onResult?.invoke(Result.success(Unit)) }
                    ?.addOnFailureListener { e -> onResult?.invoke(Result.failure(e)) }
            }
            .addOnFailureListener { e ->
                onResult?.invoke(Result.failure(e))
            }
    }

    // --- Firebase Firestore: Seeding helper ---

    /**
     * Checks the SERVER (not the offline cache) for whether a collection has any documents.
     * If the server can't be reached, it reports "not empty" so sample data is never
     * uploaded by mistake on top of real data.
     */
    fun isCollectionEmpty(collection: String, onResult: (Boolean) -> Unit) {
        db.collection(collection)
            .limit(1)
            .get(Source.SERVER)
            .addOnSuccessListener { snapshot -> onResult(snapshot.isEmpty) }
            .addOnFailureListener { onResult(false) }
    }

    // --- Firebase Firestore: Users Collection Operations ---

    /**
     * CREATE / WRITE Operation: Saves a user account to Firestore collection "users"
     */
    fun saveUserToFirebase(user: User, onComplete: ((Boolean) -> Unit)? = null) {
        val targetDocId = when {
            user.userId.startsWith("std_") || user.userId.startsWith("staff_") -> user.userId
            user.role == UserRole.STAFF -> "staff_${user.userId.take(6)}"
            else -> "std_${user.userId.take(6)}"
        }

        val userData = hashMapOf(
            "userId" to targetDocId,
            "prefix" to user.prefix,
            "firstName" to user.firstName,
            "middleName" to user.middleName,
            "lastName" to user.lastName,
            "fullName" to user.fullName,
            "email" to user.email,
            "password" to user.password,
            "studentId" to (user.studentId ?: ""),
            "role" to user.role.name,
            "createdAt" to user.createdAt
        )

        db.collection("users")
            .whereEqualTo("email", user.email)
            .get()
            .addOnSuccessListener { querySnapshot ->
                if (querySnapshot != null && !querySnapshot.isEmpty) {
                    querySnapshot.documents.forEach { doc ->
                        if (doc.id != targetDocId) {
                            doc.reference.delete()
                        }
                    }
                    db.collection("users")
                        .document(targetDocId)
                        .set(userData, SetOptions.merge())
                        .addOnSuccessListener { onComplete?.invoke(true) }
                        .addOnFailureListener { onComplete?.invoke(false) }
                } else {
                    db.collection("users")
                        .document(targetDocId)
                        .set(userData, SetOptions.merge())
                        .addOnSuccessListener { onComplete?.invoke(true) }
                        .addOnFailureListener { onComplete?.invoke(false) }
                }
            }
            .addOnFailureListener {
                db.collection("users")
                    .document(targetDocId)
                    .set(userData, SetOptions.merge())
                    .addOnSuccessListener { onComplete?.invoke(true) }
                    .addOnFailureListener { onComplete?.invoke(false) }
            }
    }

    /**
     * DELETE Operation: Removes a user document from Firestore collection "users"
     */
    fun deleteUserDocumentFromFirebase(userId: String, onComplete: ((Boolean) -> Unit)? = null) {
        db.collection("users")
            .document(userId)
            .delete()
            .addOnSuccessListener { onComplete?.invoke(true) }
            .addOnFailureListener { onComplete?.invoke(false) }
    }

    /**
     * READ Real-Time Listener: Listens for user updates in "users" collection
     */
    fun listenToUsers(onUpdate: (List<User>) -> Unit) {
        db.collection("users").addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            val list = snapshot.documents.mapNotNull { doc ->
                try {
                    val roleStr = doc.getString("role") ?: UserRole.STUDENT.name
                    val role = try { UserRole.valueOf(roleStr) } catch (_: Exception) { UserRole.STUDENT }
                    User(
                        userId = doc.getString("userId") ?: doc.id,
                        prefix = doc.getString("prefix") ?: "",
                        firstName = doc.getString("firstName") ?: "",
                        middleName = doc.getString("middleName") ?: "",
                        lastName = doc.getString("lastName") ?: "",
                        email = doc.getString("email") ?: "",
                        password = doc.getString("password") ?: "StudentPass@123",
                        studentId = doc.getString("studentId"),
                        role = role,
                        createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis()
                    )
                } catch (_: Exception) {
                    null
                }
            }
            if (list.isNotEmpty()) {
                onUpdate(list)
            }
        }
    }

    // --- Firebase Firestore: Equipment Collection Operations ---

    /**
     * CREATE / WRITE Operation: Saves an equipment record to Firestore collection "equipment"
     */
    fun saveEquipmentToFirebase(equipment: Equipment, onComplete: ((Boolean) -> Unit)? = null) {
        val eqData = hashMapOf(
            "equipmentId" to equipment.equipmentId,
            "name" to equipment.name,
            "category" to equipment.category,
            "description" to equipment.description,
            "totalQuantity" to equipment.totalQuantity,
            "maxPerStudent" to equipment.maxPerStudent,
            "maxDurationHours" to equipment.maxDurationHours,
            "isActive" to equipment.isActive
        )
        db.collection("equipment")
            .document(equipment.equipmentId)
            .set(eqData, SetOptions.merge())
            .addOnSuccessListener { onComplete?.invoke(true) }
            .addOnFailureListener { onComplete?.invoke(false) }
    }

    /**
     * READ Operation: Fetches equipment list from Firestore collection "equipment"
     */
    @Suppress("unused")
    fun fetchEquipmentFromFirebase(onResult: (List<Equipment>) -> Unit) {
        db.collection("equipment")
            .get()
            .addOnSuccessListener { snapshot ->
                val list = snapshot.documents.mapNotNull { doc ->
                    try {
                        Equipment(
                            equipmentId = doc.getString("equipmentId") ?: doc.id,
                            name = doc.getString("name") ?: "",
                            category = doc.getString("category") ?: "",
                            description = doc.getString("description") ?: "",
                            totalQuantity = doc.getLong("totalQuantity")?.toInt() ?: 1,
                            maxPerStudent = doc.getLong("maxPerStudent")?.toInt() ?: 1,
                            maxDurationHours = doc.getLong("maxDurationHours")?.toInt() ?: 1,
                            isActive = doc.getBoolean("isActive") ?: true
                        )
                    } catch (_: Exception) {
                        null
                    }
                }
                onResult(list)
            }
            .addOnFailureListener {
                onResult(emptyList())
            }
    }

    /**
     * READ Real-Time Listener: Listens for updates in "equipment" collection
     */
    fun listenToEquipment(onUpdate: (List<Equipment>) -> Unit) {
        db.collection("equipment").addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            val list = snapshot.documents.mapNotNull { doc ->
                try {
                    Equipment(
                        equipmentId = doc.getString("equipmentId") ?: doc.id,
                        name = doc.getString("name") ?: "",
                        category = doc.getString("category") ?: "",
                        description = doc.getString("description") ?: "",
                        totalQuantity = doc.getLong("totalQuantity")?.toInt() ?: 1,
                        maxPerStudent = doc.getLong("maxPerStudent")?.toInt() ?: 1,
                        maxDurationHours = doc.getLong("maxDurationHours")?.toInt() ?: 1,
                        isActive = doc.getBoolean("isActive") ?: true
                    )
                } catch (_: Exception) {
                    null
                }
            }
            if (list.isNotEmpty()) {
                onUpdate(list)
            }
        }
    }

    // --- Firebase Firestore: Reservations Collection Operations ---

    private fun formatDateTime(timeMs: Long): String {
        return SimpleDateFormat("MMM dd, yyyy h:mm a", Locale.getDefault()).format(Date(timeMs))
    }

    /**
     * CREATE / WRITE Operation: Saves a reservation record to Firestore collection "reservations"
     */
    fun saveReservationToFirebase(reservation: Reservation, onComplete: ((Boolean) -> Unit)? = null) {
        val startFormatted = formatDateTime(reservation.startAt)
        val endFormatted = formatDateTime(reservation.endAt)
        val resData = hashMapOf(
            "reservationId" to reservation.reservationId,
            "userId" to reservation.userId,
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
        db.collection("reservations")
            .document(reservation.reservationId)
            .set(resData, SetOptions.merge())
            .addOnSuccessListener { onComplete?.invoke(true) }
            .addOnFailureListener { onComplete?.invoke(false) }
    }

    /**
     * DELETE Operation: Removes a reservation document from Firestore collection "reservations"
     */
    fun deleteReservationFromFirebase(reservationId: String, onComplete: ((Boolean) -> Unit)? = null) {
        db.collection("reservations")
            .document(reservationId)
            .delete()
            .addOnSuccessListener { onComplete?.invoke(true) }
            .addOnFailureListener { onComplete?.invoke(false) }
    }

    /**
     * READ Operation: Fetches reservations list from Firestore collection "reservations"
     */
    @Suppress("unused")
    fun fetchReservationsFromFirebase(onResult: (List<Reservation>) -> Unit) {
        db.collection("reservations")
            .get()
            .addOnSuccessListener { snapshot ->
                val list = snapshot.documents.mapNotNull { doc ->
                    try {
                        val statusStr = doc.getString("status") ?: ReservationStatus.RESERVED.name
                        val status = try { ReservationStatus.valueOf(statusStr) } catch (_: Exception) { ReservationStatus.RESERVED }
                        Reservation(
                            reservationId = doc.getString("reservationId") ?: doc.id,
                            userId = doc.getString("userId") ?: "",
                            studentName = doc.getString("studentName") ?: "",
                            equipmentId = doc.getString("equipmentId") ?: "",
                            equipmentName = doc.getString("equipmentName") ?: "",
                            quantity = doc.getLong("quantity")?.toInt() ?: 1,
                            startAt = doc.getLong("startAt") ?: System.currentTimeMillis(),
                            endAt = doc.getLong("endAt") ?: (System.currentTimeMillis() + 3600000),
                            status = status,
                            createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
                            issuedAt = doc.getLong("issuedAt"),
                            returnedAt = doc.getLong("returnedAt"),
                            cancelReason = doc.getString("cancelReason")
                        )
                    } catch (_: Exception) {
                        null
                    }
                }
                onResult(list)
            }
            .addOnFailureListener {
                onResult(emptyList())
            }
    }

    /**
     * READ Real-Time Listener: Listens for updates in "reservations" collection
     */
    fun listenToReservations(onUpdate: (List<Reservation>) -> Unit) {
        db.collection("reservations").addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            val list = snapshot.documents.mapNotNull { doc ->
                try {
                    val statusStr = doc.getString("status") ?: ReservationStatus.RESERVED.name
                    val status = try { ReservationStatus.valueOf(statusStr) } catch (_: Exception) { ReservationStatus.RESERVED }
                    Reservation(
                        reservationId = doc.getString("reservationId") ?: doc.id,
                        userId = doc.getString("userId") ?: "",
                        studentName = doc.getString("studentName") ?: "",
                        equipmentId = doc.getString("equipmentId") ?: "",
                        equipmentName = doc.getString("equipmentName") ?: "",
                        quantity = doc.getLong("quantity")?.toInt() ?: 1,
                        startAt = doc.getLong("startAt") ?: System.currentTimeMillis(),
                        endAt = doc.getLong("endAt") ?: (System.currentTimeMillis() + 3600000),
                        status = status,
                        createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
                        issuedAt = doc.getLong("issuedAt"),
                        returnedAt = doc.getLong("returnedAt"),
                        cancelReason = doc.getString("cancelReason")
                    )
                } catch (_: Exception) {
                    null
                }
            }
            if (list.isNotEmpty()) {
                onUpdate(list)
            }
        }
    }
}
