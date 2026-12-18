# Phantom Thief IM (1.1)

A stylish SMS and picture-message app for Android 10–16, made of torn paper, crooked speech scraps,
taped-up snapshots and a lightning cord that links the conversation.

All of the art is this project's own: the images were redrawn for 1.0 (`art/README.md` explains how to change
them), and the shapes drawn in code are generated in `ui/draw/Scrap.kt`.

**Install:** the APK from Releases (package `com.krantu.phantomthiefim`).
Open it and tap **Set As Default**; Android then grants SMS, contacts, phone and notification access.
On Android 13+, sideloaded SMS apps are blocked from becoming default until you allow it: try once, then
Settings → Apps → Phantom Thief IM → ⋮ → **Allow restricted settings**, and try again.

## What it does
- Send and receive texts and picture messages (MMS), including group threads.
- Notifications show the sender's portrait as a taped snapshot, with **Reply** and **Mark read** buttons.
- Every shape is generated from a seed, so each contact and message keeps its own look.
- Drafts are kept per chat (shown as "Draft: …" in the list); a counter shows characters left once a text gets long.
- Scroll to the top of a chat to load older messages, 300 at a time.
- Voice clips, contact cards and other attachments show as tappable lines that open in the right app.
- **Block** (long-press a chat) uses the phone's own block list, so it covers calls too.
- **Forward** (long-press a message) sends its text and pictures to someone else; share several pictures at once from other apps.
- Screen readers can read messages and the chat list.

## New
- **Links**: web addresses, email addresses and phone numbers in messages get a stripe in the theme colour.
  Tap to open them (a number opens the dialler, it never calls straight away); long-press the message to copy one.
- **Calling card maker** (clip → Calling card): turns text into a cut-out letter card and sends it as a picture.
  Long words shrink to fit the card.
- **Reaction stamps**: "Loved “…”"-style reaction texts from iPhones and Google Messages are drawn as stamps
  on the message they react to. Long-press a message → React to send one.
- **Pinned threads** (dagger), **custom portraits** per contact, **mark read**, **delete** (long-press a thread).
- **Search**: tap the magnifying glass (or the IM logo) to find people and messages. Tapping a message opens the chat right there.
- **Send later**: clip → Send later (plain texts to one person).
- **Home-screen widget** with the three latest threads.
- **Colour shift**: a slider in Settings turns any theme round the colour wheel (long-press it to reset).
- **Message sound**: Settings → Message sound lets you pick any sound on the phone.
- Pictures: tap to view full-screen (pinch zoom), long-press to save to Pictures/Phantom Thief IM.

## Security / privacy
- Links only open when you tap them, in your own browser. The app never fetches them (no previews), so a
  sender can't tell whether you've seen a link.
- No internet permission, no analytics, no crash reporter (the old ACRA reporter with embedded credentials is gone).
- Only the receivers Android requires are exported, each protected by the system permission
  (BROADCAST_SMS, BROADCAST_WAP_PUSH, SEND_RESPOND_VIA_MESSAGE). Everything else is internal.
- All PendingIntents are immutable except the notification Reply action (which must be mutable for typed replies).
- Backups disabled; files shared with the system MMS service go through a FileProvider with one-off grants.

## Google Play
Store listing, graphics, privacy policy link and a step-by-step Play Console checklist are in `store/`.
`gradlew bundleRelease` makes the `.aab` that Play wants.

## Build
JDK 21 and the Android SDK (point `sdk.dir` in `local.properties` at it):

```
set JAVA_HOME=<path to JDK 21>
gradlew assembleRelease
```

Redrawn art goes in `art/new/`; `python tools/import_art.py` puts it into the app at every size.

Output: `app/build/outputs/apk/release/app-release.apk`. Release signing reads `signing/signing.properties`
(gitignored, never commit `signing/`).

## Credits & licences
- Inspired by ngreenan's 2017 IM fan app (with Android 10 fixes by CakeKing64).
  Unofficial fan project, not affiliated with or endorsed by any game publisher.
- MMS PDU code in `app/src/main/java/com/krantu/phantomthiefim/mms/pdu/` is from the Android Open Source Project
  (via klinker41/android-smsmms), Apache License 2.0.
- Alegreya Sans font by Juan Pablo del Peral / Huerta Tipográfica, SIL Open Font License 1.1 (see `FONT-LICENSE.md`).
