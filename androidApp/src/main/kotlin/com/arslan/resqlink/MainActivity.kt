package com.arslan.resqlink

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.util.Base64
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ==========================================
// SECURITY & CRYPTOGRAPHIC HASHING UTILS
// ==========================================
private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val RESQLINK_KEY_ALIAS = "resqlink_master_aes_gcm_key"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_BITS = 128

private fun getOrCreateResQLinkSecretKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existingEntry = keyStore.getEntry(RESQLINK_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
    if (existingEntry != null) {
        return existingEntry.secretKey
    }

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
        RESQLINK_KEY_ALIAS,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
    )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()

    keyGenerator.init(spec)
    return keyGenerator.generateKey()
}

fun encryptSensitiveLocalValue(plainText: String): String {
    if (plainText.isEmpty()) return ""
    return try {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateResQLinkSecretKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))

        val combined = ByteArray(1 + iv.size + cipherBytes.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    } catch (_: Exception) {
        ""
    }
}

fun decryptSensitiveLocalValue(storedValue: String?): String {
    if (storedValue.isNullOrBlank()) return ""
    return try {
        val combined = Base64.decode(storedValue, Base64.NO_WRAP)
        if (combined.size < 3) return ""
        val ivLength = combined[0].toInt() and 0xFF
        if (ivLength <= 0 || combined.size <= 1 + ivLength) return ""

        val iv = combined.copyOfRange(1, 1 + ivLength)
        val cipherBytes = combined.copyOfRange(1 + ivLength, combined.size)

        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateResQLinkSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
    } catch (_: Exception) {
        ""
    }
}

// ==========================================
// SECURITY & CRYPTOGRAPHIC HASHING UTILS
// ==========================================
fun hashPassword(password: String, salt: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(salt)
    val hashBytes = digest.digest(password.toByteArray(Charsets.UTF_8))
    return Base64.encodeToString(hashBytes, Base64.NO_WRAP)
}

fun generateSalt(): ByteArray {
    val random = SecureRandom()
    val salt = ByteArray(16)
    random.nextBytes(salt)
    return salt
}

// ==========================================
// THEME, GRACE & ONBOARDING PREFERENCES
// ==========================================
enum class AppTheme(val displayName: String, val subtitle: String) {
    DEFAULT("Original Light (Default)", "Clean white & royal blue clinical contrast"),
    AMBER_NAVY("Amber & Deep Navy", "High-contrast gold on dark slate navy"),
    BLACK_POMEGRANATE("Black & Pomegranate Red", "Deep black canvas with pomegranate red accents")
}

fun saveAppTheme(context: Context, theme: AppTheme) {
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    prefs.edit().putString("app_theme", theme.name).apply()
}

fun loadAppTheme(context: Context): AppTheme {
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    val saved = prefs.getString("app_theme", AppTheme.DEFAULT.name)
    return try {
        AppTheme.valueOf(saved ?: AppTheme.DEFAULT.name)
    } catch (_: Exception) {
        AppTheme.DEFAULT
    }
}

fun saveGraceSeconds(context: Context, seconds: Int) {
    context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
        .edit()
        .putInt("stealth_grace_seconds", seconds)
        .apply()
}

fun loadGraceSeconds(context: Context): Int {
    return context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
        .getInt("stealth_grace_seconds", 8)
}

fun markOnboardingDeckSeen(context: Context, seen: Boolean = true) {
    context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
        .edit()
        .putBoolean("seen_onboarding_deck", seen)
        .apply()
}

fun loadHiddenUserIncidentIds(context: Context, uid: String): Set<String> {
    if (uid.isBlank()) return emptySet()
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    return prefs.getStringSet("hidden_user_incident_ids_$uid", emptySet()) ?: emptySet()
}

fun hideUserIncidentLocally(context: Context, uid: String, incidentId: String) {
    if (uid.isBlank()) return
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    val updated = loadHiddenUserIncidentIds(context, uid).toMutableSet().apply {
        add(incidentId)
    }
    prefs.edit().putStringSet("hidden_user_incident_ids_$uid", updated).apply()
}

fun hideAllUserIncidentsLocally(context: Context, uid: String, incidentIds: List<String>) {
    if (uid.isBlank()) return
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    val updated = loadHiddenUserIncidentIds(context, uid).toMutableSet().apply {
        addAll(incidentIds)
    }
    prefs.edit().putStringSet("hidden_user_incident_ids_$uid", updated).apply()
}

fun loadHiddenAdminIncidentIds(context: Context, scopeKey: String): Set<String> {
    if (scopeKey.isBlank()) return emptySet()
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    return prefs.getStringSet("hidden_admin_incident_ids_$scopeKey", emptySet()) ?: emptySet()
}

fun hideAdminIncidentLocally(context: Context, scopeKey: String, incidentId: String) {
    if (scopeKey.isBlank()) return
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    val updated = loadHiddenAdminIncidentIds(context, scopeKey).toMutableSet().apply {
        add(incidentId)
    }
    prefs.edit().putStringSet("hidden_admin_incident_ids_$scopeKey", updated).apply()
}

private val DefaultLightColors = lightColorScheme(
    primary = Color(0xFF1565C0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4FF),
    onPrimaryContainer = Color(0xFF001B3E),
    secondary = Color(0xFF2E7D32),
    onSecondary = Color.White,
    background = Color(0xFFFFFFFF),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF1F5F9),
    onBackground = Color(0xFF1E293B),
    onSurface = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF334155)
)

private val AmberNavyColors = darkColorScheme(
    primary = Color(0xFFF4D348),
    onPrimary = Color(0xFF0B293D),
    primaryContainer = Color(0xFF184E70),
    onPrimaryContainer = Color(0xFFF4D348),
    secondary = Color(0xFFF4D348),
    onSecondary = Color(0xFF0B293D),
    background = Color(0xFF0F3B57),
    surface = Color(0xFF144666),
    surfaceVariant = Color(0xFF1B557A),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC),
    onSurfaceVariant = Color(0xFFE2E8F0)
)

private val BlackPomegranateColors = darkColorScheme(
    primary = Color(0xFFC0142C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4A0812),
    onPrimaryContainer = Color(0xFFFFD6DC),
    secondary = Color(0xFFE0243E),
    onSecondary = Color.White,
    background = Color(0xFF0A0A0A),
    surface = Color(0xFF141414),
    surfaceVariant = Color(0xFF1E1E1E),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC),
    onSurfaceVariant = Color(0xFFE2E8F0)
)

// ==========================================
// ROLES, GOOGLE SIGN-IN, USER PROFILE & REAL-TIME FIRESTORE CONTACTS
// ==========================================
enum class UserRole(val raw: String, val label: String) {
    USER("user", "Citizen"),
    ADMIN_15("admin_15", "Police (15)"),
    ADMIN_1122("admin_1122", "Rescue (1122)"),
    SUPER_ADMIN("super_admin", "Super Admin");

    fun isStaffOrAdmin(): Boolean =
        this == ADMIN_15 || this == ADMIN_1122 || this == SUPER_ADMIN

    companion object {
        fun fromRaw(value: String?): UserRole =
            entries.firstOrNull { it.raw.equals(value, ignoreCase = true) } ?: USER
    }
}

data class UserProfile(
    val uid: String = "",
    val email: String,
    val fullName: String,
    val phone: String,
    val dob: String,
    val role: UserRole = UserRole.USER
)

data class EmergencyContact(
    val id: String,
    val name: String,
    val phone: String
) {
    constructor(name: String, phone: String) : this(
        id = buildContactDocId(name, phone),
        name = name,
        phone = phone
    )
}

fun buildContactDocId(name: String, phone: String): String {
    val cleanPhone = phone.replace(Regex("[^A-Za-z0-9]"), "")
    val cleanName = name.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "_").take(16)
    return if (cleanPhone.isNotEmpty()) "${cleanPhone}_$cleanName" else "contact_${System.nanoTime()}"
}

private fun saveProfileToLocalCache(context: Context, profile: UserProfile) {
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    prefs.edit().apply {
        putString("user_uid", profile.uid.trim())
        putString("user_email", encryptSensitiveLocalValue(profile.email.trim()))
        putString("user_name", encryptSensitiveLocalValue(profile.fullName.trim()))
        putString("user_phone", encryptSensitiveLocalValue(profile.phone.trim()))
        putString("user_dob", encryptSensitiveLocalValue(profile.dob.trim()))
        putString("user_role", profile.role.raw)
        apply()
    }
}

private fun loadProfileFromLocalCache(context: Context): UserProfile? {
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    val rawEmail = prefs.getString("user_email", null) ?: return null
    val email = decryptSensitiveLocalValue(rawEmail).ifBlank { rawEmail }
    if (email.isBlank()) return null

    val uid = prefs.getString("user_uid", "") ?: ""
    val rawName = prefs.getString("user_name", "")
    val rawPhone = prefs.getString("user_phone", "")
    val rawDob = prefs.getString("user_dob", "")

    val fullName = decryptSensitiveLocalValue(rawName).ifBlank { rawName.orEmpty() }
    val phone = decryptSensitiveLocalValue(rawPhone).ifBlank { rawPhone.orEmpty() }
    val dob = decryptSensitiveLocalValue(rawDob).ifBlank { rawDob.orEmpty() }
    val role = UserRole.fromRaw(prefs.getString("user_role", UserRole.USER.raw))

    return UserProfile(
        uid = uid,
        email = email,
        fullName = fullName,
        phone = phone,
        dob = dob,
        role = role
    )
}

suspend fun signInWithGoogleCredential(context: Context): Result<Pair<UserProfile, Boolean>> {
    return try {
        val credentialManager = CredentialManager.create(context)
        val webClientId = context.getString(R.string.default_web_client_id)

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(false)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        val result = credentialManager.getCredential(
            request = request,
            context = context
        )

        val credential = result.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCred = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
            val authResult = FirebaseAuth.getInstance().signInWithCredential(firebaseCred).await()
            val firebaseUser = authResult.user ?: throw Exception("Firebase user missing")

            val doc = FirebaseFirestore.getInstance()
                .collection("users")
                .document(firebaseUser.uid)
                .get()
                .await()

            val savedPhone = doc.getString("phone").orEmpty()
            val savedDob = doc.getString("dob").orEmpty()

            if (doc.exists() && savedPhone.isNotBlank() && savedDob.isNotBlank()) {
                val existingProfile = UserProfile(
                    uid = firebaseUser.uid,
                    email = doc.getString("email") ?: firebaseUser.email ?: "",
                    fullName = doc.getString("fullName") ?: firebaseUser.displayName ?: "ResQLink User",
                    phone = savedPhone,
                    dob = savedDob,
                    role = UserRole.fromRaw(doc.getString("role"))
                )
                saveProfileToLocalCache(context, existingProfile)
                Result.success(existingProfile to false)
            } else {
                val draftProfile = UserProfile(
                    uid = firebaseUser.uid,
                    email = firebaseUser.email ?: "",
                    fullName = doc.getString("fullName") ?: firebaseUser.displayName ?: "",
                    phone = savedPhone,
                    dob = savedDob,
                    role = UserRole.fromRaw(doc.getString("role"))
                )
                Result.success(draftProfile to true)
            }
        } else {
            Result.failure(Exception("Unexpected credential type returned by Google Sign-In"))
        }
    } catch (e: Exception) {
        Result.failure(e)
    }
}

suspend fun completeGoogleUserProfile(
    context: Context,
    draft: UserProfile,
    fullName: String,
    phone: String,
    dob: String
): Result<UserProfile> {
    return try {
        val firebaseUser = FirebaseAuth.getInstance().currentUser
            ?: throw Exception("No active Google sign-in session found")

        val finalized = draft.copy(
            uid = firebaseUser.uid,
            email = firebaseUser.email ?: draft.email,
            fullName = fullName.trim(),
            phone = phone.trim(),
            dob = dob.trim(),
            role = UserRole.USER
        )

        val profileData = mapOf(
            "email" to finalized.email,
            "fullName" to finalized.fullName,
            "phone" to finalized.phone,
            "dob" to finalized.dob,
            "role" to finalized.role.raw,
            "createdAt" to System.currentTimeMillis()
        )

        FirebaseFirestore.getInstance()
            .collection("users")
            .document(finalized.uid)
            .set(profileData)
            .await()

        saveProfileToLocalCache(context, finalized)
        Result.success(finalized)
    } catch (e: Exception) {
        Result.failure(e)
    }
}

suspend fun loadUserProfile(context: Context): UserProfile? {
    val auth = FirebaseAuth.getInstance()
    val currentUser = auth.currentUser

    if (currentUser != null) {
        try {
            val doc = FirebaseFirestore.getInstance()
                .collection("users")
                .document(currentUser.uid)
                .get()
                .await()

            if (doc.exists()) {
                val cloudProfile = UserProfile(
                    uid = currentUser.uid,
                    email = doc.getString("email") ?: currentUser.email ?: "",
                    fullName = doc.getString("fullName") ?: currentUser.displayName ?: "",
                    phone = doc.getString("phone") ?: "",
                    dob = doc.getString("dob") ?: "",
                    role = UserRole.fromRaw(doc.getString("role"))
                )
                saveProfileToLocalCache(context, cloudProfile)
                return cloudProfile
            }
        } catch (_: Exception) {
            // Fall back to local cache if offline
        }
    }

    return loadProfileFromLocalCache(context)
}

fun saveContactsToStorage(context: Context, contacts: List<EmergencyContact>) {
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    val jsonArray = JSONArray()
    contacts.forEach { contact ->
        val cleanName = contact.name.trim()
        val cleanPhone = contact.phone.trim()
        if (cleanName.isNotBlank() && cleanPhone.isNotBlank()) {
            val jsonObject = JSONObject().apply {
                put("id", contact.id)
                put("name", cleanName)
                put("phone", cleanPhone)
            }
            jsonArray.put(jsonObject)
        }
    }
    val encryptedPayload = encryptSensitiveLocalValue(jsonArray.toString())
    prefs.edit().putString("saved_emergency_contacts", encryptedPayload).apply()
}

fun loadContactsFromStorage(context: Context): List<EmergencyContact> {
    val prefs = context.getSharedPreferences("resqlink_prefs", Context.MODE_PRIVATE)
    val stored = prefs.getString("saved_emergency_contacts", null) ?: return emptyList()
    val decrypted = decryptSensitiveLocalValue(stored).ifBlank { stored }
    if (decrypted.isBlank()) return emptyList()

    val list = mutableListOf<EmergencyContact>()
    try {
        val jsonArray = JSONArray(decrypted)
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.getJSONObject(i)
            val name = obj.optString("name").trim()
            val phone = obj.optString("phone").trim()
            if (name.isBlank() || phone.isBlank()) continue
            val id = obj.optString("id").ifBlank { buildContactDocId(name, phone) }
            list.add(EmergencyContact(id = id, name = name, phone = phone))
        }
    } catch (e: Exception) {
        e.printStackTrace()
    }
    return list
}

fun addContactRealtimeFirestore(
    contact: EmergencyContact,
    onSuccess: () -> Unit = {},
    onError: (String) -> Unit = {}
) {
    val uid = FirebaseAuth.getInstance().currentUser?.uid
    if (uid == null) {
        onError("Sign in to sync contacts with Firestore.")
        return
    }

    val payload = mapOf(
        "name" to contact.name,
        "phone" to contact.phone,
        "updatedAt" to System.currentTimeMillis()
    )

    FirebaseFirestore.getInstance()
        .collection("users")
        .document(uid)
        .collection("contacts")
        .document(contact.id)
        .set(payload)
        .addOnSuccessListener { onSuccess() }
        .addOnFailureListener { e -> onError(e.localizedMessage ?: "Firestore write failed") }
}

fun deleteContactRealtimeFirestore(
    contact: EmergencyContact,
    onSuccess: () -> Unit = {},
    onError: (String) -> Unit = {}
) {
    val uid = FirebaseAuth.getInstance().currentUser?.uid
    if (uid == null) {
        onError("Sign in to delete contacts from Firestore.")
        return
    }

    FirebaseFirestore.getInstance()
        .collection("users")
        .document(uid)
        .collection("contacts")
        .document(contact.id)
        .delete()
        .addOnSuccessListener { onSuccess() }
        .addOnFailureListener { e -> onError(e.localizedMessage ?: "Firestore delete failed") }
}

fun listenToContactsRealtime(
    context: Context,
    onContactsUpdated: (List<EmergencyContact>) -> Unit
): ListenerRegistration? {
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return null
    return FirebaseFirestore.getInstance()
        .collection("users")
        .document(uid)
        .collection("contacts")
        .addSnapshotListener { snapshot, error ->
            if (error != null || snapshot == null) return@addSnapshotListener
            val cloudList = snapshot.documents.mapNotNull { doc ->
                val name = doc.getString("name") ?: return@mapNotNull null
                val phone = doc.getString("phone") ?: return@mapNotNull null
                EmergencyContact(id = doc.id, name = name, phone = phone)
            }
            saveContactsToStorage(context, cloudList)
            onContactsUpdated(cloudList)
        }
}

// ==========================================
// INCIDENT LIFECYCLE, FIRESTORE & WHATSAPP ALERTS
// ==========================================
enum class IncidentStatus(val label: String, val stepIndex: Int) {
    REPORTED("1. Reported", 0),
    ACKNOWLEDGED("2. Acknowledged", 1),
    RESPONDING("3. Responding", 2),
    ON_SCENE("4. On Scene", 3),
    RESOLVED("5. Resolved", 4);

    companion object {
        fun fromRaw(value: String?): IncidentStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: REPORTED
    }
}

data class IncidentReport(
    val id: String,
    val category: String,
    val severity: String,
    val latitude: Double,
    val longitude: Double,
    val notes: String,
    val targetAgency: String = "BOTH",
    val status: IncidentStatus = IncidentStatus.REPORTED,
    val reporterName: String = "",
    val reporterPhone: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

fun publishIncidentToFirestore(
    report: IncidentReport,
    userProfile: UserProfile?
) {
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: "anonymous"
    val data = mapOf(
        "incidentId" to report.id,
        "uid" to uid,
        "reporterName" to (userProfile?.fullName ?: "ResQLink User"),
        "reporterPhone" to (userProfile?.phone ?: "Unknown"),
        "category" to report.category,
        "severity" to report.severity,
        "targetAgency" to report.targetAgency,
        "latitude" to report.latitude,
        "longitude" to report.longitude,
        "notes" to report.notes,
        "status" to report.status.name,
        "timestamp" to report.timestamp
    )
    FirebaseFirestore.getInstance()
        .collection("incidents")
        .document(report.id)
        .set(data)
}

fun updateIncidentStatusInFirestore(
    incidentId: String,
    nextStatus: IncidentStatus,
    onComplete: (Boolean, String) -> Unit = { _, _ -> }
) {
    FirebaseFirestore.getInstance()
        .collection("incidents")
        .document(incidentId)
        .update("status", nextStatus.name)
        .addOnSuccessListener { onComplete(true, "Updated to ${nextStatus.label}") }
        .addOnFailureListener { e -> onComplete(false, e.localizedMessage ?: "Failed to update status") }
}

fun dispatchIncidentToRelativesWhatsApp(
    context: Context,
    contacts: List<EmergencyContact>,
    senderName: String,
    report: IncidentReport
) {
    if (contacts.isEmpty()) return

    val mapsUrl = "https://maps.google.com/?q=${report.latitude},${report.longitude}"
    val message = """
        🚨 *RESQLINK EMERGENCY ALERT*
        From: $senderName
        Incident: ${report.category} (#${report.id})
        Severity: ${report.severity}
        Agency Routed: ${report.targetAgency}
        Live Location: $mapsUrl
    """.trimIndent()

    val encodedMessage = URLEncoder.encode(message, "UTF-8")

    contacts.forEachIndexed { index, contact ->
        val rawDigits = contact.phone.replace(Regex("[^0-9]"), "")
        val formattedPhone = when {
            rawDigits.startsWith("00") -> rawDigits.drop(2)
            rawDigits.startsWith("0") && rawDigits.length == 11 -> "92${rawDigits.drop(1)}"
            else -> rawDigits
        }

        val appUri = if (formattedPhone.length >= 7) {
            Uri.parse("whatsapp://send?phone=$formattedPhone&text=$encodedMessage")
        } else {
            Uri.parse("whatsapp://send?text=$encodedMessage")
        }

        val webUri = if (formattedPhone.length >= 7) {
            Uri.parse("https://wa.me/$formattedPhone?text=$encodedMessage")
        } else {
            Uri.parse("https://wa.me/?text=$encodedMessage")
        }

        val launchAction = {
            try {
                val appIntent = Intent(Intent.ACTION_VIEW, appUri).apply {
                    setPackage("com.whatsapp")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(appIntent)
            } catch (_: Exception) {
                try {
                    val businessIntent = Intent(Intent.ACTION_VIEW, appUri).apply {
                        setPackage("com.whatsapp.w4b")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(businessIntent)
                } catch (_: Exception) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, webUri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    } catch (_: Exception) {
                        if (index == 0) {
                            Toast.makeText(context, "No WhatsApp or browser available.", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }

        if (index == 0) {
            launchAction()
        } else {
            Handler(Looper.getMainLooper()).postDelayed(
                { launchAction() },
                index * 1800L
            )
        }
    }
}

// ==========================================
// GOOGLE MAPS NAVIGATION HELPER
// ==========================================
fun openGoogleMapsDirections(context: Context, latitude: Double, longitude: Double) {
    val gmmIntentUri = Uri.parse("google.navigation:q=$latitude,$longitude")
    val mapIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri).apply {
        setPackage("com.google.android.apps.maps")
    }

    try {
        context.startActivity(mapIntent)
    } catch (_: Exception) {
        val webUri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$latitude,$longitude")
        val webIntent = Intent(Intent.ACTION_VIEW, webUri)
        context.startActivity(webIntent)
    }
}

// ==========================================
// ACCESSIBILITY SERVICE UTILS
// ==========================================
fun isAccessibilityServiceEnabled(context: Context, serviceClass: Class<*>): Boolean {
    val expectedComponentName = "${context.packageName}/${serviceClass.canonicalName}"
    val enabledServices = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false

    val colonSplitter = TextUtils.SimpleStringSplitter(':')
    colonSplitter.setString(enabledServices)

    while (colonSplitter.hasNext()) {
        val componentName = colonSplitter.next()
        if (componentName.equals(expectedComponentName, ignoreCase = true)) {
            return true
        }
    }
    return false
}

fun openAccessibilitySettings(context: Context) {
    Toast.makeText(
        context,
        "Enable 'ResQLink' / 'StealthKeyService' under Downloaded Services.",
        Toast.LENGTH_LONG
    ).show()
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    context.startActivity(intent)
}

// ==========================================
// LOCAL NOTIFICATION HELPER
// ==========================================
fun showSystemNotification(context: Context, title: String, message: String) {
    val channelId = "emergency_sos_channel"
    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(
            channelId,
            "Emergency Response Updates",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Real-time dispatch and responder status updates"
            enableVibration(true)
        }
        notificationManager.createNotificationChannel(channel)
    }

    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra("EXTRA_NAVIGATE_TRACKER", true)
    }

    val pendingIntent = PendingIntent.getActivity(
        context, 0, intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    val notification = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.resqlink_logo1)
        .setContentTitle(title)
        .setContentText(message)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)
        .build()

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    ) {
        notificationManager.notify(2026, notification)
    }
}

// ==========================================
// MAIN ACTIVITY & ROOT APP COMPOSABLE
// ==========================================
class MainActivity : ComponentActivity() {

    internal val stealthIntentNonce = mutableIntStateOf(0)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        stealthIntentNonce.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            var currentTheme by remember { mutableStateOf(loadAppTheme(context)) }

            val colorScheme = when (currentTheme) {
                AppTheme.DEFAULT -> DefaultLightColors
                AppTheme.AMBER_NAVY -> AmberNavyColors
                AppTheme.BLACK_POMEGRANATE -> BlackPomegranateColors
            }

            MaterialTheme(colorScheme = colorScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ResQLinkApp(
                        currentTheme = currentTheme,
                        onThemeChange = { newTheme ->
                            currentTheme = newTheme
                            saveAppTheme(context, newTheme)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun ResQLinkApp(
    currentTheme: AppTheme,
    onThemeChange: (AppTheme) -> Unit
) {
    val context = LocalContext.current

    var currentUser by remember { mutableStateOf<UserProfile?>(null) }
    var draftGoogleProfile by remember { mutableStateOf<UserProfile?>(null) }
    var hasAuthenticatedThisProcess by remember { mutableStateOf(false) }
    var currentScreen by rememberSaveable { mutableStateOf("splash") }
    var activeIncident by remember { mutableStateOf<IncidentReport?>(null) }

    var pendingNewUserGuide by rememberSaveable { mutableStateOf(false) }
    var showInstructionDeck by rememberSaveable { mutableStateOf(false) }

    val emergencyContacts = remember {
        mutableStateListOf<EmergencyContact>().apply {
            addAll(loadContactsFromStorage(context))
        }
    }

    DisposableEffect(currentUser?.uid, hasAuthenticatedThisProcess) {
        val listener = if (hasAuthenticatedThisProcess && currentUser?.uid != null) {
            listenToContactsRealtime(context) { cloudContacts ->
                emergencyContacts.clear()
                emergencyContacts.addAll(cloudContacts)
            }
        } else {
            null
        }
        onDispose { listener?.remove() }
    }

    var userLat by remember { mutableDoubleStateOf(32.9328) }
    var userLng by remember { mutableDoubleStateOf(72.8630) }
    var isLocationFetched by remember { mutableStateOf(false) }
    var isStealthEnabled by remember {
        mutableStateOf(isAccessibilityServiceEnabled(context, StealthKeyService::class.java))
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isStealthEnabled = isAccessibilityServiceEnabled(context, StealthKeyService::class.java)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    var stealthGraceRemaining by remember { mutableIntStateOf(0) }
    var stealthTargetAgency by remember { mutableStateOf("15") }
    var stealthVoiceListen by remember { mutableStateOf(false) }

    val activity = context as? MainActivity
    val stealthNonce = activity?.stealthIntentNonce?.intValue ?: 0

    LaunchedEffect(activity, stealthNonce) {
        val intent = activity?.intent ?: return@LaunchedEffect
        val pending = intent.getBooleanExtra("EXTRA_STEALTH_PENDING", false)
        if (pending) {
            val agency = intent.getStringExtra("EXTRA_TARGET_AGENCY") ?: "15"
            val voiceListen = intent.getBooleanExtra("EXTRA_VOICE_LISTEN", agency == "15")
            val graceSeconds = intent.getIntExtra("EXTRA_GRACE_SECONDS", loadGraceSeconds(context))

            if (currentUser == null) {
                val restored = loadUserProfile(context)
                if (restored != null && FirebaseAuth.getInstance().currentUser != null) {
                    currentUser = restored
                    hasAuthenticatedThisProcess = true
                }
            }

            stealthTargetAgency = agency
            stealthVoiceListen = voiceListen
            stealthGraceRemaining = graceSeconds

            intent.removeExtra("EXTRA_STEALTH_PENDING")
            intent.removeExtra("EXTRA_TARGET_AGENCY")
            intent.removeExtra("EXTRA_VOICE_LISTEN")
            intent.removeExtra("EXTRA_GRACE_SECONDS")
        }
    }

    LaunchedEffect(currentScreen, currentUser?.role, pendingNewUserGuide, hasAuthenticatedThisProcess) {
        if (hasAuthenticatedThisProcess && currentScreen == "home" && currentUser?.role == UserRole.USER && pendingNewUserGuide) {
            delay(5.seconds)
            if (currentScreen == "home") {
                showInstructionDeck = true
            }
            pendingNewUserGuide = false
        }
    }

    val fusedLocationClient = remember { LocationServices.getFusedLocationProviderClient(context) }

    LaunchedEffect(activeIncident?.id, activeIncident?.status, activeIncident?.targetAgency) {
        val incident = activeIncident
        val shouldTrack = incident != null &&
                incident.status != IncidentStatus.RESOLVED &&
                (incident.targetAgency == "15" || incident.targetAgency == "BOTH")

        if (shouldTrack) {
            SnatchingTrackingService.start(context, incident.id)
        } else {
            SnatchingTrackingService.stop(context)
        }
    }

    var notifiedAcknowledgedId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(activeIncident?.id) {
        val incidentId = activeIncident?.id
        if (incidentId == null) {
            onDispose {}
        } else {
            val reg = FirebaseFirestore.getInstance()
                .collection("incidents")
                .document(incidentId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener

                    val remoteStatus = IncidentStatus.fromRaw(snapshot.getString("status"))
                    val current = activeIncident

                    if (current != null && current.id == incidentId) {
                        if (remoteStatus == IncidentStatus.ACKNOWLEDGED &&
                            notifiedAcknowledgedId != incidentId
                        ) {
                            notifiedAcknowledgedId = incidentId
                            showSystemNotification(
                                context = context,
                                title = "ResQLink: Alert Acknowledged",
                                message = "Authorities have acknowledged incident #${current.id} and are coordinating response."
                            )
                        }

                        if (current.status != remoteStatus) {
                            activeIncident = current.copy(status = remoteStatus)
                        }
                    }
                }
            onDispose { reg.remove() }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc: Location? ->
                    if (loc != null) {
                        userLat = loc.latitude
                        userLng = loc.longitude
                        isLocationFetched = true
                    }
                }
        }
    }

    LaunchedEffect(Unit) {
        val firebaseUser = FirebaseAuth.getInstance().currentUser
        if (firebaseUser != null) {
            val profile = loadUserProfile(context)
            if (profile != null) {
                currentUser = profile
                hasAuthenticatedThisProcess = true
            }
        }

        val requiredPermissions = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.RECORD_AUDIO
        )

        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            permissionLauncher.launch(requiredPermissions)
        } else {
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc: Location? ->
                    if (loc != null) {
                        userLat = loc.latitude
                        userLng = loc.longitude
                        isLocationFetched = true
                    }
                }
        }

        isStealthEnabled = isAccessibilityServiceEnabled(context, StealthKeyService::class.java)
    }

    LaunchedEffect(currentUser?.role, hasAuthenticatedThisProcess) {
        val role = currentUser?.role ?: return@LaunchedEffect
        if (!hasAuthenticatedThisProcess) return@LaunchedEffect
        if (currentScreen == "splash" || currentScreen == "google_auth") {
            currentScreen = if (role.isStaffOrAdmin()) "admin_dashboard" else "home"
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when (currentScreen) {
            "splash" -> SplashScreen(
                onConnectSecure = { currentScreen = "google_auth" },
                onLoginClick = { currentScreen = "google_auth" }
            )

            "google_auth" -> GoogleAuthScreen(
                onAuthSuccess = { profile, needsCompletion ->
                    if (needsCompletion) {
                        draftGoogleProfile = profile
                        currentScreen = "complete_profile"
                    } else {
                        currentUser = profile
                        hasAuthenticatedThisProcess = true
                        currentScreen = if (profile.role.isStaffOrAdmin()) {
                            "admin_dashboard"
                        } else {
                            "home"
                        }
                    }
                },
                onBackToSplash = { currentScreen = "splash" }
            )

            "complete_profile" -> {
                val draft = draftGoogleProfile
                if (draft != null) {
                    CompleteSafetyProfileScreen(
                        draftProfile = draft,
                        onProfileSaved = { savedProfile ->
                            draftGoogleProfile = null
                            currentUser = savedProfile
                            hasAuthenticatedThisProcess = true
                            markOnboardingDeckSeen(context, false)
                            pendingNewUserGuide = true
                            currentScreen = "home"
                        }
                    )
                } else {
                    LaunchedEffect(Unit) { currentScreen = "google_auth" }
                }
            }

            "admin_dashboard" -> AdminDashboardScreen(
                currentUser = currentUser,
                onNavigateToSettings = { currentScreen = "settings" },
                onLogout = {
                    hasAuthenticatedThisProcess = false
                    showInstructionDeck = false
                    pendingNewUserGuide = false
                    draftGoogleProfile = null
                    SnatchingTrackingService.stop(context)
                    FirebaseAuth.getInstance().signOut()
                    currentUser = null
                    currentScreen = "google_auth"
                }
            )

            "home" -> HomeScreen(
                userProfile = currentUser,
                activeIncident = activeIncident,
                isStealthEnabled = isStealthEnabled,
                onEnableStealth = {
                    val currentlyEnabled = isAccessibilityServiceEnabled(context, StealthKeyService::class.java)
                    isStealthEnabled = currentlyEnabled
                    if (!currentlyEnabled) {
                        openAccessibilitySettings(context)
                    } else {
                        Toast.makeText(context, "Pocket Key SOS is already active.", Toast.LENGTH_SHORT).show()
                    }
                },
                onTriggerSos = {
                    val sosReport = IncidentReport(
                        id = "SOS-${(1000..9999).random()}",
                        category = "Direct Victim SOS",
                        severity = "🔴 Critical",
                        latitude = userLat,
                        longitude = userLng,
                        notes = "3-Second Victim SOS Button Triggered",
                        targetAgency = "BOTH",
                        reporterName = currentUser?.fullName ?: "ResQLink User",
                        reporterPhone = currentUser?.phone ?: ""
                    )
                    activeIncident = sosReport
                    publishIncidentToFirestore(sosReport, currentUser)
                    if (emergencyContacts.isNotEmpty()) {
                        dispatchIncidentToRelativesWhatsApp(
                            context = context,
                            contacts = emergencyContacts.toList(),
                            senderName = currentUser?.fullName ?: "ResQLink User",
                            report = sosReport
                        )
                    } else {
                        Toast.makeText(
                            context,
                            "🚨 SOS published! Add important relatives in Contacts for WhatsApp alerts.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    currentScreen = "tracker"
                },
                onNavigateToReport = { currentScreen = "report_wizard" },
                onNavigateToMap = { currentScreen = "map" },
                onNavigateToTracker = { currentScreen = "tracker" },
                onNavigateToContacts = { currentScreen = "contacts" },
                onNavigateToSettings = { currentScreen = "settings" },
                onLogout = {
                    hasAuthenticatedThisProcess = false
                    showInstructionDeck = false
                    pendingNewUserGuide = false
                    draftGoogleProfile = null
                    SnatchingTrackingService.stop(context)
                    FirebaseAuth.getInstance().signOut()
                    currentUser = null
                    currentScreen = "google_auth"
                }
            )

            "settings" -> SettingsScreen(
                currentUser = currentUser,
                currentTheme = currentTheme,
                onThemeSelected = onThemeChange,
                onOpenInstructionDeck = {
                    if (currentUser?.role == UserRole.USER) {
                        showInstructionDeck = true
                        currentScreen = "home"
                    } else {
                        showInstructionDeck = false
                        currentScreen = "admin_dashboard"
                    }
                },
                onBack = {
                    currentScreen = if (currentUser?.role?.isStaffOrAdmin() == true) {
                        "admin_dashboard"
                    } else {
                        "home"
                    }
                }
            )

            "report_wizard" -> ReportWizardScreen(
                userLat = userLat,
                userLng = userLng,
                isLocationFetched = isLocationFetched,
                onBackToHome = { currentScreen = "home" },
                onSubmitReport = { newReport ->
                    val enriched = newReport.copy(
                        reporterName = currentUser?.fullName ?: "ResQLink User",
                        reporterPhone = currentUser?.phone ?: ""
                    )
                    activeIncident = enriched
                    publishIncidentToFirestore(enriched, currentUser)
                    if (emergencyContacts.isNotEmpty()) {
                        dispatchIncidentToRelativesWhatsApp(
                            context = context,
                            contacts = emergencyContacts.toList(),
                            senderName = currentUser?.fullName ?: "ResQLink User",
                            report = enriched
                        )
                    }
                    currentScreen = "tracker"
                }
            )

            "map" -> TacticalMapScreen(
                currentUser = currentUser,
                userLat = userLat,
                userLng = userLng,
                activeIncident = activeIncident,
                onBackToHome = { currentScreen = "home" }
            )

            "tracker" -> ActiveTrackerScreen(
                incident = activeIncident,
                onBackToHome = { currentScreen = "home" },
                onClearIncident = {
                    val closedIncident = activeIncident
                    val uid = currentUser?.uid?.ifBlank { FirebaseAuth.getInstance().currentUser?.uid ?: "" }
                        ?: FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

                    SnatchingTrackingService.stop(context)
                    activeIncident = null
                    currentScreen = "home"

                    if (closedIncident != null) {
                        if (uid.isNotBlank()) {
                            hideUserIncidentLocally(context, uid, closedIncident.id)
                        }
                        FirebaseFirestore.getInstance()
                            .collection("incidents")
                            .document(closedIncident.id)
                            .set(
                                mapOf(
                                    "status" to IncidentStatus.RESOLVED.name,
                                    "closedAt" to com.google.firebase.Timestamp.now()
                                ),
                                com.google.firebase.firestore.SetOptions.merge()
                            )
                            .addOnSuccessListener {
                                Toast.makeText(context, "Incident marked as Resolved.", Toast.LENGTH_SHORT).show()
                            }
                            .addOnFailureListener { e ->
                                Toast.makeText(
                                    context,
                                    "Firestore update failed: ${e.localizedMessage ?: "Permission denied"}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                    }
                }
            )

            "contacts" -> ContactsScreen(
                contacts = emergencyContacts,
                onBackToHome = { currentScreen = "home" }
            )
        }

        if (stealthGraceRemaining > 0) {
            StealthGraceCountdownDialog(
                initialSeconds = stealthGraceRemaining,
                targetAgency = stealthTargetAgency,
                enableVoiceKeywordCheck = stealthVoiceListen,
                onCancel = {
                    stealthGraceRemaining = 0
                    stealthVoiceListen = false
                    Toast.makeText(context, "Stealth SOS canceled.", Toast.LENGTH_SHORT).show()
                },
                onConfirmDispatch = { customCategory, isSnatchingVoice ->
                    val agency = stealthTargetAgency
                    stealthGraceRemaining = 0
                    stealthVoiceListen = false

                    val idPrefix = when {
                        isSnatchingVoice -> "SNATCH15"
                        agency == "1122" -> "RESCUE1122"
                        else -> "POLICE15"
                    }

                    val finalCategory = customCategory ?: if (agency == "1122") {
                        "Rescue Emergency Stealth SOS (1122)"
                    } else {
                        "Police Duress / Stealth SOS (15)"
                    }

                    val finalNotes = if (agency == "1122") {
                        "2x Quick Vol Down + 3s Hold -> 1122"
                    } else if (isSnatchingVoice) {
                        "3x Quick Vol Down + 3s Hold + Voice 'SNATCHING' -> 15"
                    } else {
                        "3x Quick Vol Down + 3s Hold -> 15"
                    }

                    val stealthReport = IncidentReport(
                        id = "$idPrefix-${(1000..9999).random()}",
                        category = finalCategory,
                        severity = "🔴 Critical",
                        latitude = userLat,
                        longitude = userLng,
                        notes = finalNotes,
                        targetAgency = agency,
                        reporterName = currentUser?.fullName ?: "ResQLink User",
                        reporterPhone = currentUser?.phone ?: ""
                    )
                    activeIncident = stealthReport
                    publishIncidentToFirestore(stealthReport, currentUser)
                    if (emergencyContacts.isNotEmpty()) {
                        dispatchIncidentToRelativesWhatsApp(
                            context = context,
                            contacts = emergencyContacts.toList(),
                            senderName = currentUser?.fullName ?: "ResQLink User",
                            report = stealthReport
                        )
                    }
                    currentScreen = if (currentUser?.role?.isStaffOrAdmin() == true) {
                        "admin_dashboard"
                    } else {
                        "tracker"
                    }
                    Toast.makeText(context, "🚨 $finalCategory DISPATCHED!", Toast.LENGTH_LONG).show()
                }
            )
        }

        if (showInstructionDeck && currentScreen == "home" && currentUser?.role == UserRole.USER) {
            SlidingInstructionDeckModal(
                onDismiss = {
                    showInstructionDeck = false
                    markOnboardingDeckSeen(context, true)
                }
            )
        }
    }
}

// ==========================================
// GOOGLE SIGN-IN & COMPLETE SAFETY PROFILE SCREENS
// ==========================================
@Composable
fun GoogleAuthScreen(
    onAuthSuccess: (profile: UserProfile, needsProfileCompletion: Boolean) -> Unit,
    onBackToSplash: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.padding(top = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(id = R.drawable.resqlink_logo1),
                contentDescription = "ResQLink Logo",
                modifier = Modifier.size(110.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Verified Gmail Sign-In",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Continue with an active Google account so your identity is verified by Google.",
                fontSize = 14.sp,
                textAlign = TextAlign.Justify,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = {
                    isLoading = true
                    scope.launch {
                        val result = signInWithGoogleCredential(context)
                        isLoading = false
                        if (result.isSuccess) {
                            val (profile, needsCompletion) = result.getOrThrow()
                            Toast.makeText(
                                context,
                                "Signed in as ${profile.email}",
                                Toast.LENGTH_SHORT
                            ).show()
                            onAuthSuccess(profile, needsCompletion)
                        } else {
                            Toast.makeText(
                                context,
                                "Google Sign-In failed: ${result.exceptionOrNull()?.localizedMessage ?: "Canceled"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                },
                enabled = !isLoading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                shape = RoundedCornerShape(28.dp)
            ) {
                Text(
                    text = if (isLoading) "VERIFYING WITH GOOGLE..." else "G   CONTINUE WITH GOOGLE",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            TextButton(onClick = onBackToSplash, enabled = !isLoading) {
                Text(
                    text = "← Back to Welcome",
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f),
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
fun CompleteSafetyProfileScreen(
    draftProfile: UserProfile,
    onProfileSaved: (UserProfile) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fullName by remember { mutableStateOf(draftProfile.fullName) }
    var phone by remember { mutableStateOf(draftProfile.phone) }
    var dob by remember { mutableStateOf(draftProfile.dob) }
    var isSaving by remember { mutableStateOf(false) }

    val openNativeDatePicker = {
        val calendar = Calendar.getInstance()
        val dialog = android.app.DatePickerDialog(
            context,
            { _, selectedYear, selectedMonth, selectedDay ->
                val formattedDay = String.format(Locale.US, "%02d", selectedDay)
                val formattedMonth = String.format(Locale.US, "%02d", selectedMonth + 1)
                dob = "$formattedDay/$formattedMonth/$selectedYear"
            },
            calendar.get(Calendar.YEAR) - 20,
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )
        dialog.datePicker.maxDate = System.currentTimeMillis()
        dialog.show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Column {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Complete Safety Profile",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Verified Gmail: ${draftProfile.email}",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF2E7D32)
            )
            Text(
                text = "Provide your phone number and date of birth for emergency responders.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
            )

            Spacer(modifier = Modifier.height(24.dp))

            OutlinedTextField(
                value = fullName,
                onValueChange = { fullName = it },
                label = { Text("Full Name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !isSaving
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("Phone Number (e.g., +923001234567)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = !isSaving
            )

            Spacer(modifier = Modifier.height(14.dp))

            Box(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = dob,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Date of Birth (DOB)") },
                    placeholder = { Text("Tap to open calendar") },
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        TextButton(onClick = openNativeDatePicker) {
                            Text("Calendar 📅", fontSize = 12.sp)
                        }
                    }
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clickable(enabled = !isSaving) { openNativeDatePicker() }
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = {
                if (fullName.isBlank() || phone.isBlank() || dob.isBlank()) {
                    Toast.makeText(context, "Please enter your name, phone number, and DOB", Toast.LENGTH_SHORT).show()
                    return@Button
                }
                isSaving = true
                scope.launch {
                    val result = completeGoogleUserProfile(context, draftProfile, fullName, phone, dob)
                    isSaving = false
                    if (result.isSuccess) {
                        val saved = result.getOrThrow()
                        Toast.makeText(context, "Profile saved for ${saved.fullName}!", Toast.LENGTH_SHORT).show()
                        onProfileSaved(saved)
                    } else {
                        Toast.makeText(
                            context,
                            "Failed to save profile: ${result.exceptionOrNull()?.localizedMessage ?: "Unknown error"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
            enabled = !isSaving,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            shape = RoundedCornerShape(28.dp)
        ) {
            Text(
                text = if (isSaving) "SAVING PROFILE..." else "COMPLETE SETUP",
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// ==========================================
// ADMIN / RESPONDER COMMAND DASHBOARD (15 vs 1122 FILTERED)
// ==========================================
@Composable
fun AdminDashboardScreen(
    currentUser: UserProfile?,
    onNavigateToSettings: () -> Unit,
    onLogout: () -> Unit
) {
    val context = LocalContext.current
    val role = currentUser?.role ?: UserRole.USER
    val adminScopeKey = "${currentUser?.uid ?: "anon"}_${role.raw}"

    var hiddenIds by remember(adminScopeKey) {
        mutableStateOf(loadHiddenAdminIncidentIds(context, adminScopeKey))
    }
    val incidents = remember { mutableStateListOf<IncidentReport>() }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(role, hiddenIds) {
        val registration = FirebaseFirestore.getInstance()
            .collection("incidents")
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                isLoading = false
                if (error != null) {
                    errorMessage = error.localizedMessage ?: "Failed to load incidents"
                    return@addSnapshotListener
                }
                errorMessage = null
                val list = snapshot?.documents?.mapNotNull { doc ->
                    val id = doc.getString("incidentId") ?: doc.id
                    val category = doc.getString("category") ?: "Emergency Alert"
                    val severity = doc.getString("severity") ?: "🔴 Critical"
                    val targetAgency = doc.getString("targetAgency") ?: "BOTH"
                    val lat = doc.getDouble("latitude") ?: 0.0
                    val lng = doc.getDouble("longitude") ?: 0.0
                    val notes = doc.getString("notes") ?: ""
                    val status = IncidentStatus.fromRaw(doc.getString("status"))
                    val reporterName = doc.getString("reporterName") ?: "Citizen"
                    val reporterPhone = doc.getString("reporterPhone") ?: ""
                    val ts = doc.getLong("timestamp") ?: 0L

                    val matchesRole = when (role) {
                        UserRole.SUPER_ADMIN -> true
                        UserRole.ADMIN_15 -> targetAgency == "15" || targetAgency == "BOTH"
                        UserRole.ADMIN_1122 -> targetAgency == "1122" || targetAgency == "BOTH"
                        UserRole.USER -> false
                    }
                    if (!matchesRole || id in hiddenIds) return@mapNotNull null

                    IncidentReport(
                        id = id,
                        category = category,
                        severity = severity,
                        latitude = lat,
                        longitude = lng,
                        notes = notes,
                        targetAgency = targetAgency,
                        status = status,
                        reporterName = reporterName,
                        reporterPhone = reporterPhone,
                        timestamp = ts
                    )
                }.orEmpty()
                incidents.clear()
                incidents.addAll(list)
            }
        onDispose { registration.remove() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when (role) {
                        UserRole.ADMIN_15 -> "Police Dispatch (15)"
                        UserRole.ADMIN_1122 -> "Rescue Dispatch (1122)"
                        else -> "Command Dispatch (15 / 1122)"
                    },
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "${currentUser?.fullName ?: "Responder"} • ${role.label}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onNavigateToSettings,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Settings", fontSize = 12.sp)
                }
                TextButton(onClick = onLogout) {
                    Text("Log out", color = Color(0xFFFF5252), fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Assigned Incidents (${role.label})",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                )
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = "${incidents.size} active",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when {
            isLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            errorMessage != null -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE))
                ) {
                    Text(
                        text = errorMessage ?: "",
                        color = Color(0xFFC62828),
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            incidents.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No incidents assigned to ${role.label} yet.",
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(incidents, key = { it.id }) { inc ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${inc.category} (#${inc.id})",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Agency: ${inc.targetAgency}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Citizen: ${inc.reporterName}${if (inc.reporterPhone.isNotBlank()) " • ${inc.reporterPhone}" else ""}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                                )
                                Text(
                                    text = "GPS: ${String.format(Locale.US, "%.4f", inc.latitude)}, ${String.format(Locale.US, "%.4f", inc.longitude)}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                                )
                                if (inc.notes.isNotBlank()) {
                                    Text(
                                        text = "Notes: ${inc.notes}",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Status: ${inc.status.label}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )

                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { openGoogleMapsDirections(context, inc.latitude, inc.longitude) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text("Route 🧭", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                    }

                                    if (inc.status.stepIndex < IncidentStatus.entries.lastIndex) {
                                        val next = IncidentStatus.entries[inc.status.stepIndex + 1]
                                        val actionLabel = when (next) {
                                            IncidentStatus.ACKNOWLEDGED -> "ACKNOWLEDGE"
                                            IncidentStatus.RESPONDING -> "RESPONDING"
                                            IncidentStatus.ON_SCENE -> "ON SCENE"
                                            IncidentStatus.RESOLVED -> "RESOLVE"
                                            else -> "ADVANCE"
                                        }
                                        Button(
                                            onClick = {
                                                updateIncidentStatusInFirestore(inc.id, next) { _, msg ->
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = actionLabel,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            hideAdminIncidentLocally(context, adminScopeKey, inc.id)
                                            hiddenIds = loadHiddenAdminIncidentIds(context, adminScopeKey)
                                            Toast.makeText(context, "Removed from your list.", Toast.LENGTH_SHORT).show()
                                        },
                                        border = BorderStroke(1.dp, Color(0xFFFF5252)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text(
                                            text = "Delete",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            color = Color(0xFFFF5252)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==========================================
// FANNED PLAYING-CARD DECK ONBOARDING
// ==========================================
data class OnboardingGuideCard(
    val cardIndexLabel: String,
    val suitSymbol: String,
    val title: String,
    val subtitle: String,
    val bullets: List<String>,
    val accentColor: Color
)

@Composable
fun SlidingInstructionDeckModal(
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val cards = remember {
        listOf(
            OnboardingGuideCard(
                cardIndexLabel = "01",
                suitSymbol = "🚨",
                title = "3-Second SOS Button",
                subtitle = "Direct Victim Mode Alert",
                bullets = listOf(
                    "Press and hold the large red SOS button on the Home screen for a full 3 seconds in an emergency.",
                    "Publishes your alert to dispatch and sends incident details to saved relatives on WhatsApp.",
                    "Releasing before 3 seconds cancels cleanly to prevent false alarms."
                ),
                accentColor = Color(0xFFD32F2F)
            ),
            OnboardingGuideCard(
                cardIndexLabel = "02",
                suitSymbol = "🔑",
                title = "Dual Volume Down Stealth",
                subtitle = "1122 Rescue vs. 15 Police",
                bullets = listOf(
                    "2 quick Vol Down taps + 3s hold targets Rescue (1122).",
                    "3 quick Vol Down taps + 3s hold targets Police (15) and listens for 'SNATCHING' during the grace timer.",
                    "Customize the 5s, 8s, or 15s grace timer anytime inside Settings."
                ),
                accentColor = Color(0xFFE65100)
            ),
            OnboardingGuideCard(
                cardIndexLabel = "03",
                suitSymbol = "🧭",
                title = "Witness Reports & Live GPS",
                subtitle = "Agency Routing & Tracking",
                bullets = listOf(
                    "Use Report Incident (4-Step Wizard) to route Crime Scene to Police (15) or hazards to Rescue (1122).",
                    "Active Police (15) incidents stream background GPS updates to dispatch even when locked.",
                    "Receive an alert notification as soon as authorities acknowledge your report."
                ),
                accentColor = Color(0xFF1565C0)
            ),
            OnboardingGuideCard(
                cardIndexLabel = "04",
                suitSymbol = "📞",
                title = "Helplines & Important Relatives",
                subtitle = "15, 1122 & Trusted Contacts Only",
                bullets = listOf(
                    "Add ONLY important, trusted relative contacts who should receive automatic WhatsApp incident alerts.",
                    "Avoid adding casual contacts so emergency GPS links stay focused on family or key guardians.",
                    "Police (15) and Rescue (1122) receive incidents routed to their respective channels."
                ),
                accentColor = Color(0xFF2E7D32)
            )
        )
    }

    var currentIndex by remember { mutableIntStateOf(0) }
    val swipeOffsetX = remember { Animatable(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.78f))
            .pointerInput(Unit) {
                detectTapGestures { }
            }
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    cards.indices.forEach { index ->
                        val active = index == currentIndex
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(if (active) 24.dp else 8.dp)
                                .background(
                                    color = if (active) Color.White else Color.White.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(50)
                                )
                        )
                    }
                }

                TextButton(onClick = onDismiss) {
                    Text(
                        text = "Skip",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(445.dp),
                contentAlignment = Alignment.Center
            ) {
                for (index in cards.lastIndex downTo currentIndex) {
                    val depth = index - currentIndex
                    val isTopCard = depth == 0
                    val card = cards[index]

                    val fanAngle = when (depth) {
                        0 -> 5f
                        1 -> -4f
                        2 -> -12f
                        else -> -19f
                    }
                    val fanOffsetX = when (depth) {
                        0 -> 14.dp
                        1 -> 0.dp
                        2 -> (-14).dp
                        else -> (-26).dp
                    }
                    val fanOffsetY = when (depth) {
                        0 -> 8.dp
                        1 -> 0.dp
                        2 -> (-6).dp
                        else -> (-10).dp
                    }

                    val activeDragX = if (isTopCard) swipeOffsetX.value else 0f
                    val dynamicRotation = fanAngle + (activeDragX / 22f)

                    Card(
                        modifier = Modifier
                            .width(285.dp)
                            .height(405.dp)
                            .offset(
                                x = fanOffsetX + (activeDragX * 0.42f).dp,
                                y = fanOffsetY
                            )
                            .graphicsLayer {
                                transformOrigin = TransformOrigin(0.25f, 0.92f)
                                rotationZ = dynamicRotation
                                scaleX = (1f - depth * 0.02f).coerceAtLeast(0.92f)
                                scaleY = (1f - depth * 0.02f).coerceAtLeast(0.92f)
                            }
                            .then(
                                if (isTopCard) {
                                    Modifier.pointerInput(currentIndex) {
                                        detectHorizontalDragGestures(
                                            onHorizontalDrag = { change, dragAmount ->
                                                change.consume()
                                                scope.launch {
                                                    swipeOffsetX.snapTo(swipeOffsetX.value + dragAmount)
                                                }
                                            },
                                            onDragEnd = {
                                                val threshold = 110f
                                                val dragged = swipeOffsetX.value
                                                scope.launch {
                                                    if (abs(dragged) > threshold) {
                                                        val targetFlyOut = if (dragged < 0) -900f else 900f
                                                        swipeOffsetX.animateTo(
                                                            targetValue = targetFlyOut,
                                                            animationSpec = tween(durationMillis = 220)
                                                        )
                                                        swipeOffsetX.snapTo(0f)
                                                        if (currentIndex < cards.lastIndex) {
                                                            currentIndex++
                                                        } else {
                                                            onDismiss()
                                                        }
                                                    } else {
                                                        swipeOffsetX.animateTo(
                                                            targetValue = 0f,
                                                            animationSpec = tween(durationMillis = 200)
                                                        )
                                                    }
                                                }
                                            },
                                            onDragCancel = {
                                                scope.launch {
                                                    swipeOffsetX.animateTo(0f, tween(200))
                                                }
                                            }
                                        )
                                    }
                                } else {
                                    Modifier
                                }
                            ),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFFFDFDFD)
                        ),
                        elevation = CardDefaults.cardElevation(
                            defaultElevation = if (isTopCard) 14.dp else (8 - depth * 2).coerceAtLeast(2).dp
                        ),
                        border = BorderStroke(1.2.dp, Color(0xFFD6DCE5))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = card.cardIndexLabel,
                                        color = card.accentColor,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 18.sp
                                    )
                                    Text(
                                        text = card.suitSymbol,
                                        fontSize = 16.sp
                                    )
                                }

                                Surface(
                                    color = card.accentColor.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(
                                        text = "${index + 1}",
                                        color = card.accentColor,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Column(modifier = Modifier.padding(horizontal = 6.dp)) {
                                Text(
                                    text = card.title,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF111827)
                                )
                                Text(
                                    text = card.subtitle,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = card.accentColor
                                )

                                Spacer(modifier = Modifier.height(10.dp))

                                card.bullets.forEach { point ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 3.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "•",
                                            color = card.accentColor,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 15.sp,
                                            modifier = Modifier.padding(end = 6.dp)
                                        )
                                        Text(
                                            text = point,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            color = Color(0xFF1F2937),
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Text(
                                    text = if (currentIndex < cards.lastIndex) "← Swipe card →" else "Swipe to finish →",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFF6B7280)
                                )

                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.graphicsLayer { rotationZ = 180f }
                                ) {
                                    Text(
                                        text = card.cardIndexLabel,
                                        color = card.accentColor,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 18.sp
                                    )
                                    Text(
                                        text = card.suitSymbol,
                                        fontSize = 16.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (currentIndex < cards.lastIndex)
                    "Swipe the top card left or right to flip through the deck"
                else
                    "Swipe the last card to start using ResQLink",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

// ==========================================
// ANIMATED TRANSPARENT LOGO SPLASH SCREEN
// ==========================================
@Composable
fun SplashScreen(
    onConnectSecure: () -> Unit,
    onLoginClick: () -> Unit
) {
    val logoScale = remember { Animatable(0.5f) }
    val logoAlpha = remember { Animatable(0f) }
    var showButtons by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        logoScale.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 1000, easing = FastOutSlowInEasing)
        )
        logoAlpha.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 800)
        )
        delay(1800)
        showButtons = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(280.dp)
                .alpha(0.12f)
                .background(
                    brush = androidx.compose.ui.graphics.Brush.radialGradient(
                        colors = listOf(MaterialTheme.colorScheme.primary, Color.Transparent)
                    ),
                    shape = CircleShape
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(bottom = 40.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.resqlink_logo1),
                contentDescription = "ResQLink Logo",
                modifier = Modifier
                    .size(220.dp)
                    .scale(logoScale.value)
                    .alpha(logoAlpha.value)
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedVisibility(
                visible = showButtons,
                enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(animationSpec = tween(600))
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Button(
                        onClick = onConnectSecure,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(28.dp),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp)
                    ) {
                        Text(
                            text = "CONNECT WITH GOOGLE",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    TextButton(onClick = onLoginClick) {
                        Text(
                            text = "Already have an account? Sign in with Google",
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}

// ==========================================
// SETTINGS, THEME & GRACE TIMER
// ==========================================
@Composable
fun SettingsScreen(
    currentUser: UserProfile?,
    currentTheme: AppTheme,
    onThemeSelected: (AppTheme) -> Unit,
    onOpenInstructionDeck: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isCitizenUser = currentUser?.role == UserRole.USER
    var graceSeconds by remember { mutableIntStateOf(loadGraceSeconds(context)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = "Settings",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = if (isCitizenUser) {
                    "Customize visual theme, safety trigger safeguards, and guide cards"
                } else {
                    "Customize visual theme"
                },
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
            )

            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "App Color Theme",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(12.dp))

            val themeOptions = listOf(
                Triple(AppTheme.DEFAULT, Color.White, Color(0xFF1565C0)),
                Triple(AppTheme.AMBER_NAVY, Color(0xFFF4D348), Color(0xFF0F3B57)),
                Triple(AppTheme.BLACK_POMEGRANATE, Color(0xFF0A0A0A), Color(0xFFC0142C))
            )

            themeOptions.forEach { (theme, leftColor, rightColor) ->
                val isSelected = currentTheme == theme
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .clickable { onThemeSelected(theme) },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
                ) {
                    Row(
                        modifier = Modifier
                            .padding(16.dp)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, Color.Gray.copy(alpha = 0.4f))
                            ) {
                                Row(modifier = Modifier.size(width = 52.dp, height = 36.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .background(leftColor)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .background(rightColor)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(16.dp))

                            Column {
                                Text(
                                    text = theme.displayName,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = theme.subtitle,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                            }
                        }

                        if (isSelected) {
                            Text(
                                text = "✓",
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 20.sp
                            )
                        }
                    }
                }
            }

            if (isCitizenUser) {
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "Stealth SOS Grace Countdown",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Buffer window after 3s hold to cancel or confirm 'SNATCHING' on 15",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
                )
                Spacer(modifier = Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(5, 8, 15).forEach { option ->
                        FilterChip(
                            selected = graceSeconds == option,
                            onClick = {
                                graceSeconds = option
                                saveGraceSeconds(context, option)
                            },
                            label = { Text("${option}s") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                OutlinedButton(
                    onClick = onOpenInstructionDeck,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(28.dp)
                ) {
                    Text(
                        text = "🃏 View Guide Card Deck",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = onBack,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            shape = RoundedCornerShape(28.dp)
        ) {
            Text("Done", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}
// ==========================================
// HOME DASHBOARD (SCROLLABLE FOR PORTRAIT & LANDSCAPE)
// ==========================================
// ==========================================
// HOME DASHBOARD (SCROLLABLE FOR PORTRAIT & LANDSCAPE)
// ==========================================
@Composable
fun HomeScreen(
    userProfile: UserProfile?,
    activeIncident: IncidentReport?,
    isStealthEnabled: Boolean,
    onEnableStealth: () -> Unit,
    onTriggerSos: () -> Unit,
    onNavigateToReport: () -> Unit,
    onNavigateToMap: () -> Unit,
    onNavigateToTracker: () -> Unit,
    onNavigateToContacts: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onLogout: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        ) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "ResQLink",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (userProfile != null) "Protected: ${userProfile.fullName}" else "Emergency Response System",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f)
                )
            }

            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                IconButton(onClick = { menuExpanded = true }) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        repeat(3) {
                            Box(
                                modifier = Modifier
                                    .width(22.dp)
                                    .height(2.5.dp)
                                    .background(
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(2.dp)
                                    )
                            )
                        }
                    }
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "⚙️ Theme & Grace Timer",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onNavigateToSettings()
                        }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "🚪 Log out",
                                color = Color(0xFFFF5252),
                                fontWeight = FontWeight.Medium
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onLogout()
                        }
                    )
                }
            }
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onEnableStealth() },
            colors = CardDefaults.cardColors(
                containerColor = if (isStealthEnabled) Color(0xFFE8F5E9) else Color(0xFFFFEBEE)
            )
        ) {
            Row(
                modifier = Modifier
                    .padding(12.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isStealthEnabled) "🔑 Pocket Key SOS Active (1122 / 15)" else "⚠️ Stealth Key SOS Inactive",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = if (isStealthEnabled) Color(0xFF2E7D32) else Color(0xFFC62828)
                    )
                    Text(
                        text = if (isStealthEnabled) "2x tap+3s hold = 1122 • 3x tap+3s hold = 15" else "Tap here to enable volume key trigger in Accessibility",
                        fontSize = 11.sp,
                        color = Color.DarkGray
                    )
                }
                if (isStealthEnabled) {
                    Text("ENABLED ✓", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFF2E7D32))
                } else {
                    Text("ENABLE ➔", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFFC62828))
                }
            }
        }

        if (activeIncident != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToTracker() },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Row(
                    modifier = Modifier
                        .padding(16.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "🚨 Active Incident #${activeIncident.id}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Status: ${activeIncident.status.label}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                    Text(
                        text = "View ➔",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            var isHoldingSos by remember { mutableStateOf(false) }
            val holdProgress = remember { Animatable(0f) }

            val buttonScale by animateFloatAsState(
                targetValue = if (isHoldingSos) 0.91f else 1f,
                animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing),
                label = "victimSosScale"
            )

            val buttonElevation by animateDpAsState(
                targetValue = if (isHoldingSos) 2.dp else 18.dp,
                animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing),
                label = "victimSosElevation"
            )

            val outerBezelColor by animateColorAsState(
                targetValue = if (isHoldingSos) Color(0xFFFF8A80).copy(alpha = 0.45f) else Color(0xFFD32F2F).copy(alpha = 0.22f),
                animationSpec = tween(durationMillis = 130),
                label = "victimSosBezel"
            )

            val buttonFaceColor by animateColorAsState(
                targetValue = if (isHoldingSos) Color(0xFF8E0000) else Color(0xFFD32F2F),
                animationSpec = tween(durationMillis = 120),
                label = "victimSosFace"
            )

            Text(
                text = "VICTIM MODE",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFF5252)
            )
            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .size(214.dp)
                    .background(color = outerBezelColor, shape = CircleShape)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = buttonScale
                            scaleY = buttonScale
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onPress = {
                                    val holdTargetMs = 3000L
                                    var hasTriggered = false
                                    isHoldingSos = true

                                    val timerJob = coroutineScope.launch {
                                        holdProgress.snapTo(0f)
                                        holdProgress.animateTo(
                                            targetValue = 1f,
                                            animationSpec = tween(
                                                durationMillis = holdTargetMs.toInt(),
                                                easing = LinearEasing
                                            )
                                        )
                                        if (!hasTriggered) {
                                            hasTriggered = true
                                            isHoldingSos = false
                                            onTriggerSos()
                                            holdProgress.snapTo(0f)
                                        }
                                    }

                                    tryAwaitRelease()

                                    if (!hasTriggered) {
                                        timerJob.cancel()
                                        isHoldingSos = false
                                        coroutineScope.launch {
                                            holdProgress.animateTo(
                                                targetValue = 0f,
                                                animationSpec = tween(durationMillis = 160)
                                            )
                                        }
                                    }
                                }
                            )
                        },
                    shape = CircleShape,
                    color = buttonFaceColor,
                    shadowElevation = buttonElevation,
                    border = BorderStroke(
                        width = if (isHoldingSos) 2.dp else 4.dp,
                        color = if (isHoldingSos) Color(0xFFFFCDD2) else Color(0xFFFF5252).copy(alpha = 0.75f)
                    )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = if (isHoldingSos) "🔒" else "🚨",
                                fontSize = if (isHoldingSos) 36.sp else 40.sp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (isHoldingSos) {
                                    val secsLeft = ((3000L - (holdProgress.value * 3000L).toLong())
                                        .coerceAtLeast(0L) + 999L) / 1000L
                                    "HOLDING...\n${secsLeft.coerceAtLeast(1L)}s LEFT"
                                } else {
                                    "HOLD 3s\nFOR SOS"
                                },
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "BYSTANDER WITNESS",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )
            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = onNavigateToReport,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Report Incident (4-Step Wizard)", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = onNavigateToMap,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            ) {
                Text("View Tactical Incident Map", fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { onNavigateToContacts() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            ) {
                Text("Manage Emergency Contacts 👥", fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

// ==========================================
// 4-STEP WIZARD WITH LIVE GPS & AGENCY ROUTING
// ==========================================
@Composable
fun ReportWizardScreen(
    userLat: Double,
    userLng: Double,
    isLocationFetched: Boolean,
    onBackToHome: () -> Unit,
    onSubmitReport: (IncidentReport) -> Unit
) {
    var step by rememberSaveable { mutableIntStateOf(1) }
    var selectedCategory by rememberSaveable { mutableStateOf("Vehicle Collision") }
    var selectedSeverity by rememberSaveable { mutableStateOf("🔴 Critical") }
    var notesText by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Step $step of 4", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                TextButton(onClick = onBackToHome) { Text("Cancel") }
            }
            LinearProgressIndicator(
                progress = { step / 4f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                color = MaterialTheme.colorScheme.primary
            )
        }

        Box(modifier = Modifier.fillMaxWidth()) {
            when (step) {
                1 -> CategorySelectionStep(selectedCategory) { selectedCategory = it }
                2 -> SeveritySelectionStep(selectedSeverity) { selectedSeverity = it }
                3 -> LocationConfirmationStep(userLat, userLng, isLocationFetched)
                4 -> ReviewSubmitStep(selectedCategory, selectedSeverity, userLat, userLng, notesText) { notesText = it }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (step > 1) {
                OutlinedButton(
                    onClick = { step-- },
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    Text("← Back")
                }
                Spacer(modifier = Modifier.width(12.dp))
            }

            Button(
                onClick = {
                    if (step < 4) {
                        step++
                    } else {
                        val targetAgency = if (selectedCategory == "Crime Scene") "15" else "1122"
                        val report = IncidentReport(
                            id = "${(1000..9999).random()}",
                            category = selectedCategory,
                            severity = selectedSeverity,
                            latitude = userLat,
                            longitude = userLng,
                            notes = notesText,
                            targetAgency = targetAgency
                        )
                        onSubmitReport(report)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text(if (step == 4) "🚨 SUBMIT REPORT" else "Next ➔", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun CategorySelectionStep(selectedCategory: String, onSelect: (String) -> Unit) {
    val categories = listOf(
        "Vehicle Collision" to "🚗", "Building Fire" to "🔥",
        "Flash Flood" to "🌊", "Medical Crisis" to "🏥",
        "Crime Scene" to "🚨", "Other Hazard" to "⚠️"
    )

    Column {
        Text("What type of emergency is it?", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(16.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxWidth()
                .height(330.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(categories) { (title, emoji) ->
                val isSelected = title == selectedCategory
                Card(
                    modifier = Modifier
                        .height(100.dp)
                        .clickable { onSelect(title) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    ),
                    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(emoji, fontSize = 28.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(title, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun SeveritySelectionStep(selectedSeverity: String, onSelect: (String) -> Unit) {
    val severities = listOf(
        "🔴 Critical" to "Immediate threat to life / multiple victims",
        "🟠 High" to "Serious emergency requiring fast response",
        "🟡 Medium" to "Standard hazard needing attention",
        "🟢 Low" to "Minor non-life threatening incident"
    )

    Column {
        Text("How severe is the incident?", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(16.dp))

        severities.forEach { (title, desc) ->
            val isSelected = title == selectedSeverity
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clickable { onSelect(title) },
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                ),
                border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        text = desc,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }
            }
        }
    }
}

@Composable
fun LocationConfirmationStep(lat: Double, lng: Double, isFetched: Boolean) {
    Column {
        Text("Confirm Live GPS Location", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(16.dp))

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("📍", fontSize = 48.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (isFetched) "GPS Signal Secured" else "Acquiring GPS Fix...",
                        fontWeight = FontWeight.Bold,
                        color = if (isFetched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Latitude: ${String.format(Locale.US, "%.4f° N", lat)}", fontSize = 14.sp)
                    Text("Longitude: ${String.format(Locale.US, "%.4f° E", lng)}", fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
fun ReviewSubmitStep(
    category: String,
    severity: String,
    lat: Double,
    lng: Double,
    notes: String,
    onNotesChange: (String) -> Unit
) {
    val agencyLabel = if (category == "Crime Scene") "Police (15)" else "Rescue (1122)"

    Column {
        Text("Review & Submit Report", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(16.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Category: $category", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text("Severity: $severity", fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text("Target Agency: $agencyLabel", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "GPS: ${String.format(Locale.US, "%.4f", lat)}° N, ${String.format(Locale.US, "%.4f", lng)}° E",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = notes,
            onValueChange = onNotesChange,
            label = { Text("Additional Scene Notes (Optional)") },
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            shape = RoundedCornerShape(8.dp)
        )
    }
}

// ==========================================
// USER INCIDENT LOG & TACTICAL MAP
// ==========================================
@Composable
fun TacticalMapScreen(
    currentUser: UserProfile?,
    userLat: Double,
    userLng: Double,
    activeIncident: IncidentReport?,
    onBackToHome: () -> Unit
) {
    val context = LocalContext.current
    val uid = currentUser?.uid?.ifBlank { FirebaseAuth.getInstance().currentUser?.uid ?: "" }
        ?: FirebaseAuth.getInstance().currentUser?.uid.orEmpty()

    var hiddenIds by remember(uid) { mutableStateOf(loadHiddenUserIncidentIds(context, uid)) }
    val userIncidents = remember { mutableStateListOf<IncidentReport>() }
    var isLoading by remember { mutableStateOf(true) }

    DisposableEffect(uid) {
        if (uid.isBlank()) {
            isLoading = false
            onDispose {}
        } else {
            val reg = FirebaseFirestore.getInstance()
                .collection("incidents")
                .whereEqualTo("uid", uid)
                .addSnapshotListener { snapshot, error ->
                    isLoading = false
                    if (error != null || snapshot == null) return@addSnapshotListener
                    val fetched = snapshot.documents.mapNotNull { doc ->
                        val id = doc.getString("incidentId") ?: doc.id
                        IncidentReport(
                            id = id,
                            category = doc.getString("category") ?: "Emergency Alert",
                            severity = doc.getString("severity") ?: "🔴 Critical",
                            latitude = doc.getDouble("latitude") ?: userLat,
                            longitude = doc.getDouble("longitude") ?: userLng,
                            notes = doc.getString("notes") ?: "",
                            targetAgency = doc.getString("targetAgency") ?: "BOTH",
                            status = IncidentStatus.fromRaw(doc.getString("status")),
                            reporterName = doc.getString("reporterName") ?: (currentUser?.fullName ?: "User"),
                            reporterPhone = doc.getString("reporterPhone") ?: "",
                            timestamp = doc.getLong("timestamp") ?: 0L
                        )
                    }.sortedByDescending { it.timestamp }

                    userIncidents.clear()
                    userIncidents.addAll(fetched)
                }
            onDispose { reg.remove() }
        }
    }

    val visibleIncidents = remember(userIncidents.size, hiddenIds, activeIncident) {
        val combined = userIncidents.toMutableList()
        if (activeIncident != null && combined.none { it.id == activeIncident.id }) {
            combined.add(0, activeIncident)
        }
        combined.filter { it.id !in hiddenIds }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("My Reported Incidents & GPS", fontSize = 22.sp, fontWeight = FontWeight.Bold)

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .height(185.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0A1929))
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("📡", fontSize = 36.sp)
                    Text("PERSONAL INCIDENT INVENTORY", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        text = "Current GPS: ${String.format(Locale.US, "%.4f", userLat)}° N, ${String.format(Locale.US, "%.4f", userLng)}° E",
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Your Saved Reports: ${visibleIncidents.size}",
                        color = Color(0xFF38BDF8),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Your Incident History",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )

            if (visibleIncidents.isNotEmpty()) {
                TextButton(
                    onClick = {
                        val idsToHide = visibleIncidents.map { it.id }
                        hideAllUserIncidentsLocally(context, uid, idsToHide)
                        hiddenIds = loadHiddenUserIncidentIds(context, uid)
                        Toast.makeText(
                            context,
                            "Inventory cleared from your list.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                ) {
                    Text(
                        text = "Clear Inventory",
                        color = Color(0xFFFF5252),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }

        when {
            isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            visibleIncidents.isEmpty() -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "No incidents in your personal inventory.",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            else -> {
                visibleIncidents.forEach { inc ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(12.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "${inc.category} (#${inc.id})",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                Text(
                                    text = "Agency: ${inc.targetAgency} • ${inc.status.label}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "GPS: ${String.format(Locale.US, "%.4f", inc.latitude)}, ${String.format(Locale.US, "%.4f", inc.longitude)}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { openGoogleMapsDirections(context, inc.latitude, inc.longitude) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                ) {
                                    Text("Route", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                }

                                OutlinedButton(
                                    onClick = {
                                        hideUserIncidentLocally(context, uid, inc.id)
                                        hiddenIds = loadHiddenUserIncidentIds(context, uid)
                                        Toast.makeText(
                                            context,
                                            "Removed from your list.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    border = BorderStroke(1.dp, Color(0xFFFF5252))
                                ) {
                                    Text(
                                        text = "Delete",
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        color = Color(0xFFFF5252)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = onBackToHome,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) {
            Text("Back to Dashboard", fontWeight = FontWeight.Bold)
        }
    }
}

// ==========================================
// 5-STAGE INCIDENT TRACKER SCREEN (LIVE FIRESTORE STATUS)
// ==========================================
@Composable
fun ActiveTrackerScreen(
    incident: IncidentReport?,
    onBackToHome: () -> Unit,
    onClearIncident: () -> Unit
) {
    val context = LocalContext.current

    if (incident == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No active incident being tracked.")
        }
        return
    }

    val currentStatus = incident.status

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text("Incident Dispatch Status", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                text = "Report ID: #${incident.id} • Agency: ${incident.targetAgency}",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Category: ${incident.category}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text("Severity: ${incident.severity}", color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(
                        text = "GPS: ${String.format(Locale.US, "%.4f", incident.latitude)}, ${String.format(Locale.US, "%.4f", incident.longitude)}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { openGoogleMapsDirections(context, incident.latitude, incident.longitude) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("🗺️ Get Driving Directions", fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            Text("5-Stage Response Machine", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(modifier = Modifier.height(12.dp))

            IncidentStatus.entries.forEach { status ->
                val isCompleted = status.stepIndex <= currentStatus.stepIndex
                val isCurrent = status.stepIndex == currentStatus.stepIndex

                val stepColor by animateColorAsState(
                    targetValue = if (isCompleted) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.4f),
                    label = "stepColor"
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.size(28.dp),
                        shape = CircleShape,
                        color = stepColor
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "${status.stepIndex + 1}",
                                color = if (isCompleted) MaterialTheme.colorScheme.onPrimary else Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Text(
                        text = status.label,
                        fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Normal,
                        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                        fontSize = 15.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Column {
            Button(
                onClick = onBackToHome,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Text("Return to Dashboard", fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onClearIncident, modifier = Modifier.fillMaxWidth()) {
                Text("Close & Clear Incident", color = Color(0xFFFF5252))
            }
        }
    }
}

// ==========================================
// STEALTH GRACE DIALOG (WITH SNATCHING VOICE DETECTION)
// ==========================================
@Composable
fun StealthGraceCountdownDialog(
    initialSeconds: Int,
    targetAgency: String,
    enableVoiceKeywordCheck: Boolean,
    onCancel: () -> Unit,
    onConfirmDispatch: (customCategory: String?, isSnatchingVoice: Boolean) -> Unit
) {
    val context = LocalContext.current
    var secondsLeft by remember(initialSeconds) { mutableIntStateOf(initialSeconds) }
    var hasDispatched by remember { mutableStateOf(false) }
    var voiceStatusText by remember {
        mutableStateOf(
            if (targetAgency == "15" && enableVoiceKeywordCheck) {
                "Listening quietly for 'snatching'..."
            } else {
                ""
            }
        )
    }

    fun triggerOnce(customCategory: String?, isSnatchingVoice: Boolean) {
        if (!hasDispatched) {
            hasDispatched = true
            onConfirmDispatch(customCategory, isSnatchingVoice)
        }
    }

    LaunchedEffect(secondsLeft, hasDispatched) {
        if (hasDispatched) return@LaunchedEffect
        if (secondsLeft > 0) {
            delay(1.seconds)
            secondsLeft--
        } else {
            triggerOnce(null, false)
        }
    }

    val speechRecognizer = remember(targetAgency, enableVoiceKeywordCheck) {
        if (targetAgency == "15" && enableVoiceKeywordCheck && SpeechRecognizer.isRecognitionAvailable(context)) {
            SpeechRecognizer.createSpeechRecognizer(context)
        } else {
            null
        }
    }

    DisposableEffect(speechRecognizer) {
        if (speechRecognizer == null ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            onDispose {}
        } else {
            val handler = Handler(Looper.getMainLooper())
            var isDestroyed = false

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 8000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            }

            fun restartListening() {
                if (isDestroyed || hasDispatched) return
                handler.postDelayed({
                    if (!isDestroyed && !hasDispatched) {
                        try {
                            speechRecognizer.cancel()
                            speechRecognizer.startListening(intent)
                        } catch (_: Exception) {
                        }
                    }
                }, 150L)
            }

            val whisperVariants = listOf(
                "snatch", "snatching", "snatch in", "snatched",
                "matching", "catching", "notching", "thief", "robbery"
            )

            val listener = object : RecognitionListener {
                private fun inspectPhrases(bundle: Bundle?) {
                    if (hasDispatched) return
                    val phrases = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val matched = phrases.any { spoken ->
                        val lower = spoken.lowercase(Locale.US).trim()
                        whisperVariants.any { variant -> lower.contains(variant) }
                    }
                    if (matched) {
                        voiceStatusText = "Whisper 'SNATCHING' detected — escalating to 15!"
                        triggerOnce("Mobile / Bag Snatching (Whisper Confirmed)", true)
                    }
                }

                override fun onResults(results: Bundle?) {
                    inspectPhrases(results)
                    restartListening()
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    inspectPhrases(partialResults)
                }

                override fun onReadyForSpeech(params: Bundle?) {
                    voiceStatusText = "Mic active — whisper 'snatching' now..."
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    restartListening()
                }

                override fun onError(error: Int) {
                    if (!hasDispatched) {
                        voiceStatusText = "Listening quietly for 'snatching'..."
                        restartListening()
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            }

            speechRecognizer.setRecognitionListener(listener)
            try {
                speechRecognizer.startListening(intent)
            } catch (_: Exception) {
                voiceStatusText = "Mic unavailable — auto-sending or tap Send Now"
            }

            onDispose {
                isDestroyed = true
                handler.removeCallbacksAndMessages(null)
                try {
                    speechRecognizer.stopListening()
                    speechRecognizer.destroy()
                } catch (_: Exception) {
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { },
        title = {
            Text(
                text = if (targetAgency == "1122") "🚑 RESCUE SOS ARMED (1122)" else "🚓 POLICE SOS ARMED (15)",
                color = Color(0xFFD32F2F),
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp
            )
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (targetAgency == "1122") {
                        "2x quick Vol Down + 3s hold detected."
                    } else {
                        "3x quick Vol Down + 3s hold detected."
                    },
                    fontSize = 13.sp
                )
                if (voiceStatusText.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = voiceStatusText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF1565C0)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text("Dispatching emergency alert in:", fontSize = 12.sp, color = Color.Gray)
                Text("$secondsLeft s", fontSize = 44.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFD32F2F))
            }
        },
        confirmButton = {
            Button(
                onClick = { triggerOnce(null, false) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
            ) {
                Text("SEND NOW", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = {
                hasDispatched = true
                onCancel()
            }) {
                Text("I'M SAFE (CANCEL)")
            }
        }
    )
}

// ==========================================
// CLOSE RELATIVES CONTACTS & AUTOMATIC WHATSAPP ALERTS SCREEN
// ==========================================
@Composable
fun ContactsScreen(
    contacts: MutableList<EmergencyContact>,
    onBackToHome: () -> Unit
) {
    var nameInput by remember { mutableStateOf("") }
    var phoneInput by remember { mutableStateOf("") }
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column {
            Text("Close Relatives & WhatsApp Alerts", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                text = "Synced with Firestore. All reported incidents are automatically sent to your registered relatives on WhatsApp.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )

            Spacer(modifier = Modifier.height(16.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Add Important Relative", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Relative Name (e.g., Father, Sister)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { phoneInput = it },
                        label = { Text("WhatsApp Number (e.g., +923001234567)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            val cleanName = nameInput.trim()
                            val cleanPhone = phoneInput.trim()
                            if (cleanName.isNotBlank() && cleanPhone.isNotBlank()) {
                                val newContact = EmergencyContact(
                                    id = buildContactDocId(cleanName, cleanPhone),
                                    name = cleanName,
                                    phone = cleanPhone
                                )
                                if (contacts.none { it.id == newContact.id }) {
                                    contacts.add(newContact)
                                    saveContactsToStorage(context, contacts)
                                }
                                addContactRealtimeFirestore(
                                    contact = newContact,
                                    onSuccess = {
                                        Toast.makeText(context, "Relative synced to Firestore!", Toast.LENGTH_SHORT).show()
                                    },
                                    onError = { err ->
                                        Toast.makeText(context, "Saved locally ($err)", Toast.LENGTH_SHORT).show()
                                    }
                                )
                                nameInput = ""
                                phoneInput = ""
                            } else {
                                Toast.makeText(context, "Please fill in both fields.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Text("Save Relative to Firestore ➕", fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Text("Saved Relatives (${contacts.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(modifier = Modifier.height(8.dp))

            if (contacts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No relatives added yet.",
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                        fontSize = 13.sp
                    )
                }
            } else {
                contacts.forEach { contact ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(12.dp)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(contact.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(
                                    text = contact.phone,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                            }

                            TextButton(
                                onClick = {
                                    contacts.removeAll { it.id == contact.id }
                                    saveContactsToStorage(context, contacts)
                                    deleteContactRealtimeFirestore(
                                        contact = contact,
                                        onSuccess = {
                                            Toast.makeText(context, "Removed from Firestore", Toast.LENGTH_SHORT).show()
                                        },
                                        onError = { err ->
                                            Toast.makeText(context, "Delete error: $err", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }
                            ) {
                                Text("Remove", color = Color(0xFFFF5252), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = onBackToHome,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) {
            Text("Back to Dashboard", fontWeight = FontWeight.Bold)
        }
    }
}