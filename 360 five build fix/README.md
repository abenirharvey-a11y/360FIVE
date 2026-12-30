# Two of Us: setup

This code has not been compiled or tested yet. Expect to fix a few errors on the first build.

## You need
- A computer with Android Studio (free)
- A Google account for Firebase (free plan)
- Two phones with Android 10 or newer, and a USB cable

## 1. Firebase
1. At console.firebase.google.com, create a project.
2. Add an Android app with the package name `com.twoofus.app`.
3. Download `google-services.json` and put it in the `app` folder.
4. Under Authentication, enable the **Anonymous** sign-in method.
5. Create a Firestore database (production mode).
6. In Firestore > Rules, paste everything from `firestore.rules` and publish. Do not skip this.

## 2. Install
1. Unzip, then open the `TwoOfUs` folder in Android Studio and let it sync.
2. On each phone, turn on Developer options and USB debugging.
3. Plug in the phone and press Run. Repeat for the second phone.

## 3. Connect the two phones
1. One person taps **Create a pairing code**.
2. The other types the code and taps **Connect**.
3. Each person switches on sharing on their own phone and allows location, notifications and usage access.

If usage access is greyed out, open Settings > Apps > Two of Us, tap the menu in the corner, choose **Allow restricted settings**, and try again.

Set the app's battery setting to **Unrestricted** on both phones, or Android may stop the updates.

## Good to know
- Sharing stops after a restart. Open the app and switch it on again.
- App time is sampled every 30 seconds, so totals are approximate. History starts when you first share.
- Uninstalling the app or clearing its data creates a new account, so you would need to pair again.
- Google Play does not accept partner-tracking apps, so this is for your two phones only. Play Protect may warn about it or block it.

## Version 1.3: battery, check-in and SOS
- Install on **both** phones.
- A notification reaches your partner only while their sharing is on. The SOS does not call or text anyone.
- Check that it works: send "I'm okay" from each phone. Singapore emergency numbers are 999 (police) and 995 (ambulance, fire).

## Version 1.4: place alerts
- Install on **both** phones.
- Stand at the place, switch sharing on, type a name under "My places" and save.
- Alerts need both people's sharing to be on. They can be a few minutes late.

## Version 2.0: 360 Five
This version has not been compiled yet. If the build fails, send the red error text.

New: the name and icon, map login page, email and Google accounts, password reset,
sign-up form, bottom tabs, status with emoji, green/gray dot, log out.

### Before building
1. Firebase console > Authentication > Sign-in method: turn on **Email/Password** and **Google**.
2. Project settings > your Android app > Add fingerprint. Paste this SHA-1:
   `98:FC:2C:FF:BE:59:F2:28:93:BD:93:8F:C2:50:37:44:80:62:BD:C1`
3. Download the new `google-services.json` and replace the old one in the `app` folder.

### First time on each phone
Install over the old app (do not uninstall it), then tap **Create account**.
That keeps your current pairing. Usernames are not checked for duplicates.

## Version 3.0
This version has not been compiled yet. If the build fails, send the red error text.

### Before using it
1. Firebase console > Firestore > Rules: paste the new `firestore.rules` and **publish**.
2. Install on **both** phones, over the old app.
3. Switch sharing off and on once, and allow **Physical activity**.
4. More > Edit profile: add your date of birth (for countdowns).

### Good to know
- Notifications arrive only while the receiving phone's sharing is on.
- Quick Ping photos are stored small, inside Firestore. Delete hides one from your own archive only.
- Location history is kept by date until you delete it (changed in 4.4).
- Turning off "In-app notifications" silences everything except SOS.

## Version 4.0: calls, replies and listening together
Publish the new `firestore.rules` again, then install on both phones.

- **Calls** are voice only and stay inside the app. Allow the microphone on first use. A phone rings
  only if its sharing is on or the app is open.
- Some mobile networks block phone-to-phone connections. If calls connect on Wi-Fi but not on mobile
  data, add a TURN server at the top of `CallService.kt`.
- **Listen together** plays YouTube links while both of you are on that screen. Some videos don't allow
  playing inside other apps, and ads can put the two phones a few seconds apart.

## Version 4.2: chat
Not compiled yet. If the build fails, send the red error text.

Publish the new `firestore.rules` again, then install on both phones.
- **+** sends photos, videos, files or a voice message (up to 3 minutes). The limit is 8 MB.
- Hold a message to reply. Tap a text message to see its time.

Video calls: tap the camera in the chat. Allow camera and microphone. Install on both phones.

## Version 4.3: glass look
Not compiled yet. If the build fails, send the red error text. Install over the old app on both phones.

## Version 4.4: dated location history
Not compiled yet. Install on **both** phones: an older version still deletes its own past days.

## Version 4.5: floating player
Not compiled yet. While a song plays on the Listen screen, press the phone's Home button to keep it in a floating window.

## Version 4.6: build fix
Allows the experimental autofill API used on the sign-up form.
