# The app's art

All 32 images were redrawn for 1.0. The drawings live in `new/` (not in git, like `original/`,
which holds the old app's images for reference only and must never be published). To change one, save it
in `new/` with **exactly the same file name** (`.png` or `.webp`), then run:

```
python tools/import_art.py
```

That scales your image into every size Android needs and replaces the old one. You can do them a
few at a time; anything you don't put in `new/` stays as it is.

**Tips**
- PNG with a transparent background. Draw at 2x the reference size or bigger; it gets scaled down.
- Keep roughly the same proportions as the reference, or it will be padded with empty space to fit.
- Use black, white and, where you want colour, **pure red (#FF0000)**. In the two logos and the NEW tag the app
  swaps red for the current theme colour, so it follows the theme and the Colour shift slider.
  Everything else is shown exactly as drawn, so keep those black and white.
- Transparent areas show whatever is behind the image (usually the theme's background colour). The old "IM" logo
  has a see-through bar because the app used to put a coloured block behind it; that block is gone, so draw
  any coloured part of the logo in red.
- The app icon (`ic_launcher.png`) is never recoloured, so use any colours you like there.

## Lettering and logos (the ones that carry the style)

| File | Reference size | Where it shows |
|---|---|---|
| `header_icon2.png` | 420×310 | "IM" logo, top-left of the thread list and chat (tap it to search). Also on the widget |
| `sns.png` | 420×310 | "SNS" logo, the alternative to IM (Settings → Messenger icon) |
| `ic_launcher.png` | 192×192 | App icon. The script also builds the layers phones shape into circles or squircles (only the middle ~70% is sure to show), and `store/icon-512.png` for Google Play |
| `send2.png` | 200×125 | "Send" button in the chat, calling-card maker and new-message screen |
| `allow.png` | 335×200 | "Allow" button on the first-launch permissions panel |
| `set_as_default_2lines.png` | 1200×800 | "Set As Default" button on the first-launch panel |
| `on.png` / `off.png` | 200×200 | Toggle stamps in Settings |
| `new_icon.png` | 116×75 | "NEW" speech-bubble tag on unread threads |
| `settings_theme.png` / `settings_messaging.png` / `settings_general.png` | 400×108 | Section banners in Settings ("Theme", "Messaging", "General") |
| `dagger.png` | 500×248 | Stuck in pinned threads |

## Plain icons

| File | Reference size | Where it shows |
|---|---|---|
| `plus.png` | 500×500 | New conversation (top-right) |
| `settings.png` | 500×500 | Settings gear (top-right) |
| `info.png` | 500×500 | About (top-right) |
| `clip_small.png` | 125×125 | Paperclip in the message box |
| `camera.png` | 250×250 | Camera button in the attach panel |
| `image.png` | 250×250 | Image button in the attach panel |
| `file.png` | 300×300 | Calling-card button in the attach panel |
| `sending.png` | 100×100 | "Send later" button, and the mark on messages still sending |
| `error_icon.png` | 100×100 | Mark on messages that failed to send |
| `default_user_icon.png` | 384×384 | Shown on its own (no snapshot frame) for contacts with no photo |
| `image_error.png` | 250×250 | Shown when a picture can't be loaded |
| `video_error.png` | 250×250 | Shown when a video can't be loaded |
| `play_icon_small_100.png` | 100×100 | Play button over video thumbnails |
| `question_icon.png` | 76×100 | "?" that pops off incoming messages ending in a question |
| `exclamation_icon.png` | 86×99 | "!" for messages ending in an exclamation |
| `message_exclamationquestion.png` | 102×100 | "!?" for messages ending in both |

## Notification icons (special rules)

Android shows these as a single-colour silhouette, using only how solid each pixel is. Draw them white on
transparent; black lines are fine, because the import script turns them see-through (the brighter a pixel,
the more solid it stays).

| File | Reference size | Where it shows |
|---|---|---|
| `ic_stat_name.png` | 72×72 | Small icon in the status bar and on each notification |
| `ic_reply_notification.png` | 96×96 | "Reply" action on notifications |
| `ic_tick_notification.png` | 96×96 | "Mark read" action on notifications |

## Font

The app uses Alegreya Sans Bold (`app/src/main/res/font/alegreya_sans_bold.ttf`), which is already under
the SIL Open Font License, so it's fine to publish. To use a different font, replace that file with any `.ttf`
whose licence allows embedding in apps, keeping the same file name.
