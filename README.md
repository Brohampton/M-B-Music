# Drive Music

One Google Drive music folder, two apps that play the same songs:

| | Samsung (Android app) | iPhone (web app) |
|---|---|---|
| Plays | Only songs from the Google Drive folder | Only songs from the Google Drive folder |
| Sync | Automatic in the background (Wi-Fi), or "Sync now" | When the app is opened, or "Sync now" |
| Screen off / lock screen / earbud buttons | ✓ | ✓ |
| Playlists (reorder, per-playlist shuffle/repeat), tags, sort & filter, artist sections, search, sleep timer | ✓ | ✓ |
| Share playlists with each other (one by one, or automatically) | ✓ | ✓ |
| Lives in | `app/` (built by GitHub Actions → Releases) | `docs/` (served by GitHub Pages) |

Earbud and headphone buttons: tap = play/pause, double-tap = next, triple-tap = previous.

---

## Part 1 – Samsung app

If you already installed **Drive Music Sync** and connected Google Drive, just install the newest APK from **Releases**.
It updates the app in place and keeps your sync settings. The app is now called **Drive Music** and opens to the player.
The sync screen is the ⟳ button at the top right.

First-time setup is the same as before: Google Cloud project, Android client, secrets, then **Actions → Run workflow**.

### New in this version: Google needs one more permission
The apps can now share playlists, which means writing small playlist files into your Drive folder. Do this once:
1. **Google Cloud → Google Auth Platform → Data Access → Add or remove scopes** → tick `.../auth/drive` (the plain
   "See, edit, create and delete all of your Google Drive files" scope) → **Update → Save**.
   You can untick `drive.readonly`.
2. On your Samsung, open Drive Music → ⟳ → **Connect Google Drive** again and allow access.
   The apps only write inside the "Drive Music Playlists" folder they create next to your songs.

## Part 2 – iPhone web app (one-time setup, done by you on your computer)

### 2a. Make the repo public and turn on GitHub Pages
GitHub Pages only works on public repos with a free account. Making the repo public is safe: your signing key is stored in
**Secrets**, which are never visible, and it isn't in the files.

1. Repo → **Settings → General** → scroll to the bottom → **Change repository visibility → Public**.
2. Repo → **Settings → Pages** → Source: **Deploy from a branch** → Branch **main**, folder **/docs** → **Save**.
3. After about a minute, the page shows your site address, something like
   `https://brohampton.github.io/drive-music-sync-app/`. Copy it.

### 2b. Add a "Web" sign-in client in Google Cloud
Use the same Google Cloud project as before:
1. **Google Auth Platform → Clients → Create client** → Application type **Web application** → name it `Drive Music web`.
2. **Authorized JavaScript origins** → *Add URI* → `https://brohampton.github.io` (no slash or folder at the end).
3. **Authorized redirect URIs** → *Add URI* → your full site address from 2a, **with the slash at the end**,
   e.g. `https://brohampton.github.io/drive-music-sync-app/`.
4. **Create**, then copy the **Client ID** (ends in `.apps.googleusercontent.com`).
5. On GitHub, open `docs/config.js` → pencil ✏️ → paste the Client ID between the quotes → **Commit changes**.

### 2c. Invite your friend (inside the app)
On your Samsung: **Playlists → Sharing → Invite a friend** → type your friend's Gmail → **Invite**.
That gives them view access to your music folder and lets their app share playlists back.
You don't have to change anything in Google Drive yourself.

## Part 3 – Your friend's iPhone

1. Open your site address in **Safari** (it has to be Safari).
2. Tap **Share** (the square with the arrow) → **Add to Home Screen** → **Add**.
3. Open **Drive Music** from the home-screen icon, not from Safari.
4. Tap ⟳ → **Sign in with Google** → choose the Gmail you shared the folder with.
   When Google says *"Google hasn't verified this app"*, tap **Advanced → Go to Drive Music**, then allow access.
5. Under **Shared with me**, tap **Music Sync** → **Sync this folder**.
   **Keep the app open until the first sync finishes.** iPhones pause web apps that are in the background.
6. Done. The songs play with no internet, keep playing with the screen locked, and work with the lock screen,
   Control Center and AirPods controls.

New songs download automatically whenever the app is opened or brought back on screen. Songs in playlists come first,
3 download at a time, failed downloads are retried, and an interrupted sync picks up where it left off.
**Sync now** (⟳) and **Sync songs & playlists now** (Sharing) do the same thing on demand. Google may ask the friend to tap their account again, because
web sign-ins only last about an hour. That takes one tap.

**iPhone notes:** iPhones can't play `.ogg` or `.wma` files. MP3, M4A/AAC, WAV and FLAC are fine. The equalizer (coming later)
is Samsung-only, because routing audio through an equalizer stops screen-off playback on iPhone.

---

## Playlists, tags and sharing
- **Reorder songs in a playlist:** open it, tap **Edit order**, then ⤒ (move to top) or ↑ ↓.
- **Reorder playlists:** Playlists tab → **Edit order**. You can delete playlists there too, or from inside a playlist.
- **Shuffle / repeat per playlist:** the toggles under the playlist title. They're remembered for that playlist.
- **Tags:** tap ⋮ (Samsung) or ⋯ (iPhone) on any song → tap a tag, or **+ New tag**. To tag many songs at once:
  **Tags** tab → open a tag → **+ Tag songs** (filter by artist, **Select all shown**).
  Filter by tag and change the sort (Title, Artist, Album, Recently added) on the Songs tab and inside playlists.
- **Share a playlist:** open it → **Share**. Your friend sees it under **From <your name>** in their Playlists tab and taps **Add**.
- **Automatic:** Playlists → **Sharing** → turn on **Share all my playlists**, and/or **Automatically add their playlists**
  for your friend. Auto-added playlists stay exactly like your friend's version, and update when they change it.
  To edit one, tap **Make my own copy**.
- Only songs in the shared Drive folder can be shared. Songs that are only on your Samsung are left out.
- Shared playlists update every time either app syncs.

## Automatic sorting
- **Languages** tab: songs grouped by language, worked out from the letters in the title and artist
  (Cyrillic = Russian, ə = Azerbaijani, ñ = Spanish, and so on).
- **Genres** tab: uses the genre stored in the song file if there is one. Otherwise it looks up the artist's genre in
  Apple's free public music catalog, once per artist, in the background. Genres are tidied into groups like Hip-Hop & Rap,
  Pop, R&B & Soul, Rock and Latin. **❤️ Love songs** is found from words in the title (love, heart, любовь, amor…).
- Sort any list by **Genre** or **Language** from the sort button too.

## Importing songs already on a phone (removed)
The apps now only play songs from the Drive folder, so this was removed. Put songs in the Drive folder instead.
The old notes below are kept for reference only.
In the web app, tap **Import** on the Songs tab (or ⟳ → **Import songs from this phone**), then pick music files.
You can select many at once. They're copied into the app so they play offline.
- Turn on **Also add them to the shared Drive folder** to upload them to Drive too. Then they reach your other
  devices and can be included in shared playlists. This only works for the folder owner, or anyone you gave edit access.
- Songs imported only to the phone show in the **Imported** folder. They can be removed with ⋯ → **Remove from this phone**,
  and they're left out of shared playlists, because your friend doesn't have them.
- The Samsung app doesn't need this, because it already plays every song on the phone.

## Adding music
Put songs in the **Music Sync** folder (Google Drive for desktop on your PC, or drive.google.com). Subfolders are fine.
- Your Samsung picks them up automatically on Wi-Fi.
- Your friend gets them the next time they open the app and sync.
- If you remove a song from the folder, each phone **asks** before deleting its copy.

Artists are detected from each song's info. Featured artists count too ("feat.", "ft.", "with"), and if a file has no
artist info, names like `Pop Smoke - Dior.mp3` are read as artist and title.

## Troubleshooting
| What you see | Fix |
|---|---|
| Samsung: "Couldn't connect… 10:" | The package name or SHA-1 in the **Android** client doesn't match the signing key text file. |
| iPhone: "Error 400: redirect_uri_mismatch" | The redirect URI in the **Web** client must be exactly the site address, with the slash at the end. |
| iPhone: "Setup needed… Client ID" | Paste the Web Client ID into `docs/config.js` (2b, step 5). |
| iPhone: no folders under "Shared with me" | The friend signed in with a different Gmail than the one you invited (2c). |
| "Playlist sharing isn't set up for this folder yet" | The folder owner (you) needs to open **Playlists → Sharing** once, or invite the friend. |
| Error 403 "insufficient permissions" when sharing | Add the `.../auth/drive` scope in Data Access, then reconnect Google Drive. |
| "Google Drive error 403 … accessNotConfigured" | Turn on the Google Drive API in the Cloud project. |
| Build fails on GitHub | Open the failed run, copy the red error lines, and send them to Claude. |
