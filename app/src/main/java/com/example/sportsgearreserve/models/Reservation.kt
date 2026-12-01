package com.example.sportsgearreserve.models

import java.io.Serializable

/**
 * reservationId follows RES-<yyyyMMdd>-<0001> (see IdFormats).
 * userId is the student's readable users/ document ID, e.g. user_fornolles_23231212.
 */
data class Reservation(
    val reservationId: String,
    val userId: String,
    val studentName: String,
    val equipmentId: String,
    val equipmentName: String,
    val quantity: Int,
    val startAt: Long,
    val endAt: Long,
    val status: ReservationStatus = ReservationStatus.RESERVED,
    val createdAt: Long = System.currentTimeMillis(),
    val issuedAt: Long? = null,
    val returnedAt: Long? = null,
    val cancelReason: String? = null,
    /** Firebase Auth UID of the student who booked (used by the security rules). */
    val ownerUid: String = ""
) : Serializable {

    val isOverdue: Boolean
        get() = status == ReservationStatus.ISSUED && endAt < System.currentTimeMillis() && returnedAt == null

    val displayStatus: String
        get() = if (isOverdue) "OVERDUE" else status.name
}
