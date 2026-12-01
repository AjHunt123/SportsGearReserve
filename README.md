# SportsGear Reserve

**Sports Equipment Reservation and Availability Control**
INTPROG Final Project · Case Study 22 · University of Cebu – Banilad, College of Computer Studies
Developer: Aljohn Niño A. Fornolles

SportsGear Reserve is an Android app (Kotlin) for the university sports office. Students check equipment availability for a specific date and time and reserve a quantity. Staff manage inventory and handle pickup, return, cancellations, and overdue items. A reservation is saved only if enough units are free for the whole time window, so the office never promises more equipment than it owns.

## Features

| Requirement | Feature |
|---|---|
| FR-01 | Email/password sign-in and registration with Firebase Authentication. Roles come from Firestore; users cannot make themselves staff. Users are routed by role. |
| FR-02 | Equipment list with search and category filter (active items only) |
| FR-03, FR-04 | Live availability for a chosen date, start time, end time, and quantity |
| FR-05 | Concurrency-safe reservation saving (see below), with clear success/failure messages |
| FR-06, FR-07 | My Reservations grouped as Upcoming / Issued / History; students cancel their own RESERVED bookings before the start time |
| FR-08 | Staff add, edit, activate/deactivate, and delete equipment (delete only when no reservation refers to it) |
| FR-09 | Staff dashboard with status filters and a date filter |
| FR-10 | Staff mark RESERVED → ISSUED at pickup and ISSUED → RETURNED on return |
| FR-11 | OVERDUE shown for ISSUED items past their end time (derived, not stored), with a dashboard alert |
| FR-12 | Staff cancel a RESERVED booking with a reason that the student can see |

## Tech stack

- Kotlin, Android SDK (min SDK 24), ViewBinding, Material 3, RecyclerView
- Firebase Authentication (email/password)
- Cloud Firestore with real-time listeners and security rules
- JUnit 4 unit tests

## Project structure

```
app/src/main/java/com/example/sportsgearreserve/
├── models/        User, Equipment, Reservation, ReservationStatus, UserRole, BookingSlot
├── data/          FirebaseManager (all Firebase calls), SportsRepository (business rules), SessionManager
└── ui/
    ├── auth/      LoginActivity (sign in, register, staff portal)
    ├── student/   EquipmentListFragment, EquipmentDetailActivity, MyReservationsFragment
    ├── staff/     StaffDashboardFragment, ManageEquipmentFragment
    └── adapters/  EquipmentAdapter, ReservationAdapter
firestore.rules    Cloud Firestore security rules
```

## Firestore data design

| Collection | Contents | Who can read / write |
|---|---|---|
| `users/{user_<lastname>_<studentid>}` | Profile and `role` (`STUDENT` or `STAFF`), plus `authUid` (the Firebase login). Example: `users/user_fornolles_23231212`. No passwords. | Own profile; staff can read all. Users can only create themselves as STUDENT, one profile per last name + student ID, and can never change their role. |
| `uidIndex/{uid}` | `userDocId`: which `users/` document belongs to this Firebase login | Own entry; created once at registration together with the profile |
| `equipment/{id}` | name, category, description, totalQuantity, maxPerStudent, maxDurationHours, isActive | Everyone signed in reads; staff write |
| `reservations/{RES-<yyyyMMdd>-<0001>}` | Full record: student (`userId` = readable user ID, `ownerUid` = login), equipment, quantity, startAt/endAt, status, issuedAt, returnedAt, cancelReason. Example: `RES-20261203-0001` is the first booking made on Dec 3, 2026. | Students read their own; staff read all. Status changes follow BR-05. |
| `counters/{reservations_<yyyyMMdd>}` | `lastNumber` and `lastId`: the last reservation number used that day | Bumped by 1 in the same transaction that saves each reservation, so numbers are never repeated |
| `bookingSlots/{reservationId}` | Public copy of an active reservation: equipmentId, quantity, startAt, endAt (no names or student IDs) | Everyone signed in reads, so availability counts all students' bookings without exposing who booked |
| `equipmentLocks/{equipmentId}` | `version` counter | Bumped by every new reservation |

## How double-booking is prevented

Availability = total quantity − quantities of RESERVED/ISSUED bookings for the same equipment whose windows overlap (`newStart < existingEnd AND newEnd > existingStart`). Back-to-back bookings are allowed.

Saving a reservation (`FirebaseManager.createReservationSafely`):

1. Read the equipment's lock `version` from the server.
2. Read all active booking slots for that equipment and re-check the quantity.
3. In one Firestore transaction, confirm `version` hasn't changed, bump it by 1, take the next number from `counters/reservations_<yyyyMMdd>`, and write the reservation `RES-<yyyyMMdd>-<number>` and its booking slot.

If another student saved a booking in between, the version no longer matches, the transaction aborts, and the app re-checks from step 1 (up to 5 times). The security rules require every new reservation to bump the lock, bump the day's counter, and create a matching slot, so no reservation can skip this check and two reservations can never get the same number.

## Setup

1. Clone the repo and open it in Android Studio.
2. `app/google-services.json` connects the app to the `sportsgearreserve-app` Firebase project.
3. In the Firebase Console:
   - **Authentication → Sign-in method:** enable **Email/Password**.
   - **Firestore Database → Rules:** paste the contents of `firestore.rules` and click **Publish**.
4. Create a staff account (trusted setup, FR-01):
   1. In the app, register the staff email on the **Register** tab like a normal student. This creates `users/user_<lastname>_<studentid>` with `role: STUDENT`.
   2. In **Firestore → `users`**, open that document and change `role` to `STAFF`.
   3. In the app, log out and sign in through the **Staff Portal** tab.

   Only someone with Firebase Console access can do step 2; the rules stop users from changing their own role.
5. To remove a user completely, delete their `users/` document, their `uidIndex/{uid}` document, and their login under **Authentication → Users**.

## Running the tests

In Android Studio, right-click `app/src/test/java/.../SportsRepositoryTest` and choose **Run**. Or run this from the project folder:

```
./gradlew testDebugUnitTest
```

The 32 tests cover overlapping windows (including different dates and back-to-back bookings), stock limits, invalid times and quantities, cancellation permissions, status transitions, overdue display, deactivation, deletion restrictions, and the user/reservation ID formats. They run in the repository's local mode with in-memory sample data, so no device or Firebase connection is needed.

## Scope limitations

No payments or penalty fees, no push/SMS/email reminders, no barcode/QR or per-unit tracking (inventory is tracked by quantity per item type), no maintenance history, no student information system integration, no separate admin role or analytics, single campus only.
