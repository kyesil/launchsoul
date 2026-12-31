# Better Launch Soul

A companion for the home screen your phone already has. It does not replace the launcher: it adds swipe gestures, a fast search and a few automations on top of it.

The app has no internet permission. The interface follows the phone's language: Turkish or, for every other language, English.

**Status:** test version, used daily on an Honor Magic 8 Pro (MagicOS 11), also tested on a Galaxy S21 (One UI 7) and a Pixel emulator (Android 16). Not on any store; APKs are on the [releases page](https://github.com/kyesil/launchsoul/releases).

## Features

### Home screen gestures

- Swipe down on the left for notifications, on the right for quick settings, swipe up for search. Every action can be changed.
- The areas are adjustable: strips at the sides and a bottom area up to the middle of the screen.
- Double tap on an empty place of the bottom area locks the screen.
- Edge handles that also work inside other apps: an upper and a lower part on both sides, four handles each with its own actions; a handle set to None on both is off. With the keyboard open they move up above it, or shrink in proportion when they do not fit.
- Gesture actions: notifications, quick settings, search, the phone's own search, Google, keypad, lock, recent apps, torch, camera, sound on / silent, screenshot, screenshot to the clipboard only, screen or sound recording (at once or in 3 seconds; the same gesture again stops it, or cancels it during the countdown), any app, a contact (its page, a call or a WhatsApp message), or any activity typed as package/class. The picker has tabs for actions, apps and contacts, each with its own search.
- Bluetooth trigger: something happens when a paired device connects or disconnects (open an app, play or pause media, search, lock).

### Search

- Apps, contacts, phone settings, sums, reminders ("tomorrow 9 buy milk", "in 20 min tea") and the notification history.
- The matching part is bold. When a contact was found by another field, that field is shown.
- Contacts with photo, call and message buttons; phone or WhatsApp for each.
- Long press an app and choose Find to see where it is on the home screen.
- The app rows count only what was opened from the search, or the phone's use too; the open counts can be reset.

### Widgets

- A search bar, an apps widget and the notification history.
- The apps widget (resizable, from 2x2) shows the apps opened last, opened most or installed last; each widget has its own list, background colour and opacity, and can count the phone's own use. On phones without a widget settings item, it is set under Settings → Search.
- The notification widget shows the apps and words you choose; a row opens where the notification leads, the title opens the history.

### Notifications

- History kept on the phone, searched by text and by app name. "Open" goes to where the notification led, such as one chat.
- Rules by app and words: block, show silently (shown again without sound, vibration or pop-up), snooze, read aloud, vibrate or remind later.

### Automations

- **Routines:** your own "if this, then that". Conditions: by hand, a time, a time period, a Bluetooth device, a Wi-Fi network, charging, battery level, wired headphones, an app in front, a call, a notification arriving (from one app or any, with given words, like the notification rules); all of them must hold together. A routine starts when the last condition comes true and ends when one stops holding; a time or a notification is a moment, and the routine runs then if the others hold. Actions: every gesture action (apps, contacts, recording…) plus Do Not Disturb, sound mode, media and ring volume, auto-rotate, play or pause, a notification (with sound, silent, sticky while the routine runs, or a toast; its title and text can hold {routine}, {why}, {time}, {date}, {battery} and the {app}, {title}, {text} of the notification that started it, with **bold** and _italic_), and waits between steps. "Undo when it ends" puts the sound, Do Not Disturb and rotation back when the conditions end. Any gesture can run a routine.
- **Sleep mode at home:** Do Not Disturb at night, only on your home Wi-Fi.
- Reminders, a sleep timer.
- **Close the copy bar:** the bar with Edit and Share that the phone shows after copying closes at once.

## Permissions

All optional; each one only turns on its own feature.

| Permission | Used for |
|---|---|
| Accessibility | Gestures, locking, Find. Looks at which window is in front, at the icon you touch on the home screen and, for Find only, at the icon names there (on Honor also at the Honor Search screen), and, when turned on, at the system's copy bar to close it. Content of other apps is not read. |
| Notification access | History, rules, pausing media |
| Contacts, phone, call log | Contact search, direct calls, recent people (call log only when turned on) |
| Do Not Disturb access | Sleep mode at home, routines that change Do Not Disturb or the sound mode |
| Change system settings | Routines that turn auto-rotate on or off |
| Phone state | Routines with a call as their condition |
| Location (always) | Only to read the name of the Wi-Fi network; not needed when the network is saved without a name |
| Usage access | Recently and most used apps |
| Alarms, notifications | Reminders, sleep timer |
| Screen recording (asked by Android each time) | The screen recording action; the video is saved to Movies/Screen recordings |
| Microphone | The sound recording action; saved to Recordings |
| Write secure settings (ADB only) | Turning the accessibility service back on after the phone ended the app: `adb shell pm grant dev.yesil.launchsoul android.permission.WRITE_SECURE_SETTINGS` |

### Privacy

- Nothing is sent anywhere by this app and there is no analytics. What you tap can of course open another app with your text, such as the web search.
- On Honor phones, Find types the app's name into Honor Search, which may look it up online.
- The debug log is off by default. It never holds notification texts, contacts, searches or reminders.

## Limits

- Android does not let a touch move from one window to another. Inside an area a page does not follow the finger, and to drag an icon you long press, let go at the vibration, then long press again.
- Two calls are not part of the public SDK: `StatusBarManager.expandNotificationsPanel` and `expandSettingsPanel`. If they fail, accessibility is used instead.
- Honor phones need "manage manually" for the app in the battery settings. When Honor ends the app, Android leaves its accessibility service stopped; the settings show this and turn it back on with one tap, or by themselves with the ADB permission above.
- The screen recording has no sound. Android asks before every recording; choose "Entire screen" there to record more than one app.
- The timings and distances of the gestures can be changed under Home screen gestures → Timing and position.

## Build

JDK 17 or newer and the Android SDK (platform 37).

```sh
./gradlew :app:assembleRelease
./gradlew :app:testDebugUnitTest
```

The APK is in `app/build/outputs/apk/release/`. Without a `keystore.properties` it is signed with your local debug key, so it cannot update an APK from the releases page.

## Code

| Folder | Content |
|---|---|
| `core` | Plain Kotlin: text matching, reminder parser (unit tested) |
| `system` | Accessibility service, home screen areas, Find, actions, debug log |
| `search` | Search screen |
| `auto` | Reminders, sleep timer, sleep mode at home |
| `notif` | Notification history and rules |
| `data`, `ui`, `settings` | Apps and icons, theme, settings screens |

## Support

The app is free and has no ads. If you like it, you can [support its development](https://yesil.dev/donate?from=launchsoul). The same link is under Settings → About.

## License

[GPL-3.0](LICENSE)
