# ResQLink

ResQLink is an Android emergency response and personal safety application built with Kotlin, Jetpack Compose, a Kotlin Multiplatform shared module (`:shared`), and Firebase. It supports rapid SOS dispatch, stealth hardware/voice triggers, structured incident reporting, agency routing (`15` / `1122` / `BOTH`), live incident tracking, and emergency contact notifications.

## Key Features

* **3-Second Hold SOS Dispatch:** Trigger an emergency alert with a press-and-hold SOS action, capturing high-accuracy GPS location and dispatching incident records to Firestore.

* **Stealth & Escalation Triggers:** Supports hardware volume-key patterns (double/triple press and 3-second hold via `StealthKeyService`), whisper keyword escalation (`"snatching"`), and a grace countdown dialog before dispatch.

* **Guided 4-Step Incident Reporting:** Report incidents step-by-step with category selection, severity, target agency routing (`15`, `1122`, or `BOTH`), location, and notes.

* **Live 5-Stage Incident Tracking:** Track active incidents through `REPORTED`, `ACKNOWLEDGED`, `RESPONDING`, `ON_SCENE`, and `RESOLVED` stages via `SnatchingTrackingService` and real-time Firestore listeners, with owner resolution support.

* **Emergency Contacts & WhatsApp Alerts:** Manage trusted contacts synced with Firestore and cached locally, with quick WhatsApp alert handoff.

* **Role-Based Access:** Supports standard users (`user`), agency responders (`admin_15`, `admin_1122`, `admin`), and `super_admin` oversight.

## Project Structure

* **`androidApp/` (`MainActivity.kt`):** Main Jetpack Compose UI, authentication/profile flows, SOS & 4-step reporting workflows, live incident tracking, local Keystore encryption helpers, and contact management.

* **`StealthKeyService.kt`:** Accessibility service handling hardware button stealth triggers.

* **`SnatchingTrackingService.kt`:** Foreground service managing location tracking and active incident updates.

* **`AndroidManifest.xml`:** Declares permissions (`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `RECORD_AUDIO`, `VIBRATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `INTERNET`, `POST_NOTIFICATIONS`), services, and `android:allowBackup="false"`.

* **`build.gradle.kts` & `proguard-rules.pro`:** Configures Compose, Firebase, Play Services Location, and release R8 code/resource shrinking with keep rules for models and enums.

* **`firestore.rules`:** Enforces authentication, role checks, owner-scoped contacts, and field/coordinate/status validation on `users` and `incidents`.

* **`shared/` (`commonMain` / `androidMain`):** Kotlin Multiplatform shared module integrated into `androidApp`.

## Security Hardening

* **Encrypted Local Cache (OWASP M6 / M9):** User profile fields and saved emergency contacts in `resqlink_prefs` are encrypted using Android Keystore-backed AES/GCM (`AES/GCM/NoPadding`).

* **Backup & Permission Hardening (OWASP M8):** Disables automatic cloud/device backup (`android:allowBackup="false"`) and omits unused `SEND_SMS` permissions.

* **Release Obfuscation & Shrinking (OWASP M7):** Enables `isMinifyEnabled = true` and `isShrinkResources = true` on `release` builds with ProGuard keep rules preserving data classes and enums.

* **Firestore Access & Input Validation (`firestore.rules` / OWASP M3 / M4):** Restricts profile and contact access to authenticated owners (with `super_admin` role controls), locks sensitive incident fields during citizen updates, and validates string lengths, agency codes, incident statuses, and latitude/longitude bounds.

## Setup & Configuration

1. **Firebase Project:** Add your `google-services.json` file to `androidApp/` and enable **Authentication** (including Google Sign-In) and **Cloud Firestore**.

2. **Include & Publish `firestore.rules`:** Ensure `firestore.rules` is saved in the repository and deployed in the Firebase Console under **Firestore Database -> Rules** (or via Firebase CLI).

3. **Device Permissions & Accessibility:** Grant location, microphone, and notification permissions on the test device, and enable `StealthKeyService` in Android Accessibility settings if testing hardware stealth triggers.

4. **Test Accounts:** Use dummy test credentials and sample emergency contacts during QA testing rather than real sensitive data.

## Building & Testing

### Android App

* **Debug Build:** Run from Android Studio or via Gradle:

  ```
  ./gradlew :androidApp:assembleDebug
  
  ```

* **Release Build (R8 Enabled):**

  ```
  ./gradlew :androidApp:assembleRelease
  
  ```

### Shared Module Tests

* **Android Host Tests:**

  ```
  ./gradlew :shared:testAndroidHostTest
  
  ```

### QA Verification Checklist

* Sign in, complete/update the safety profile, and add/remove an emergency contact.

* Trigger SOS and complete a 4-step incident report, verifying Firestore creation and live status progression.

* Resolve an active incident and confirm `RESOLVED` state handling.

* Test offline/interrupted connectivity and verify encrypted values in `resqlink_prefs`.