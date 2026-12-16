# Naqdi (نقدي) Firestore Security Specification (Phase 0 TDD)

## 1. Data Invariants & Master Source of Truth

1. **Strict Single-Tenant Ownership (`/users/{userId}`)**:
   - Every financial record lives strictly beneath `/users/{userId}`.
   - `userId` MUST equal `request.auth.uid`, and `request.auth.token.email_verified == true` is required for every read and write.
   - No cross-user reads, writes, or collection queries are permitted under any circumstance.
2. **Master Gate Relational Integrity**:
   - Subcollections under `/users/{userId}/...` require `exists(/databases/$(database)/documents/users/$(userId))` on write and verify the parent document exists and is owned by `request.auth.uid`.
   - Subcollections under `/users/{userId}/accounts/{accountId}/...` verify parent account existence and `accountId == incoming().accountId`.
   - Subcollections under `/users/{userId}/accounts/{accountId}/customers/{customerId}/entries/{entryId}` verify parent customer existence and `customerId == incoming().customerId`.
3. **Zero Sensitive Secrets or Blobs in Cloud**:
   - User PINs (plaintext or hashed), biometric keys, and raw Base64 receipt blobs are NEVER permitted keys in any Firestore document. Any write containing `pin`, `pinHash`, `attachments`, or unknown shadow keys is rejected via `keys().hasOnly(...)`.
4. **Temporal & Immutability Integrity**:
   - `createdAt` MUST equal `request.time` on `create` and MUST remain immutable (`incoming().createdAt == existing().createdAt`) on `update`.
   - `updatedAt` MUST equal `request.time` on both `create` and `update`.
   - `ownerId`, `accountId`, and `customerId` are strictly immutable after creation.
5. **Path ID & Volumetric Bounds**:
   - Every single-document operation validates path IDs with `isValidId(id)` (`^[a-zA-Z0-9_\-]+$`, max 128 chars).
   - Every string, list, and map field enforces explicit `.size()` bounds synchronized verbatim with `firebase-blueprint.json`.

## 2. The "Dirty Dozen" Adversarial Payloads (All MUST return PERMISSION_DENIED)

1. **Cross-Tenant PII Read**: Authenticated User B attempts `get` on `/users/userA`.
2. **Unverified Email Write**: Authenticated User A with `email_verified: false` attempts `create` on `/users/userA`.
3. **Identity Spoofing on Create**: User A attempts to create `/users/userA/accounts/acc_1` with `ownerId: "userB"`.
4. **Shadow Field Injection (PIN Leakage)**: User A attempts to write `/users/userA` including ghost field `"pin": "1234"` or `"isAdmin": true`.
5. **Client-Forged Timestamp**: User A attempts to create `/users/userA/accounts/acc_1` with client timestamp `createdAt` instead of `request.time`.
6. **Immutable Field Mutation**: User A attempts to update `/users/userA/accounts/acc_1` changing `ownerId` or `createdAt`.
7. **Orphaned Transaction Write**: User A attempts to create `/users/userA/accounts/nonexistent/transactions/tx_1` where parent account does not exist.
8. **Cross-Account Parent Spoofing**: User A creates `/users/userA/accounts/acc_1/transactions/tx_1` with `accountId: "acc_2"`.
9. **Path ID Poisoning**: User A attempts to create `/users/userA/accounts/<200-char-or-invalid-chars>` violating `isValidId`.
10. **Volumetric Resource Poisoning**: User A attempts to update `/users/userA/accounts/acc_1/transactions/tx_1` with a 10KB `note` string (exceeding 500-char bound).
11. **Value Type Poisoning on Update**: User A updates whitelisted field `amount` on a transaction with a string `"9999"` instead of a number.
12. **Unbounded Array / Shadow Key on Update**: User A updates `/users/userA` with `balAccountOrder` containing 150 elements (exceeding 100-item bound) or adding an unlisted field.
