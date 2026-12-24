![Streammania](app/src/main/res/drawable-xhdpi/banner.png)

# Streammania

An Apple TV-style IPTV player for Fire TV, Android TV, Google TV and Android phones, using an Xtream Codes login.
It's one app: TVs get a layout made for the remote, and phones get a touch layout.

Streammania is a player only. It has no channels, movies or series of its own, so you need a login from an IPTV provider.

**Download:** https://github.com/Streammania/Streammania/releases/latest/download/Streammania.apk

## What it does

### Home
- **Top of Home** – choose what the banner shows: the clock and weather, your teams, what you were last watching, holiday movies, or let it pick or take turns
- **Clock backgrounds** – Christmas lights, New Year fireworks, autumn leaves, rain, snow and a night sky, by themselves or your choice
- **Rows** – Sport, Continue Watching, Coming Up on Your Channels, New Episodes, Trending Now, Because You Watched, Your Channels, My Movies, My Series and more. Put them in order or hide them in Settings → Home → Arrange Home
- **New episodes first** – shows with new episodes move to the front of My Series, Home's series rows and the Series tab

### Live TV
- **Guide** – a full programme grid, a week back and a week ahead. On TVs you can open it over the channel you're watching
- **Pause, rewind and catch-up** – on channels where your provider keeps recordings. Nothing is saved to the device
- **Reminders** – pick a future programme and choose Remind me. See them all on Home or in Settings → Reminders (they also show as notifications when the app is closed)
- **Pictures of what's on** – Home's channel rows show the film or show that's on now, when TMDB has it (needs your own free key, see below)
- **Live preview (TVs)** – the highlighted channel plays silently in a small window
- **Multi-view** – 2 or 4 channels at once, switching the sound between them. Each one uses one of your provider's connections
- **Your channels, your way** – put favourites in your own order and hide the ones you never watch

### Sport
- **My teams** – alerts for kick-offs, goals and full time while the app is open, plus scores and next games
- **Where's it on?** – pick a match and Streammania looks for the channel showing it
- **Live scores** – open them while watching, or pin one score to the corner of the screen

### Movies and series
- **Full pages** – plot, cast, trailers and More Like This. Cast photos and suggestions need your own free TMDB key (Settings → Account → Movie details)
- **Carry on where you left off** – resume points, ticks on what you've watched and the next episode by itself
- **One poster per movie** – HD, FHD and 4K copies are grouped together, and you choose which quality to play

### For the family
- **Profiles** – everyone gets their own favourites, history and look, with an optional 4-digit PIN
- **Kids profiles** – only the categories you tick, with a bedtime and a daily limit

### Phones and TVs together
- **Sign in from your phone** – scan the code on the TV and type your login on your phone
- **Play on TV** – send what you're watching to the TV and use your phone as the remote
- **Other TVs** – link two TVs and carry on from the same point on the other one

These work over your own Wi-Fi only, with Streammania open on the TV.

### Look
- Background colours, text size, artwork behind Home and a screensaver with the clock and weather

## Install

**Fire TV Stick**
1. Install **Downloader** (by AFTVnews) from the Amazon Appstore.
2. Go to **Settings → My Fire TV → Developer options → Install unknown apps** and turn on **Downloader**.
   If you can't see Developer options, go to **Settings → My Fire TV → About** and press OK on the device name 7 times.
3. Open Downloader, enter the download link above and choose **Install**.

**Google TV and Android TV**
1. Install **Downloader** (by AFTVnews) from the Play Store.
2. Go to **Settings → Apps → Security & restrictions → Unknown sources** and turn on **Downloader**.
3. Open Downloader, enter the download link above and choose **Install**.

**Android phone**
1. Open the download link in your phone's browser.
2. Open the file, and allow your browser to install apps when Android asks.

Then open Streammania and sign in with your provider's server address, username and password.

**Updates:** the app tells you when there's a new version and installs it for you, or use **Settings → Help & updates**. Your login, profiles and favourites are kept.

## Remote control

| Where | Button | What it does |
|---|---|---|
| Anywhere | OK | Select |
| Home, Live TV, Movies, Series, Favourites and Search | Hold OK | A small menu: watch, open, mark as watched, add or remove |
| Watching live TV | Hold OK | Add to or remove from favourites |
| Anywhere | Back | Up to the menu, then out of the app |
| Live TV | ▲ ▼ or CH+ / CH− | Change channel |
| Live TV | OK | Controls |
| Live TV | ◀ | Channel list |
| Live TV | ▶ | Live scores |
| Live TV | ☰ or Guide | TV guide |
| Live TV | ⏯ | Pause, where the channel allows it |
| Live TV | ⏪ | Rewind where the channel allows it, otherwise the previous channel |
| Live TV | 0–9 | Go to a channel number |
| Movies and episodes | OK | Pause or play |
| Movies and episodes | ◀ ▶ | Skip back or forward |
| Movies and episodes | ▼ | Options, such as sound and subtitles |

On a phone, swipe up or down on live TV to change channel, tap for the controls, double-tap the sides to skip, and press and hold anything for a small menu.

## If something won't play

Open **Settings → Help & updates** and try these in order:
1. **Stream format**
2. **Player identity**
3. **Video player**, to play in VLC or another app instead

For smoother motion on a TV, turn on **Match frame rate** in **Settings → Playing**. On a Fire TV, also turn on **Match Original Frame Rate** in the Fire TV's own display settings, if yours has it.

## Your privacy

- Your login is kept on your device and is only sent to your provider. It isn't in this repository.
- There are no accounts, adverts or tracking.
- Besides your provider, the app gets scores from ESPN, weather from Open-Meteo, updates from GitHub and, if you add a key, movie details from TMDB.

## For developers

Kotlin, Jetpack Compose and Media3. Every code change on `main` builds a new APK and publishes it as the latest release (see the **Actions** tab). Builds are signed with a key held in GitHub's secrets, which isn't in the code.
