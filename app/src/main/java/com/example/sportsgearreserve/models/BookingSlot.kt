package com.example.sportsgearreserve.models

/**
 * Public, non-personal copy of an active reservation (Firestore "bookingSlots" collection).
 * Students may only read their OWN reservations, but availability must count everyone's
 * bookings, so each RESERVED/ISSUED reservation has a matching slot with just the
 * equipment, quantity, and time window (plus the owner's opaque login UID, never their
 * name or student ID). The slot is deactivated when the reservation is
 * CANCELLED or RETURNED.
 */
data class BookingSlot(
    val reservationId: String,
    val ownerUid: String,
    val equipmentId: String,
    val quantity: Int,
    val startAt: Long,
    val endAt: Long,
    val active: Boolean = true
) {
    fun overlaps(windowStart: Long, windowEnd: Long): Boolean =
        windowStart < endAt && windowEnd > startAt

    companion object {
        fun from(reservation: Reservation) = BookingSlot(
            reservationId = reservation.reservationId,
            ownerUid = reservation.ownerUid,
            equipmentId = reservation.equipmentId,
            quantity = reservation.quantity,
            startAt = reservation.startAt,
            endAt = reservation.endAt,
            active = reservation.status == ReservationStatus.RESERVED ||
                reservation.status == ReservationStatus.ISSUED
        )
    }
}
