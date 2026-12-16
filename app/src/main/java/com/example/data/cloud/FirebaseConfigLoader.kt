package com.example.data.cloud

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import org.json.JSONObject

data class FirebaseAppletConfig(
    val projectId: String,
    val appId: String,
    val apiKey: String,
    val authDomain: String,
    val firestoreDatabaseId: String,
    val storageBucket: String,
    val messagingSenderId: String,
    val oAuthClientId: String
)

/**
 * Loads the provisioned firebase-applet-config.json bundled from the project root
 * and initializes FirebaseApp, FirebaseAuth, and FirebaseFirestore bound to the
 * exact provisioned firestoreDatabaseId.
 */
object FirebaseConfigLoader {
    private const val TAG = "NaqdiFirebaseConfig"
    private const val ASSET_NAME = "firebase-applet-config.json"

    @Volatile
    private var cachedConfig: FirebaseAppletConfig? = null

    @Volatile
    private var initializedApp: FirebaseApp? = null

    fun loadConfig(context: Context): FirebaseAppletConfig? {
        cachedConfig?.let { return it }
        return try {
            val raw = context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            val projectId = json.optString("projectId", "").trim()
            val appId = json.optString("appId", "").trim()
            val apiKey = json.optString("apiKey", "").trim()
            if (projectId.isEmpty() || appId.isEmpty() || apiKey.isEmpty() || projectId == "remixed-project-id") {
                return null
            }
            val parsed = FirebaseAppletConfig(
                projectId = projectId,
                appId = appId,
                apiKey = apiKey,
                authDomain = json.optString("authDomain", "").trim(),
                firestoreDatabaseId = json.optString("firestoreDatabaseId", "(default)").trim().ifEmpty { "(default)" },
                storageBucket = json.optString("storageBucket", "").trim(),
                messagingSenderId = json.optString("messagingSenderId", "").trim(),
                oAuthClientId = json.optString("oAuthClientId", "").trim()
            )
            cachedConfig = parsed
            parsed
        } catch (e: Exception) {
            Log.w(TAG, "Firebase applet config not available: ${e.message}")
            null
        }
    }

    @Synchronized
    fun ensureFirebaseApp(context: Context): FirebaseApp? {
        initializedApp?.let { return it }
        return try {
            val existing = FirebaseApp.getApps(context.applicationContext).firstOrNull()
            if (existing != null) {
                initializedApp = existing
                return existing
            }
            val cfg = loadConfig(context) ?: return null
            val builder = FirebaseOptions.Builder()
                .setProjectId(cfg.projectId)
                .setApplicationId(cfg.appId)
                .setApiKey(cfg.apiKey)
            if (cfg.storageBucket.isNotEmpty()) {
                builder.setStorageBucket(cfg.storageBucket)
            }
            if (cfg.messagingSenderId.isNotEmpty()) {
                builder.setGcmSenderId(cfg.messagingSenderId)
            }
            val created = FirebaseApp.initializeApp(context.applicationContext, builder.build())
            initializedApp = created
            created
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseApp initialization skipped: ${e.message}")
            null
        }
    }

    fun getAuth(context: Context): FirebaseAuth? {
        val app = ensureFirebaseApp(context) ?: return null
        return try {
            FirebaseAuth.getInstance(app)
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseAuth unavailable: ${e.message}")
            null
        }
    }

    fun getFirestore(context: Context): FirebaseFirestore? {
        val app = ensureFirebaseApp(context) ?: return null
        val cfg = loadConfig(context)
        val dbId = cfg?.firestoreDatabaseId?.takeIf { it.isNotBlank() && it != "(default)" }
        return try {
            if (dbId != null) {
                FirebaseFirestore.getInstance(app, dbId)
            } else {
                FirebaseFirestore.getInstance(app)
            }
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseFirestore unavailable: ${e.message}")
            null
        }
    }
}
