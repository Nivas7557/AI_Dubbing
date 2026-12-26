// File: AppCheckInitializer.kt
// Purpose: Configures Firebase App Check (Debug token / reCAPTCHA) before Gemini calls
// and produces actionable debug-token setup errors on sideloaded debug builds.
package com.example.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckToken
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

// Custom exception carrying Firebase debug token & project ID for guided UI recovery.
class AppCheckSetupException(
    message: String,
    val debugToken: String? = null,
    val firebaseProjectId: String? = null,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

// Installs the best available App Check provider factory at app startup.
fun configureAppCheck(context: Context, intent: Intent?) {
    val appContext = context.applicationContext
    try {
        val firebaseApp = if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        } else {
            FirebaseApp.getInstance()
        }
        if (firebaseApp == null) {
            Log.e(
                TAG,
                "FirebaseApp.initializeApp() returned null — google-services.json resources " +
                    "(google_app_id / project_id) are missing from this APK build."
            )
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)

            if (!debugToken.isNullOrEmpty()) {
                val persistenceKey = firebaseApp.persistenceKey
                val prefs = appContext.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                // Synchronous commit ensures the debug token is written before the provider reads it.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured successfully.")
            } else {
                Log.w(TAG, "No debug token found in Intent extra; using persisted/generated debug secret.")
            }

            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val resId = appContext.resources.getIdentifier(
                RECAPTCHA_SITE_KEY_RES,
                "string",
                appContext.packageName
            )
            val siteKey = if (resId != 0) appContext.getString(resId).trim() else ""
            if (siteKey.isNotBlank() && siteKey != "recaptcha-site-key-pending-publish") {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found or blank in package.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

private var lastRateLimitAtMs: Long = 0L
private const val RATE_LIMIT_COOLDOWN_MS = 45_000L

// Pre-flight guard verifying App Check returns a valid token before invoking Firebase AI Logic.
suspend fun verifyAppCheckBeforeAiCall(context: Context) {
    val appContext = context.applicationContext
    val app = if (FirebaseApp.getApps(appContext).isEmpty()) {
        FirebaseApp.initializeApp(appContext)
    } else {
        FirebaseApp.getInstance()
    } ?: throw IllegalStateException(
        "Firebase is not configured in this APK build (missing app/google-services.json)."
    )

    val projectId = app.options.projectId ?: "ai-dubbing-a94f7"
    val localSecret = if (BuildConfig.DEBUG) readLocalDebugSecret(appContext, app) else null

    // Avoid hammering Firebase's debug token endpoint while a rate-limit window is active.
    val elapsedSinceLimit = System.currentTimeMillis() - lastRateLimitAtMs
    if (BuildConfig.DEBUG && lastRateLimitAtMs > 0L && elapsedSinceLimit < RATE_LIMIT_COOLDOWN_MS) {
        val waitSec = ((RATE_LIMIT_COOLDOWN_MS - elapsedSinceLimit) / 1000L).coerceAtLeast(1L)
        throw AppCheckSetupException(
            message = "Firebase App Check is cooling down after 'Too many attempts.' (wait ~${waitSec}s). " +
                "Verify this token is added under project '$projectId' -> App Check -> Apps -> ${appContext.packageName} -> Manage debug tokens, " +
                "or tap 'Reset Token' to generate a fresh UUID.",
            debugToken = localSecret,
            firebaseProjectId = projectId
        )
    }

    val appCheck = FirebaseAppCheck.getInstance(app)
    // Only ONE token request per attempt (never forceRefresh twice back-to-back!).
    val result = fetchTokenOnce(appCheck, forceRefresh = false)
    if (result.isSuccess) {
        lastRateLimitAtMs = 0L
        return
    }

    val error = result.exceptionOrNull()
    val rawReason = error?.localizedMessage ?: "Debug token not allowlisted"
    val isRateLimited = rawReason.contains("too many attempts", ignoreCase = true)
    if (isRateLimited) {
        lastRateLimitAtMs = System.currentTimeMillis()
    }
    Log.w(TAG, "App Check token request failed (project=$projectId, rateLimited=$isRateLimited): $rawReason", error)

    if (BuildConfig.DEBUG) {
        val latestSecret = readLocalDebugSecret(appContext, app)
        val guidance = if (isRateLimited) {
            "Firebase App Check rate-limited this token ('Too many attempts.') on project '$projectId'. " +
                "Wait ~15 min or tap 'Reset Token' below and register the new token under " +
                "Firebase Console ($projectId) -> App Check -> Apps -> ${appContext.packageName} -> Manage debug tokens."
        } else {
            "App Check blocked this debug build on project '$projectId' ($rawReason). " +
                "Copy the Debug Token below and add it in Firebase Console ($projectId) -> App Check -> Apps -> ${appContext.packageName} -> Manage debug tokens."
        }
        throw AppCheckSetupException(
            message = guidance,
            debugToken = latestSecret,
            firebaseProjectId = projectId,
            cause = error
        )
    } else {
        throw AppCheckSetupException(
            message = "App Check verification failed on project '$projectId': $rawReason",
            firebaseProjectId = projectId,
            cause = error
        )
    }
}

// Suspends over Firebase Task callback to retrieve a single App Check token.
private suspend fun fetchTokenOnce(
    appCheck: FirebaseAppCheck,
    forceRefresh: Boolean
): Result<AppCheckToken> = suspendCancellableCoroutine { cont ->
    appCheck.getAppCheckToken(forceRefresh).addOnCompleteListener { task ->
        if (!cont.isActive) return@addOnCompleteListener
        if (task.isSuccessful && task.result != null) {
            cont.resume(Result.success(task.result))
        } else {
            cont.resume(
                Result.failure(
                    task.exception ?: IllegalStateException("App Check returned an empty token.")
                )
            )
        }
    }
}

// Generates and synchronously stores a fresh UUID debug secret to escape a rate-limited token.
fun rotateLocalDebugSecret(context: Context): String? {
    return runCatching {
        val appContext = context.applicationContext
        val app = if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        } else {
            FirebaseApp.getInstance()
        } ?: return null

        val newToken = java.util.UUID.randomUUID().toString()
        val prefs = appContext.getSharedPreferences(
            "$DEBUG_STORE_PREFIX${app.persistenceKey}",
            Context.MODE_PRIVATE
        )
        prefs.edit()
            .putString(DEBUG_SECRET_KEY, newToken)
            .commit()
        lastRateLimitAtMs = 0L
        Log.i(TAG, "Rotated App Check debug secret for project=${app.options.projectId}")
        newToken
    }.getOrNull()
}

// Reads the persisted local debug secret from Firebase's internal SharedPreferences.
fun readLocalDebugSecret(context: Context, app: FirebaseApp = FirebaseApp.getInstance()): String? {
    return runCatching {
        val prefs = context.applicationContext.getSharedPreferences(
            "$DEBUG_STORE_PREFIX${app.persistenceKey}",
            Context.MODE_PRIVATE
        )
        prefs.getString(DEBUG_SECRET_KEY, null)?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
