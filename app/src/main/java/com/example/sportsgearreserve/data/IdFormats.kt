package com.example.sportsgearreserve.data

import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Naming conventions for Firestore document IDs.
 *
 *  users/         user_<lastname>_<studentid>      e.g. user_fornolles_23231212
 *  reservations/  RES-<yyyyMMdd>-<0001>            e.g. RES-20261203-0001
 *                 (running number per day the booking was made, from counters/)
 *  counters/      reservations_<yyyyMMdd>          e.g. reservations_20261203
 *  uidIndex/      <Firebase Auth UID>              maps a login to its users/ document
 */
object IdFormats {

    const val USER_PREFIX = "user_"
    const val RESERVATION_PREFIX = "RES-"

    /** Lowercase letters and digits only; accents removed (Niño -> nino, Dela Cruz -> delacruz). */
    fun slug(text: String): String {
        val noAccents = Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
        return noAccents.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
    }

    /** user_<lastname>_<studentid>. Returns null if either part has no letters/digits. */
    fun userDocId(lastName: String, studentId: String): String? {
        val name = slug(lastName)
        val id = slug(studentId)
        if (name.isEmpty() || id.isEmpty()) return null
        return "$USER_PREFIX${name}_$id"
    }

    /** yyyyMMdd in the phone's time zone. */
    fun dateKey(timeMs: Long): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(timeMs))

    /** RES-20261203-0001 */
    fun reservationId(dateKey: String, number: Long): String =
        RESERVATION_PREFIX + dateKey + "-" + String.format(Locale.US, "%04d", number)

    /** counters/reservations_20261203 holds the last number used that day. */
    fun counterDocId(dateKey: String): String = "reservations_$dateKey"

    /** Running number of a reservation ID, or null if it is not in RES-yyyyMMdd-NNNN form. */
    fun reservationNumber(reservationId: String, dateKey: String): Long? {
        val prefix = "$RESERVATION_PREFIX$dateKey-"
        if (!reservationId.startsWith(prefix)) return null
        return reservationId.removePrefix(prefix).toLongOrNull()
    }
}
