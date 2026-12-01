package com.example.sportsgearreserve.models

import java.io.Serializable

/**
 * A registered account.
 *  - userId:  readable document ID in the Firestore "users" collection,
 *             e.g. user_fornolles_23231212 (see IdFormats)
 *  - authUid: the Firebase Authentication UID of this account (used by the security rules)
 * Passwords are never stored here; Firebase Authentication handles them.
 */
data class User(
    val userId: String,
    val authUid: String = "",
    val prefix: String = "",
    val firstName: String = "",
    val middleName: String = "",
    val lastName: String = "",
    val email: String,
    val studentId: String? = null,
    val role: UserRole,
    val createdAt: Long = System.currentTimeMillis()
) : Serializable {

    val fullName: String
        get() {
            val parts = listOf(prefix, firstName, middleName, lastName).filter { it.isNotBlank() }
            return if (parts.isNotEmpty()) parts.joinToString(" ") else email
        }
}
