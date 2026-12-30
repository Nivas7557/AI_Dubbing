// File: AppCheckInitializer.kt
// Purpose: Configures Firebase App Check (Debug token / reCAPTCHA) before Gemini calls
// and produces actionable debug-token setup errors on sideloaded debug builds.
package com.example.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.example.R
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

private var lastRateLimitAtMs: Long = 0L
private var rotatedThisSession: Boolean = false
private var lastInitFailureReason: String? = null
private var appCheckProviderInstalled: Boolean = false
private const val RATE_LIMIT_COOLDOWN_MS = 45_000L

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
            lastInitFailureReason = "FirebaseApp.initializeApp() returned null (google-services.json missing in APK)."
            Log.e(
                TAG,
                "FirebaseApp.initializeApp() returned null — google-services.json resources " +
                    "(google_app_id / project_id) are missing from this APK build."
            )
            return
        }

        if (BuildConfig.DEBUG) {
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            ensureStableDebugSecret(appContext, firebaseApp, debugToken)

            FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            appCheckProviderInstalled = true
            lastInitFailureReason = null
            Log.d(TAG, "DebugAppCheckProviderFactory installed.")
        } else {
            val siteKey = resolveRecaptchaSiteKey(appContext)
            if (siteKey.isNotBlank() && siteKey != "recaptcha-site-key-pending-publish") {
                FirebaseAppCheck.getInstance(firebaseApp).installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                appCheckProviderInstalled = true
                lastInitFailureReason = null
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            } else {
                val msg = "reCAPTCHA site key (recaptcha_site_key) is missing or blank in this release APK."
                appCheckProviderInstalled = false
                lastInitFailureReason = msg
                Log.e(TAG, msg)
            }
        }
    } catch (e: Throwable) {
        appCheckProviderInstalled = false
        lastInitFailureReason = "App Check provider init error: ${e.javaClass.simpleName}: ${e.localizedMessage ?: "unknown"}"
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

private fun resolveRecaptchaSiteKey(appContext: Context): String {
    // Direct R.string reference prevents Android Resource Shrinker (isShrinkResources = true)
    // from stripping recaptcha_site_key out of minified release APKs.
    val direct = runCatching {
        appContext.getString(R.string.recaptcha_site_key).trim()
    }.getOrDefault("")
    if (direct.isNotBlank()) return direct

    val resId = appContext.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        appContext.packageName
    )
    return if (resId != 0) {
        runCatching { appContext.getString(resId).trim() }.getOrDefault("")
    } else {
        ""
    }
}

// Snapshot of the active local Firebase project & debug token state for proactive UI display.
data class DebugTokenSnapshot(
    val projectId: String,
    val packageName: String,
    val token: String?,
    val needsRestart: Boolean
)

// Ensures a trimmed debug secret is synchronously saved before DebugAppCheckProvider reads it.
private fun ensureStableDebugSecret(appContext: Context, firebaseApp: FirebaseApp, intentToken: String?) {
    val prefs = appContext.getSharedPreferences(
        "$DEBUG_STORE_PREFIX${firebaseApp.persistenceKey}",
        Context.MODE_PRIVATE
    )
    val cleanIntent = intentToken?.trim()?.takeIf { it.isNotEmpty() }
    val existing = prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotEmpty() }
    when {
        cleanIntent != null -> {
            prefs.edit().putString(DEBUG_SECRET_KEY, cleanIntent).commit()
            Log.d(TAG, "App Check debug secret loaded from Intent extra.")
        }
        existing == null -> {
            val generated = java.util.UUID.randomUUID().toString()
            prefs.edit().putString(DEBUG_SECRET_KEY, generated).commit()
            Log.i(TAG, "Pre-seeded persistent App Check debug secret for project=${firebaseApp.options.projectId}")
        }
        else -> {
            Log.d(TAG, "Reusing persisted App Check debug secret for project=${firebaseApp.options.projectId}")
        }
    }
}

// Returns the active project ID, local debug secret (in debug builds), and restart requirement.
fun getDebugTokenSnapshot(context: Context): DebugTokenSnapshot {
    val appContext = context.applicationContext
    val app = runCatching {
        if (FirebaseApp.getApps(appContext).isEmpty()) {
            FirebaseApp.initializeApp(appContext)
        } else {
            FirebaseApp.getInstance()
        }
    }.getOrNull()
    val projectId = app?.options?.projectId ?: "ai-dubbing-a94f7"
    val token = if (BuildConfig.DEBUG && app != null) readLocalDebugSecret(appContext, app) else null
    return DebugTokenSnapshot(
        projectId = projectId,
        packageName = appContext.packageName,
        token = token,
        needsRestart = rotatedThisSession
    )
}

// Pre-flight guard verifying App Check returns a valid token before invoking Firebase AI Logic.
suspend fun verifyAppCheckBeforeAiCall(context: Context) {
    val appContext = context.applicationContext
    val app = if (FirebaseApp.getApps(appContext).isEmpty()) {
        FirebaseApp.initializeApp(appContext)
    } else {
        FirebaseApp.getInstance()
    } ?: throw IllegalStateException(
        "Firebase is not configured in this APK build (missing app/google-services.json). Commit it to your private repo or add GOOGLE_SERVICES_JSON_BASE64 in GitHub Secrets and rebuild — or use Offline Mode."
    )

    val projectId = app.options.projectId ?: "ai-dubbing-a94f7"
    val localSecret = if (BuildConfig.DEBUG) readLocalDebugSecret(appContext, app) else null

    if (BuildConfig.DEBUG && rotatedThisSession) {
        throw AppCheckSetupException(
            message = "You rotated the Debug Token in this session. Add it to Firebase Console ($projectId -> App Check -> Apps -> ${appContext.packageName} -> Manage debug tokens), then force-close and reopen VoxDub once so Firebase activates it.",
            debugToken = localSecret,
            firebaseProjectId = projectId
        )
    }

    // Avoid hammering Firebase's debug token endpoint while a rate-limit window is active.
    val elapsedSinceLimit = System.currentTimeMillis() - lastRateLimitAtMs
    if (BuildConfig.DEBUG && lastRateLimitAtMs > 0L && elapsedSinceLimit < RATE_LIMIT_COOLDOWN_MS) {
        val waitSec = ((RATE_LIMIT_COOLDOWN_MS - elapsedSinceLimit) / 1000L).coerceAtLeast(1L)
        throw AppCheckSetupException(
            message = "Cooling down after 'Too many attempts.' (wait ~${waitSec}s). " +
                "Or switch to Free Offline / Free GPU mode with zero App Check needed.",
            debugToken = localSecret,
            firebaseProjectId = projectId
        )
    }

    // If provider wasn't installed yet (e.g. activity recreation edge case), attempt once before token request.
    if (!appCheckProviderInstalled) {
        configureAppCheck(appContext, null)
    }

    val appCheck = FirebaseAppCheck.getInstance(app)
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
            "Firebase rate-limited this token ('Too many attempts.') on '$projectId'. Wait ~15 min, generate a new token, or use Free Offline / Free GPU mode right now."
        } else {
            "Firebase rejected this debug token on '$projectId' ($rawReason). Register the exact token below in Firebase Console, then force-close & reopen VoxDub."
        }
        throw AppCheckSetupException(
            message = guidance,
            debugToken = latestSecret,
            firebaseProjectId = projectId,
            cause = error
        )
    } else {
        val initHint = lastInitFailureReason
        val message = if (!initHint.isNullOrBlank() || rawReason.contains("No AppCheckProvider installed", ignoreCase = true)) {
            "App Check provider failed to load in this release APK (${initHint ?: rawReason}). Rebuild with keep.xml & reCAPTCHA ProGuard rules, or switch to Free Offline / Free GPU mode."
        } else {
            "App Check verification failed on project '$projectId' ($rawReason). " +
                "Verify that package '${appContext.packageName}' and this APK's release keystore SHA-256 " +
                "are registered in Firebase Console ($projectId -> App Check / reCAPTCHA Enterprise), " +
                "or switch to Free Offline / Colab GPU mode."
        }
        throw AppCheckSetupException(
            message = message,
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
        rotatedThisSession = true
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
        prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
