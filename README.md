# MedPulse SMS — Android companion for the hospital website

Runs on ONE hospital Android phone and sends text messages from that phone's SIM
(no SMS gateway, no per-message service fees — your SIM plan's SMS rates apply).

## Logo
The Aacharya Shree Chikitsalay logo is the app icon (`res/mipmap-*`) and appears on the home screen (`res/drawable-nodpi/hospital_logo.png`).

## What it does
- Signs in with a staff mobile + password (same login as the website).
- Every 15 minutes it syncs with the website's data:
  - queues a reminder for every patient with an appointment TOMORROW (after the chosen hour, default 5 pm);
  - texts the number on any record changed in the website: new patient registration (UHID), appointment
    booked / rescheduled / cancelled / completed, lab or radiology report ready, prescription finalised
    (with follow-up date), IPD admission and discharge;
  - queues a text to a staff member when HR approves/rejects their leave or actions an HR request;
  - sends everything waiting in the website's **SmsOutbox** table and marks each one Sent / Failed
    (the website can read that status).
- Retries a failed message up to 3 times. Never double-sends.

## Build the APK (easiest: let GitHub build it)
Open the repository on GitHub > **Actions** > **Build APK** > the latest run > download the **MedPulseSMS-debug-apk**
artifact (a zip containing `app-debug.apk`). Install that on the phone. No Android Studio needed.

### Or build locally
Needs JDK 17 and the Android SDK; the Gradle wrapper is included (`./gradlew assembleDebug`).
1. Install Android Studio (Hedgehog or newer). File > Open > this folder. Let it sync.
2. Build > Build Bundle(s)/APK(s) > Build APK(s). Copy `app/build/outputs/apk/debug/app-debug.apk` to the phone and install it
   (allow "install unknown apps").
3. Open the app, sign in, tap **Check connection with the website** (it tests sign-in and read/write access and shows exactly what fails), then, tap **Allow sending SMS**, and **Keep running in background**. Use **Send a test SMS**.
4. Leave the phone powered on, with signal and data.

## Notes
- The app id is set in `app/build.gradle.kts` (BASE44_APP_ID).
- Messages can only be sent while the phone has a SIM with SMS enabled. Indian operators may require
  promotional/transactional content rules; reminders to existing patients are service messages.
- Google Play restricts SMS permissions, so distribute this as a direct APK for hospital use.
- The logo supplied is 160 px, so it looks soft at large sizes; supply a larger PNG for a sharper icon. Not yet compiled or run on a device. If the sign-in or data calls fail, the activity log in the app shows the HTTP error.
- Only changes made AFTER this phone signs in are texted (old history is never sent), and nothing is sent 9 pm - 7 am.
