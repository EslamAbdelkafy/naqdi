package com.example.data.cloud

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class CloudUserProfile(
    val uid: String,
    val email: String,
    val displayName: String,
    val photoUrl: String = "",
    val emailVerified: Boolean = true
)

sealed interface GoogleSignInOutcome {
    data class Success(val user: CloudUserProfile) : GoogleSignInOutcome
    data object Cancelled : GoogleSignInOutcome
    data class Error(val messageAr: String, val messageEn: String) : GoogleSignInOutcome
}

class FirebaseAuthManager(private val appContext: Context) {
    companion object {
        private const val TAG = "NaqdiFirebaseAuth"
    }

    private val auth: FirebaseAuth? = FirebaseConfigLoader.getAuth(appContext)
    private val _currentUser = MutableStateFlow(auth?.currentUser?.toCloudUser())
    val currentUser: StateFlow<CloudUserProfile?> = _currentUser.asStateFlow()

    val isConfigured: Boolean
        get() = auth != null && !FirebaseConfigLoader.loadConfig(appContext)?.oAuthClientId.isNullOrBlank()

    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        _currentUser.value = firebaseAuth.currentUser?.toCloudUser()
    }

    init {
        try {
            auth?.addAuthStateListener(authStateListener)
        } catch (e: Exception) {
            Log.w(TAG, "Auth listener skipped: ${e.message}")
        }
    }

    fun getFirebaseAuth(): FirebaseAuth? = auth

    fun getInstalledApkSha1(): String = computeSigningSha1(appContext)

    suspend fun signInWithGoogle(activityContext: Context): GoogleSignInOutcome {
        val firebaseAuth = auth ?: return GoogleSignInOutcome.Error(
            messageAr = "إعدادات Firebase غير متاحة حالياً.",
            messageEn = "Firebase configuration is currently unavailable."
        )
        val config = FirebaseConfigLoader.loadConfig(appContext)
        val webClientId = config?.oAuthClientId?.trim().orEmpty()
        if (webClientId.isEmpty()) {
            return GoogleSignInOutcome.Error(
                messageAr = "معرّف Google OAuth غير مهيأ.",
                messageEn = "Google OAuth client ID is not configured."
            )
        }

        val uiContext: Context = findActivity(activityContext) ?: activityContext
        val credentialManager = CredentialManager.create(uiContext)

        // Primary flow: explicit "Sign in with Google" dialog (recommended for button clicks;
        // avoids One-Tap cooldowns and supports choosing/adding any Google account on device).
        val signInButtonRequest = GetCredentialRequest.Builder()
            .addCredentialOption(
                GetSignInWithGoogleOption.Builder(webClientId).build()
            )
            .build()

        // Fallback flow: Google ID option if the explicit dialog is unavailable on this device.
        val googleIdFallbackRequest = GetCredentialRequest.Builder()
            .addCredentialOption(
                GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(webClientId)
                    .setAutoSelectEnabled(false)
                    .build()
            )
            .build()

        return try {
            val response = try {
                credentialManager.getCredential(
                    request = signInButtonRequest,
                    context = uiContext
                )
            } catch (e: GetCredentialCancellationException) {
                throw e
            } catch (primaryError: GetCredentialException) {
                Log.w(TAG, "SignInWithGoogleOption failed (${primaryError.type}): ${primaryError.errorMessage}", primaryError)
                try {
                    credentialManager.getCredential(
                        request = googleIdFallbackRequest,
                        context = uiContext
                    )
                } catch (fallbackError: GetCredentialCancellationException) {
                    throw fallbackError
                } catch (fallbackError: Exception) {
                    Log.e(TAG, "GetGoogleIdOption fallback failed: ${fallbackError.message}", fallbackError)
                    throw primaryError
                }
            }

            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleToken = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCred = GoogleAuthProvider.getCredential(googleToken.idToken, null)
                val authResult = firebaseAuth.signInWithCredential(firebaseCred).awaitResult()
                val user = authResult.user?.toCloudUser()
                if (user != null) {
                    _currentUser.value = user
                    GoogleSignInOutcome.Success(user)
                } else {
                    GoogleSignInOutcome.Error(
                        messageAr = "تعذر إكمال تسجيل الدخول بحساب Google.",
                        messageEn = "Could not complete Google Sign-In."
                    )
                }
            } else {
                GoogleSignInOutcome.Error(
                    messageAr = "نوع بيانات الدخول غير مدعوم.",
                    messageEn = "Unsupported credential type returned."
                )
            }
        } catch (e: GetCredentialCancellationException) {
            val rawMsg = e.errorMessage?.toString().orEmpty()
            val installedSha1 = getInstalledApkSha1()
            Log.w(TAG, "GetCredentialCancellationException: msg='$rawMsg', sha1='$installedSha1'")

            val isConfigOrReauthAbort =
                rawMsg.contains("reauth", ignoreCase = true) ||
                    rawMsg.contains("16", ignoreCase = true) ||
                    rawMsg.contains("284", ignoreCase = true) ||
                    rawMsg.contains("failed", ignoreCase = true) ||
                    rawMsg.contains("console", ignoreCase = true) ||
                    rawMsg.contains("blocked", ignoreCase = true)

            if (isConfigOrReauthAbort) {
                val shaHintAr = if (installedSha1.isNotEmpty()) "\nبصمة SHA-1 لهذه النسخة:\n\u2066$installedSha1\u2069" else ""
                val shaHintEn = if (installedSha1.isNotEmpty()) "\nThis APK SHA-1:\n\u2066$installedSha1\u2069" else ""
                GoogleSignInOutcome.Error(
                    messageAr = "رفضت خدمات Google إتمام الدخول (تطابق بصمة التوقيع SHA-1 أو إعدادات OAuth). أضف بصمة هذه النسخة في Firebase أو استخدم نفس مفتاح التوقيع الثابت.$shaHintAr",
                    messageEn = "Google Play Services aborted sign-in (SHA-1 mismatch or OAuth config). Add this APK's SHA-1 in Firebase Console or use a fixed signing keystore.$shaHintEn"
                )
            } else {
                GoogleSignInOutcome.Cancelled
            }
        } catch (e: NoCredentialException) {
            val installedSha1 = getInstalledApkSha1()
            val shaHintAr = if (installedSha1.isNotEmpty()) "\nSHA-1:\n\u2066$installedSha1\u2069" else ""
            val shaHintEn = if (installedSha1.isNotEmpty()) "\nSHA-1:\n\u2066$installedSha1\u2069" else ""
            Log.e(TAG, "NoCredentialException: ${e.errorMessage}, sha1=$installedSha1", e)
            GoogleSignInOutcome.Error(
                messageAr = "تعذر العثور على بيانات تسجيل الدخول. تأكد من تسجيل تطبيق Android (com.naqdi.app) وبصمة SHA-1 في Firebase Console، ووجود حساب Google فعّال على الجهاز.$shaHintAr",
                messageEn = "Google Sign-In credentials unavailable. Ensure Android app (com.naqdi.app) with its SHA-1 fingerprint is added in Firebase Console and a Google account is signed in on this device.$shaHintEn"
            )
        } catch (e: GetCredentialException) {
            Log.e(TAG, "GetCredentialException (${e.type}): ${e.errorMessage}", e)
            val detail = e.errorMessage?.toString()?.take(140).orEmpty()
            GoogleSignInOutcome.Error(
                messageAr = if (detail.isNotEmpty()) {
                    "تعذر تسجيل الدخول عبر Google ($detail). تأكد من إضافة تطبيق Android وبصمة SHA-1 في Firebase Console."
                } else {
                    "تعذر تسجيل الدخول عبر Google. تأكد من إضافة تطبيق Android وبصمة SHA-1 في Firebase Console."
                },
                messageEn = if (detail.isNotEmpty()) {
                    "Google Sign-In failed ($detail). Verify Android app & SHA-1 in Firebase Console."
                } else {
                    "Google Sign-In failed. Verify Android app & SHA-1 in Firebase Console."
                }
            )
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(TAG, "Google ID token parse error", e)
            GoogleSignInOutcome.Error(
                messageAr = "تعذر التحقق من رمز دخول Google.",
                messageEn = "Failed to verify Google ID token."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Google Sign-In failed", e)
            val detail = e.localizedMessage?.take(140).orEmpty()
            GoogleSignInOutcome.Error(
                messageAr = if (detail.isNotEmpty()) "تعذر تسجيل الدخول: $detail" else "تعذر تسجيل الدخول بحساب Google.",
                messageEn = if (detail.isNotEmpty()) "Sign-in failed: $detail" else "Google Sign-In failed."
            )
        }
    }

    private fun findActivity(context: Context): Activity? {
        var ctx: Context? = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return ctx as? Activity
    }

    @Suppress("DEPRECATION")
    private fun computeSigningSha1(context: Context): String {
        return try {
            val pm = context.packageManager
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (certBytes == null) return ""
            val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
            digest.joinToString(":") { b -> "%02X".format(b) }
        } catch (_: Exception) {
            ""
        }
    }

    suspend fun signOut() {
        try {
            auth?.signOut()
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseAuth signOut warning: ${e.message}")
        }
        try {
            val credentialManager = CredentialManager.create(appContext)
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
        }
        _currentUser.value = null
    }

    fun cleanup() {
        try {
            auth?.removeAuthStateListener(authStateListener)
        } catch (_: Exception) {
        }
    }

    private fun FirebaseUser.toCloudUser(): CloudUserProfile = CloudUserProfile(
        uid = uid,
        email = email.orEmpty(),
        displayName = displayName.orEmpty().ifBlank { email?.substringBefore("@").orEmpty() },
        photoUrl = photoUrl?.toString().orEmpty(),
        emailVerified = isEmailVerified
    )
}
