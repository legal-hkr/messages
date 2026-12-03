# <img src="metadata/en-US/icon.png" width="42"/> Messages

A private SMS and MMS app for Android: conversations with pinning, archive and search, MMS with pictures, videos and voice notes, group MMS, scheduled messages, one-time codes, reactions from iPhones, bubbles, two SIMs, blocking rules with a Blocked folder, backup, and no Internet access.

**Current version**: v0.1.0

Source code and releases: [git.hnet.sh/hkr/messages](https://git.hnet.sh/hkr/messages)

Bug reports and feature requests: [github.com/legal-hkr/messages](https://github.com/legal-hkr/messages/issues)

## Overview

Messages becomes the default SMS app and keeps your messages where the phone keeps them, in the system’s own storage, so nothing is copied elsewhere and other apps see the same conversations. It never connects to the Internet: MMS messages go through the phone’s built-in carrier service, links aren’t previewed, and one-time codes, links and dates are recognized on the phone. No account of its own, no ads, no analytics.

## Screenshots

<img src="metadata/en-US/images/phoneScreenshots/1.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/2.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/3.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/4.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/5.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/6.png" width="200"/>

## Features

### Conversations

- **List**: Pinned and recent conversations, unread counts, drafts, failed and scheduled messages, one-time codes hidden in the preview
- **Organizing**: Pin, archive, mute and mark as read or unread, one conversation or several at once
- **Swipe actions**: Archive, delete or mark as read or unread, chosen for each direction, with Undo
- **Search**: Every message, or one conversation, with matches highlighted and the message opened in its conversation
- **Media and files**: A conversation’s pictures, videos and files in one place

### A conversation

- **Message bubbles**: Grouped by sender and time, with sent and delivered states, and a tap to send a failed message again
- **Text**: Links, phone numbers and dates you can tap; copy, share, forward and message details
- **Reactions**: Reactions that iPhones and Google Messages send as text, shown on the message they belong to
- **Unknown numbers**: Block the number or add it to your contacts from the conversation
- **Viewer**: Pictures and videos full screen, with zoom, Ultra HDR, saving to the gallery and sharing

### Writing

- **MMS**: Pictures from your gallery, photos and videos from your camera app, contact cards, files, and voice notes recorded in the app
- **Pictures**: Sized for your carrier’s limits, with a choice of size from the best quality to the most compatible
- **Several people**: One group MMS, or a separate message for each person
- **Scheduled messages**: Touch and hold Send for tomorrow morning, the next working day or a time you pick; sent at that time even after a restart
- **Counting**: An optional character and part counter next to Send, and sending without Polish letters to fit more in one SMS
- **Sharing**: Text and files shared from other apps, also straight to a conversation from the share sheet

### Notifications

- **Conversations**: One notification per conversation with Reply, Mark as read and Copy code
- **Bubbles**: A conversation as a floating bubble, where the system allows it
- **Flash SMS**: Shown in a window of their own, to read and then save or dismiss

### Two SIMs

- **Choice**: The SIM a conversation uses, remembered for it and changed from its top bar; a default SIM for new conversations
- **Which SIM**: Shown with each conversation and between messages sent with different SIMs

### Blocking

- **Blocking rules**: Messages from unknown senders, sender names, short codes, prefixes, countries or with words you choose go to the Blocked folder without a notification; messages older than 30 days can be removed automatically
- **Not spam**: One tap moves a conversation out of the folder for good
- **Blocked numbers**: The system’s list, shared with the phone app: add and remove numbers with Undo, or block them from a conversation

### Settings

- **Sending**: Delivery reports, the part counter, sending without Polish letters, messages to several people, the default SIM, quick responses for declined calls
- **MMS**: Automatic download, also while roaming, picture size and voice note quality
- **Appearance and notifications**: Name format, avatar colors, swipe actions; the system’s notification channels, conversations and bubbles, Copy code in notifications
- **Backup**: Settings, blocking rules, blocked numbers, conversation settings, drafts and scheduled messages, saved to a file you choose and restored from it, also on the first run
- **Language**: English or Polish, independent of the system language

## Permissions

The app has to be the default SMS app; the system grants these with that role.

- **SMS and MMS**: Reading, receiving and sending messages
- **Contacts** (read): Names and photos for numbers; nothing is written
- **Phone** (state): The SIMs, their numbers and the network’s state
- **Microphone**: Voice notes, only while you record one
- **Notifications**: New messages, failed ones, and full storage
- **Alarms** and **starting at boot**: Scheduled messages sent at their time, also after a restart
- No Internet permission

## Requirements

- Android 14 (API level 34) or higher

## Building

```bash
git clone https://git.hnet.sh/hkr/messages.git
cd messages
./gradlew :app:assembleDebug
```

Set the Android SDK path in `local.properties` (`sdk.dir=…`) first. Unit tests run with `./gradlew test`.

The repository also holds `:diag` (Messages diagnostics, `sh.hnet.messages.diag`), a separate tool that reads what the phone and its carrier offer for SMS and MMS. The diagnostics app is not released.

## Contributing

Development happens on [git.hnet.sh](https://git.hnet.sh/hkr/messages). The [GitHub repository](https://github.com/legal-hkr/messages) is a read-only mirror, updated on every push, and the place to report problems:

- **Issues**: Open them on [GitHub](https://github.com/legal-hkr/messages/issues), with the app version and your Android version
- **Pull requests**: Welcome on GitHub as well, but they can’t be merged there – accepted changes are applied on git.hnet.sh and reach the mirror from there, so the pull request itself ends up closed rather than merged

## Tech stack

- **Language**: Kotlin
- **Min SDK**: Android 14 (API 34), **target SDK**: API 37
- **UI**: Jetpack Compose with Material 3 Expressive
- **Data**: The system’s SMS and MMS storage, contacts and blocked numbers; Room for drafts, scheduled messages and per-conversation settings; DataStore for settings
- **MMS**: The system’s `MmsService` for the network, and a PDU codec ported from AOSP Messaging
- **Media**: [Media3](https://developer.android.com/media/media3) for videos and voice notes
- **Phone numbers**: [libphonenumber](https://github.com/google/libphonenumber) with its offline geocoder

## License

[GPL-3.0](https://www.gnu.org/licenses/gpl-3.0.en.html)

## Acknowledgments

- [Claude](https://claude.ai) by Anthropic – AI assistant that provided valuable support during the development process, helping with code implementation, architecture decisions, and documentation
