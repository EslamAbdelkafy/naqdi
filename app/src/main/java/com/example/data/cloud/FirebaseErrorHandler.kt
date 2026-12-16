package com.example.data.cloud

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write")
}

data class FirestoreProviderInfo(
    val providerId: String?,
    val email: String?
)

data class FirestoreAuthInfo(
    val userId: String?,
    val email: String?,
    val emailVerified: Boolean?,
    val isAnonymous: Boolean?,
    val tenantId: String?,
    val providerInfo: List<FirestoreProviderInfo>
)

data class FirestoreErrorInfo(
    val error: String,
    val operationType: OperationType,
    val path: String?,
    val authInfo: FirestoreAuthInfo
) {
    fun toJsonString(): String {
        val providersJson = authInfo.providerInfo.joinToString(prefix = "[", postfix = "]") { p ->
            """{"providerId":${jsonStrOrNull(p.providerId)},"email":${jsonStrOrNull(p.email)}}"""
        }
        val authJson = buildString {
            append("{")
            append("\"userId\":${jsonStrOrNull(authInfo.userId)},")
            append("\"email\":${jsonStrOrNull(authInfo.email)},")
            append("\"emailVerified\":${authInfo.emailVerified ?: "null"},")
            append("\"isAnonymous\":${authInfo.isAnonymous ?: "null"},")
            append("\"tenantId\":${jsonStrOrNull(authInfo.tenantId)},")
            append("\"providerInfo\":$providersJson")
            append("}")
        }
        return """{"error":${jsonStrOrNull(error)},"operationType":${jsonStrOrNull(operationType.value)},"path":${jsonStrOrNull(path)},"authInfo":$authJson}"""
    }

    private fun jsonStrOrNull(value: String?): String {
        if (value == null) return "null"
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}

class FirestoreOperationException(
    val errorInfo: FirestoreErrorInfo,
    cause: Throwable? = null
) : RuntimeException(errorInfo.toJsonString(), cause)

object FirebaseErrorHandler {
    private const val TAG = "NaqdiFirestore"

    fun buildErrorInfo(
        error: Throwable,
        operationType: OperationType,
        path: String?,
        user: FirebaseUser?
    ): FirestoreErrorInfo {
        val providers = user?.providerData?.map { p ->
            FirestoreProviderInfo(
                providerId = p.providerId,
                email = p.email
            )
        } ?: emptyList()

        return FirestoreErrorInfo(
            error = error.message ?: error.toString(),
            operationType = operationType,
            path = path,
            authInfo = FirestoreAuthInfo(
                userId = user?.uid,
                email = user?.email,
                emailVerified = user?.isEmailVerified,
                isAnonymous = user?.isAnonymous,
                tenantId = user?.tenantId,
                providerInfo = providers
            )
        )
    }

    fun handleFirestoreError(
        error: Throwable,
        operationType: OperationType,
        path: String?,
        auth: FirebaseAuth?
    ): Nothing {
        val errInfo = buildErrorInfo(error, operationType, path, auth?.currentUser)
        val serialized = errInfo.toJsonString()
        Log.e(TAG, "Firestore Error: $serialized")
        throw FirestoreOperationException(errInfo, error)
    }

    /**
     * Startup connection check against Firestore server to catch configuration issues early.
     */
    suspend fun testFirestoreConnection(db: FirebaseFirestore?) {
        if (db == null) return
        try {
            db.collection("test").document("connection").get(Source.SERVER).awaitResult()
        } catch (error: Throwable) {
            val msg = error.message.orEmpty()
            if (msg.contains("the client is offline", ignoreCase = true)) {
                Log.e(TAG, "Please check your Firebase configuration.")
            }
        }
    }
}

suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exc ->
        if (cont.isActive) cont.resumeWithException(exc)
    }
    addOnCanceledListener {
        cont.cancel()
    }
}
