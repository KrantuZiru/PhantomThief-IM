# Getting Phantom Thief IM onto Google Play

Everything the app side needs is in this folder. These steps are yours, in Play Console
(play.google.com/console), roughly in this order.

## 1. Developer account (once)
- Sign up as a **personal** account: $25 one-off fee and an ID check, which can take a few days.
- Your contact email is shown on the store listing. Your home address isn't shown, as long as the app is free with no
  in-app purchases.

## 2. Create the app
- Create app → name **Phantom Thief IM**, App (not game), Free.
- "Free" can't be changed to paid later. An optional tip inside a free app is still allowed.

## 3. App content (Policy → App content)
| Item | Answer |
|---|---|
| Privacy policy | `https://krantu.net/phantom-thief-im/privacy/`. Upload `website/phantom-thief-im/` to Cloudflare first |
| App access | All functionality is available without special access. In the instructions box: "Open the app and tap Set As Default; Android then grants the permissions it needs." |
| Ads | No ads |
| Content rating | Fill in the questionnaire honestly. Users can talk to each other (texting), with no violence, gambling or purchases. That usually gives Teen / 12+ |
| Target audience | 13 and over (not children) |
| Data safety | **No data collected, no data shared.** Nothing leaves the phone: the app has no internet permission. Answer "No" to "Does your app collect or share any of the required user data types?" |
| News app, government app, financial features, health | No / none |
| Permissions declaration: SMS | Core use: **Default SMS handler**. Google asks for a short video of the app being set as default and sending a text: `demo.mp4` in this folder. Upload it to YouTube as **Unlisted** and paste the link |
| Foreground service, photo/video permissions, exact alarms | Not used (the app uses Android's photo picker), so nothing to declare |

## 4. Store listing
Copy from `listing.md`. Upload `icon-512.png`, `feature-graphic.png` and the pictures in `screenshots/`.

## 5. App signing (first upload)
- Upload `PhantomThiefIM-<version>.aab` from the project folder (not the .apk).
- When Play asks about the signing key, choose **Let Google manage and protect your app signing key** (the default).
  Your own key in `signing/` becomes the *upload key*: keep using it for every future upload. If you ever lose it,
  Google can reset an upload key, which it couldn't do for a key you manage yourself.
- One side effect: the Play version and the APK you installed yourself are signed with different keys, so Android
  won't update one with the other. To move your phone to the Play version, uninstall the current app first. Your texts
  are safe, because they live in the phone's message storage. Only the app's settings, pins and portraits reset.

## 6. Closed test (required for new personal accounts)
- Testing → Closed testing → create a track, add **at least 12 testers** (their Google account emails, or a Google
  Group), upload the .aab, roll out.
- Send the testers the opt-in link. They need to stay opted in for **14 days in a row**.
- After that, Production → **Apply for production** (answer a few questions about the test), then release.

## 7. Every update after that
- Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
- `gradlew bundleRelease`, then upload `app/build/outputs/bundle/release/app-release.aab`.
- Never change the app ID (`com.krantu.phantomthiefim`) after the first release.
