# On-prem tablet app for KNUH Ward 33 — plan

Written 2026-12-01, updated 2026-12-02 with decisions from Ha.
For the Ward 33 (Kangwon National University Hospital) on-premise install.
Read this first, then check the current code before changing anything.

## The situation

- Haheho runs on a server **inside the hospital** with **no internet**. LLM (Gemma 4 31B), STT (Whisper large v3)
  and TTS (Supertonic 3) also run there. The backend repo's `onprem/README.md` describes that install.
- The server address (IP or hostname) is **only known on install day**, at the hospital.
- HTTPS uses a certificate **issued by the hospital's IT or self-signed** (the bundle's `certs/server.crt`),
  not a public CA. Also only available on install day.
- **No push notifications.** Firebase (FCM) and web push need the internet. On-screen reminders in the web app still work.
- Tablets are Android, set up **without the Play Store**. Every app or bundle update means a visit, so the
  tablet app must be stable: almost all changes should go in the bundle, not the app.
- **No kiosk mode for now.** Not needed yet.

## Decision: KT's kiosk app first, our APK as backup

Both are just "a window showing the on-prem website", so either is stable.

- **Plan A, KT's kiosk APK.** It already exists, so no app work for us. Use it if it passes the 3 checks below.
- **Plan B, our on-prem APK.** Build it now anyway and bring it on install day, so a failed Plan A doesn't
  waste the visit.

### Plan A: what to test in KT's app (before install day)

Point it at a test server with a **self-signed certificate** (the bundle's `install.sh` on a local machine):
1. **Microphone:** voice conversation works. Simple kiosk WebViews often block the mic silently.
2. **Agent audio:** the AI voice plays.
3. **Self-signed HTTPS:** the site opens *properly*. Ignoring certificate errors is not enough, because the
   microphone needs a secure page.

Also ask KT what the "restrictions" of their kiosk app were. If any of them is "no microphone", go to Plan B.
Note: KT's app sends no `HahehoApp/` user agent, so the server treats it like a normal browser.

## Plan B: our on-prem APK

**Status 2026-12-02: built and tested on the emulator** (branch `onprem-apk`; README "On-prem app").
Against a test server with a certificate made like the bundle's: address screen on first launch; refused
before the certificate was installed, connected after; microphone and agent audio work; no push plugin;
server down shows the hospital offline page and reconnects by itself; "change server address" works and
offers the old one back; a page from the server can't change the address; Korean texts checked.
Release APK signed with its own key (`~/haheho-android-keys/haheho-onprem.jks`).
Not yet: testing on a real Samsung tablet and against the real on-prem bundle.


1. **Its own Android flavor**, e.g. `onprem`, not specific to KNUH, so the next on-prem hospital reuses it.
   - App id e.g. `ai.haheho.onprem` (can sit next to the store apps on a test device), its own name.
   - User-agent tag `HahehoInpatient`, so the server treats it as the inpatient app.
   - Leave the `haheho` / `inpatient` flavors and the iOS app untouched.

2. **Server address entered on the tablet, not built in.**
   - First launch shows a local setup page (in `www/`) asking for the server address (typed, or scanned from a QR).
     The app checks the address is reachable, saves it, and loads `https://<address>/auth/login/` from then on.
   - There must be a way to change it later (e.g. a "change server" button on the offline page, or clearing
     the app's data in Android Settings).
   - `MainActivity` already rewrites the synced Capacitor config at start (user-agent tag). The saved
     address can be applied the same way (`server.url`). Keep `cleartext: false`.

3. **Trust a certificate installed on the tablet**, so no rebuild is needed once the certificate exists.
   - Flavor-specific `network_security_config.xml` that trusts system CAs **plus user-installed CAs**
     (only in the `onprem` build; the store apps keep the default).
   - On install day: copy the server's certificate (or the hospital's CA) to the tablet and install it via
     Settings → Security → Install certificate → CA certificate.
   - Android requires a **screen lock (PIN/pattern)** on the tablet before it lets you install a CA certificate.
   - The certificate must include the **exact server address** in its Subject Alternative Name (the IP if the
     hospital gives an IP). Check how the bundle's `install.sh` generates `certs/server.crt`.

4. **No Firebase.** `android/app/build.gradle` already skips the google-services step for any app id not
   registered in `google-services.json`, which is how the `haheho` flavor builds without push. So an unregistered
   `onprem` app id gets no Firebase setup automatically. Verify with logcat / a proxy that nothing contacts Google.
   The web pages must not break when push isn't available. Check the backend's `nativepush/` JS.

5. **Offline page.** `offline.html` should say "can't reach the hospital server" in Korean (not "no internet"),
   retry the *saved* address (today it's written in at `npx cap sync` by `scripts/set-offline-server-url.mjs`),
   and offer "change server address".

6. **Microphone and audio.** Keep the existing permissions. Check Android needs nothing extra for agent audio.

7. **Signing.** A release keystore just for the on-prem app. Record where it's stored and never commit it.

8. **Versioning.** Its own versionCode/versionName so we always know which build is on the ward.

## Tablets: before taking them to the hospital (both plans)

- The tablet displays the site with Android's built-in browser engine (**Android System WebView**), which
  normally updates from the Play Store. Offline tablets stay on whatever version they have.
- So connect each tablet to the internet **at the office first** and update Android, Android System WebView and
  Chrome. Note the WebView version. Then install the app.
- Set a screen lock PIN (needed to install the certificate).
- If possible, test on the actual ward tablet model.

## Testing Plan B before handing over

Against a test server with a self-signed certificate:
- first launch: the address screen works and the address is remembered after restarting the app;
- the certificate installed in Settings is trusted, so `/auth/login/` loads with no certificate error;
- the microphone works in a voice conversation and the agent's audio plays;
- with the server unreachable, the offline page shows, and "change server address" works;
- nothing tries to reach Google/Firebase.

## Still open

- Tablet model (Samsung? Android version?).
- What KT's kiosk app restrictions were.
- Who sets up the tablets on install day (us or the hospital/KT).
- Staff use a browser on PCs; the tablet app is for patients only.
