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

        val debugToken = if (BuildConfig.DEBUG) intent?.getStringExtra(DEBUG_TOKEN_EXTRA) else null

        if (BuildConfig.DEBUG && !debugToken.isNullOrEmpty()) {
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            val prefs = appContext.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            prefs.edit()
                .putString(DEBUG_SECRET_KEY, debugToken)
                .commit()
            Log.d(TAG, "App Check debug secret configured successfully.")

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
            } else if (BuildConfig.DEBUG) {
                Log.w(TAG, "No debug token or reCAPTCHA site key found; installing DebugAppCheckProviderFactory.")
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
            } else {
                Log.e(TAG, "recaptcha_site_key string resource not found or blank in package.")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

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

    val appCheck = FirebaseAppCheck.getInstance(app)
    val initialResult = fetchTokenOnce(appCheck, forceRefresh = false)
    if (initialResult.isSuccess) return

    val initialError = initialResult.exceptionOrNull()
    Log.w(TAG, "Primary App Check provider failed: ${initialError?.message}", initialError)

    if (BuildConfig.DEBUG) {
        appCheck.installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
        val debugResult = fetchTokenOnce(appCheck, forceRefresh = true)
        if (debugResult.isSuccess) return

        val debugError = debugResult.exceptionOrNull()
        val localSecret = readLocalDebugSecret(appContext, app)
        val projectId = app.options.projectId ?: "gen-lang-client-0688490109"
        val primaryReason = initialError?.localizedMessage ?: "reCAPTCHA verification failed"
        val debugReason = debugError?.localizedMessage ?: "Debug token not allowlisted"

        throw AppCheckSetupException(
            message = "App Check blocked this sideloaded build ($primaryReason; $debugReason). " +
                "Copy the Debug Token below and add it in Firebase Console -> App Check -> Apps -> ${appContext.packageName} -> Manage debug tokens.",
            debugToken = localSecret,
            firebaseProjectId = projectId,
            cause = debugError ?: initialError
        )
    } else {
        val reason = initialError?.localizedMessage ?: "App Check token is invalid."
        throw AppCheckSetupException(
            message = "App Check verification failed: $reason",
            firebaseProjectId = app.options.projectId,
            cause = initialError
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
