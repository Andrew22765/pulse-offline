# PULSE OFFLINE

Android-to-Android offline messenger prototype using Wi-Fi Direct. No internet or router is required for the local link.

## Current implementation
- Wi-Fi Direct peer discovery and one-to-one socket connection.
- Local username profile and SQLite cache of usernames learned from connected devices.
- Username lookup searches only the local cache. A person cannot be found until the devices have exchanged profiles locally at least once.
- Text messages and emoji shortcuts.
- Voice-note recording (AAC/M4A), transfer over the Wi-Fi Direct socket, and playback.
- Audio/video call request signaling UI only. Live audio/video calling is NOT implemented yet; it requires a real-time media layer (WebRTC) and negotiation/permissions. The current call buttons must not be mistaken for working calls.
- Sending a message while disconnected can initiate a Wi-Fi Direct connection to a nearby device whose username and device address were cached during an earlier successful connection. Android may still show a system connection prompt.

## Build APK with GitHub Actions
1. Upload the contents of this folder to a GitHub repository.
2. Open Actions and run `Build PULSE OFFLINE APK`, or push to `main`.
3. Download the `pulse-offline-debug-apk` artifact.

## Use
1. Install the same APK on both Android devices.
2. Enable Wi-Fi on both devices (internet can remain disconnected).
3. Give each device a unique username.
4. On one device tap Find devices, select the other device, then Connect. Accept the Wi-Fi Direct invitation on the other device if Android asks.
5. After the first local connection, each device caches the other's username for offline lookup. To send later, enter that username in the search field and type a message; if the cached device is currently nearby, the app attempts to reconnect automatically.

This is an early prototype, not a production-secure messenger. The socket protocol is not end-to-end encrypted, and large voice notes may exceed practical line-protocol limits. Do not use it for sensitive information.
