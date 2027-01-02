<div align="center">

# FireSky

**A calm, ad-free home screen (launcher) for Amazon Fire TV, with the real night sky behind it.**

[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Fire OS 7 | 8](https://img.shields.io/badge/Fire%20OS-7%20%7C%208-FF9900)](#compatibility)
[![Kotlin + Jetpack Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)](app/src/main/java/com/firesky/launcher)
[![Vibe coded with Claude](https://img.shields.io/badge/vibe%20coded%20with-Claude-D97757)](https://claude.com/claude-code)

![FireSky home screen at night, with the real stars behind it](docs/screenshots/home-night.jpg)

</div>

FireSky replaces the Fire TV home screen with a quiet one: your apps, what you were watching, what's new on the services you use, and the weather. Behind it is the real sky over your home: the stars, moon and planets where they actually are, the space station passing overhead, meteor showers, the northern lights during strong storms, live clouds moving with the wind, and lightning when there's a thunderstorm.

No ads, no sponsored rows, no account. It learns your habits on the TV and keeps them there.

> [!NOTE]
> **Vibe coded with Claude.** FireSky was built in conversation with [Claude Code](https://claude.com/claude-code) and tested on a real Fire TV.

## Contents

- [Features](#features)
- [Screenshots](#screenshots)
- [Compatibility](#compatibility)
- [Install](#install)
- [Settings](#settings)
- [Usage](#usage)
- [Updates](#updates)
- [Uninstall](#uninstall)
- [Build it yourself](#build-it-yourself)
- [Privacy](#privacy)
- [How it works](#how-it-works)
- [Troubleshooting](#troubleshooting)
- [Contributing](#contributing)
- [Acknowledgements](#acknowledgements)
- [License](#license)

## Features

- **The real sky** for your location, computed on the TV: stars, moon and planets, space station passes, meteor showers, the northern lights, and live clouds.
- **A place under it:** mountains, a lake or coast, a city on its river whose windows light up after dark, plains or a forest by a lake, islands, or a sea of sand dunes; or shuffle them, each app a new one every morning. Each app gets its own version of the place, and water reflects the real sky. Or choose **space**: no ground at all, just the real stars, the Milky Way, constellations and galaxies, in the app's colour.
- **Continue watching** from Netflix, Kodi or any app that reports playback. When the app shares the duration, you can see how much is left and when you'd finish. FireSky can remember several titles across apps for up to seven days. When all the player provides is an app and position, its shortcut lasts up to 12 hours. Some players, including versions of Apple TV, may provide too little information to identify or reopen a particular episode.
- **OK for info, Play/Pause to watch.** On Home and in Finish by, OK shows what FireSky knows about a title, even while details load. Play/Pause takes you straight to the service. **Resume on** uses a link for a title in progress or a Kodi bookmark. **Play on** starts a Kodi film you haven’t begun, **View on** opens the title and **Open** starts the app. The app decides whether playback starts straight away. If the app fails to open, you can retry from the same spot.
- **Learn how to use FireSky.** At the first tile, press **Left** when the invitation appears to see a one-screen remote guide. Press **Back** on the invitation to dismiss it, or **OK** on **Done** in the guide. Either choice hides the invitation permanently on this TV. You can always reopen the guide in **FireSky settings**.
- **Quick choices.** Up to two shortcuts for what you might watch next appear alongside new episodes and a featured suggestion. More holds other unfinished titles. After two viewing days of being passed over, a title moves behind other choices. After three, it steps aside. New progress brings it back. When there's more to browse, press **Right** on the suggestion to see the rest, then **Back** to return to the short row. Highlight a film to see when it would end, or a show for the typical episode length, when known.
- **Finish by…** Hold **OK** on a film or show and choose when you'd like to finish. FireSky shows one match with its estimated end time, up to two genres, a short synopsis and a thumbnail when available. The sky previews the end of the title. The clock still shows the time now.
- **Save for later.** Press **OK** on a suggested film or show, then choose the bookmark. Look for the gold bookmark on Home. Press **Right** at **More** to find your saves before other suggestions. When there's nothing else to suggest, the latest save can be the featured title.
- **Not tonight.** Set a suggestion or unfinished title aside until 4 a.m. local time without teaching FireSky you disliked it. Press **Back** while the message is up to undo.
- **Usually now** puts a familiar app first if you use it around this hour on at least three different days and spend twice as long there as in the next app. A title you're watching in that app comes first if it has one. A familiar app can also appear beside your unfinished film. Only a strong habit can lead the brief. This stays on the TV and needs usage access.
- **New on your apps:** new and trending films and shows on the services you have installed, plus new episodes and seasons of what you watch. Optional; needs a free TMDB key.
- **Picks from what you watch.** FireSky learns from what you finish, watch again or give up on. Each pick gives a reason, like the next film in a series you've started or a director you like. There's also a pick for the weather and a wild card each week. A suggestion you pass over three days running steps aside for a few weeks. Choose **Not interested** from the tile menu to remove a suggestion. If you've already watched it, open its info page and choose **Seen it**, then **Liked it** or **Didn't like it**. FireSky uses your answer to improve its picks. Your history stays on the TV. Your ratings matter most, and saving a title gives it a small boost. FireSky recognises titles in their original scripts and learns from languages you return to. Country of origin gives a smaller boost. Your streaming country still determines which services carry a title.
- **Title pages:** the title's own logo, standing in the place its story is set (a film at sea on water, one in New York in the city), with the plot, year, rating, running time, genres, cast and TMDB score, and buttons to play it or watch its trailer in YouTube.
- **Music:** while music plays on the TV, a Now playing card leads the row with the cover, the song and the artist. Select it, or leave the screen alone, and the song shows large, the whole scene takes the cover's colours, and OK opens the music app. The TV stays awake while you listen.
- **Weather:** now, the next 12 hours and the week, with a heads-up when rain is coming. Also wind and gusts, humidity, UV, air quality, the length of the day (or the moon's phase at night), and what's worth looking for in tonight's sky: planets, the space station, meteors, the northern lights. Select the temperature in the top corner. No API key needed.
- **Your dock, your order.** Choose the apps and their order. The glass dock scrolls to keep the selected app in view. A white outline follows the remote and turns gold when you’re moving a tile. Amazon's built-in extras stay out of the way.
- **Instant Home.** Press Home or wake with the remote to see FireSky. When the TV identifies a console, cast or voice app launch as the source, it gets the screen straight away.
- **HDMI tiles.** On a TV with Fire TV built in, press **OK** to switch to a named HDMI-CEC source such as an Xbox, Switch, PlayStation, cable box or Blu-ray player. FireSky shows one tile per port and skips audio systems. On and Standby appear only when a PlayStation reports its state. Hold **OK** to move or hide a tile. Reset the dock to restore hidden inputs, or turn the PlayStation tile back on in FireSky settings.
- **While you watch** — hold **≡** in any app for the time, the weather and your apps. Move along the dock to see more apps. If the current player isn't pinned, **Return** is selected so OK just closes the overlay. A clock shows when you pause, and a quiet note when the space station is about to pass over or rain is near.
- **Morning and evening brief.** The first time you wake to FireSky each day and again after sunset, see the date, the weather, the light and tonight's sky. OK takes the action shown on the button, the same pick that leads Home. A PlayStation that says it's on comes first, then your usual app at this hour, then your most recent unfinished title. When a service only offers its title page or app, the button says so. **Back**, or any other key, takes you to Home.
- **Idle mode:** after three minutes untouched, the time and date appear above the landscape. One press brings back the same selection. You might catch lightning in a thunderstorm, a hot-air balloon on a calm morning, birds at dusk, a kite on a windy afternoon, a sailboat on the water, a lit train across the plains at night or fireworks at New Year.

## Screenshots

![Finish by showing a film, its genres, synopsis, thumbnail and estimated end time](docs/screenshots/finish-by.jpg)

*Finish by in a Compose test with a sample film, title art and FireSky’s painted night sky. [See an episode in progress](docs/screenshots/finish-by-episode.jpg).*

![Continue watching with shortcuts for Info, Resume on Orchard and Options](docs/screenshots/tonight.jpg)

*Home, the [remote guide](docs/screenshots/remote-guide.jpg) and the [idle clock](docs/screenshots/idle-clock.jpg) in a Compose test with sample apps, titles and artwork, using FireSky's painted backdrop. The TV captures below show the earlier dock and longer row.*

| | |
|---|---|
| ![A pick, saying why it's there](docs/screenshots/home-day.jpg) | ![A new film on one of your apps](docs/screenshots/new-on-your-apps.jpg) |
| Picks from what you watch, each saying why | New and trending on your services |
| ![A title page, with the title's own logo in the desert it's set in](docs/screenshots/title-page.jpg) | ![The evening brief](docs/screenshots/brief.jpg) |
| A title's page: its own logo, standing where its story is set | The evening brief, there until you're done |
| ![Music playing, first in the row](docs/screenshots/music.jpg) | ![Music playing on the idle screen](docs/screenshots/music-idle.jpg) |
| Music playing, first in the row | Left alone, the song large and the scene in its colours |
| ![The weather panel](docs/screenshots/weather.jpg) | ![All apps](docs/screenshots/all-apps.jpg) |
| Weather, from the temperature in the corner | All apps, without the clutter |
| ![The northern lights during a strong storm](docs/screenshots/northern-lights.jpg) | ![Space: the real stars and the Milky Way, with no land](docs/screenshots/place-space.jpg) |
| The northern lights (shown during a simulated Kp 9 storm) | Space: the real stars and the Milky Way, in the app's colour |
| ![Water at sunset](docs/screenshots/place-water.jpg) | ![Islands](docs/screenshots/place-islands.jpg) |
| Water at sunset, reflecting the real sky | Islands |
| ![A desert of dunes](docs/screenshots/place-desert.jpg) | ![A forest by a lake](docs/screenshots/place-forest.jpg) |
| A desert of dunes | A forest by a lake |

## Compatibility

| Device | Supported |
|---|---|
| Fire TV devices on **Fire OS 7 or 8** (Android 9 or 11) | ✅ Tested on a Fire TV smart TV running Fire OS 7. Sticks and Cubes on these versions should work but haven't been tested yet; reports welcome. |
| Fire OS 5 or 6 | ❌ Needs Android 8 or later |
| Vega OS devices, such as the Fire TV Stick 4K Select | ❌ Can't run Android apps |
| Google TV and other Android TV devices | ❌ Not yet: Home button handling is specific to Fire OS |

HDMI switching needs a TV with Fire TV built in. Sticks and cubes without HDMI inputs show no input tiles.

## Install

FireSky isn't on the Appstore. It's installed from a computer on the same network as the TV, once. After that, everything happens on the TV, and FireSky updates itself.

**You'll need** a Fire TV on Fire OS 7 or 8 (see [Compatibility](#compatibility)) and a Mac or Linux computer on the same Wi-Fi. No developer tools: the setup downloads what it needs.

1. **On the TV, turn on ADB debugging.**
   1. Go to **Settings > My Fire TV > About** and select the TV's name 7 times, until it says you're a developer.
   2. Go to **Settings > My Fire TV > Developer options** and turn on **ADB debugging**.
   3. Note the TV's IP address under **Settings > My Fire TV > About > Network**.

2. **On the computer, run:**

   ```bash
   curl -fsSL https://raw.githubusercontent.com/jeffersonaaron25/firesky-launcher/main/setup.sh | bash
   ```

   It asks for the TV's address, downloads Android's `adb` tool from Google and the latest FireSky from this repository, installs it, and switches on what it needs.

3. **On the TV, choose "Always allow from this computer"** when it asks about USB debugging.

4. **Press Home.**

> [!NOTE]
> **Why a computer?** Fire TV lets an app take over the Home button, and see what's playing, only after a one-time step over ADB. There's no switch for it in the TV's own settings.

> [!TIP]
> If you use another launcher or Home-button app (Projectivy, Wolf Launcher, Home on Fire, Button Mapper), turn off its Home button handling so they don't compete.

### With the Downloader app

You can also put FireSky on the TV with the [Downloader](https://www.aftvnews.com/downloader/) app (install it from the Amazon Appstore). Type this code into its address box:

```text
8066275
```

The code always gives you the latest release. It's short for this address, which works too:

```text
https://github.com/jeffersonaaron25/firesky-launcher/releases/latest/download/FireSky.apk
```

Open FireSky from your apps. Until the computer step above has been done once, Home still goes to Amazon's home screen, and FireSky's first card shows how to finish.

### With a coding agent

Give your coding agent (such as Claude Code) this prompt:

```text
Set up FireSky on my Fire TV by following https://github.com/jeffersonaaron25/firesky-launcher/blob/main/skills/setup-firesky/SKILL.md
```

It checks the TV, walks you through turning on ADB, and runs the setup for you. The steps are in [skills/setup-firesky/SKILL.md](skills/setup-firesky/SKILL.md).

## Settings

FireSky's settings are on the TV: hold **OK** on the **Settings** tile (or press **Menu** on it) and choose **FireSky settings**.

| Setting | What it does |
|---|---|
| Place | The land under the sky: Mountains, Water, City, Plains, Islands, Desert or Forest, or Space with no land at all; or shuffled among the landscapes, each app its own new one every morning, or one for all a day. Shuffling never picks space |
| Motion | Gentle lifts the selected tile and lets the sky move between presses. Off keeps the white outline without the lift and stops the gentle background motion while browsing |
| App colours | On lets the sky pick up a little colour from a selected app or poster once you stop on it. Off keeps the natural light of the day. Music still uses its cover colours on the idle screen |
| Temperature, Wind, Clock | °C or °F, mph or km/h, 12 or 24-hour. Auto follows the TV |
| Streaming country | Where your subscriptions are, for New and Trending. Auto follows the TV |
| PlayStation tile | Only when the TV sees a PlayStation, always in the dock on a given HDMI port, or off |
| While you watch | The glance when you hold **≡** in another app, the pause clock and the notes. Can be just the glance, or off |
| Phone | Off until you pair. Press OK for a one-use code and the list of paired phones. Select a phone and press OK to remove it |
| New and Trending | Scan the QR code with your phone and paste a free TMDB key there. No typing on the remote |
| Morning brief | On or off: the brief on the day's first wake and the first after sunset |
| Home button | Whether Home opens FireSky, and how to set it up if not |
| Hidden apps | Brings back apps hidden from All apps |
| Version | Installs a downloaded update, or looks for one |

To arrange the dock, hold **OK** on a tile to move or hide it.

### Connect your phone

Your phone must be on the same home network as this TV. Mobile data and guest Wi-Fi won't work.

On the TV, press **Up** to the temperature in the corner, **Left** to the phone icon and **OK**, or open **FireSky settings → Phone**. Scan the code while it is showing. Pair only phones you trust. Each code connects one phone. Closing the panel cancels an unused code. Select **Show a new code** for another phone. Select a phone on the TV to remove it.

After pairing, tap **Show me** under **Keep FireSky on your home screen** and follow the steps for your browser. **Not now** leaves a small shortcut button in the header. Opening the paired icon hides both reminders when the browser can recognise it. If the reminder stays, tap **I’ve added it** in the instructions. If a browser inside another app can’t add icons, copy the private link into your usual browser. **Don’t share the icon or link.** Both contain the key to this TV. This icon works at home, on the same network as your TV.

If the page is already open, it retries while visible and keeps your search. If the TV is asleep, tap **Wake TV**. If the TV doesn’t answer, check that it’s on, join its home network and turn off any VPN. If an iPhone browser asked for local network access, check **Settings → Privacy & Security → Local Network**. After a minute, if everything looks right, the TV’s address may have changed. Scan a new code in **Phone** and replace the old icon. If the phone was removed, it needs a new code. Away from home the page itself can’t load, so you’ll see the browser’s own error.

Type a film or show on your phone. The TV looks up matches and small posters through TMDB, checks services in your region and looks for direct links through Wikidata. **Open on TV** goes to a title when the service supports it. **Open Netflix**, for example, opens the app. Availability is an estimate from JustWatch via TMDB and may need a subscription. Titles you can only rent or buy say so. As you type, tap the YouTube icon below the search box to send your query straight to YouTube. Any other streaming app that takes a search from outside appears there too. This works without a TMDB key.

To type into an app you’re using, open its search on the TV. Leave the paired page open with the regular search box empty. If FireSky can fill the app’s search box, its icon and a **Type in …** box appear by themselves, even while the TV’s own keyboard is open. Type your query and tap **→** to replace the text on the TV. Use the remote to submit if needed. Tap **×** to dismiss the box. This works in Sun NXT, and in streaming apps with a standard Android search box. Netflix, Prime Video, Hulu, Apple TV and Paramount+ draw their own search screens, which FireSky can’t fill. Never enter passwords or payment details here.

**After updating from 1.17 or earlier, restart the TV once** to type into apps from your phone. Until then Fire TV keeps the access FireSky had before. Everything else works straight away.

The first few dock apps appear below the empty search box. Tap an icon to open the app on your TV. **Apps** works without a TMDB key. It lists dock apps first, then the rest of All apps and your HDMI sources. Apps hidden from All apps stay hidden.

**For you** shows Home suggestions with a picture and why they fit. On any title, tap **Info** for the description, cast, running time and a trailer on TV when available. On a title there or in Search, choose **•••** for **Save for later**, **Seen it** or **Not interested**. You can undo **Not interested** immediately in the confirmation message or later in **Library**. If you’re just getting started, search for a few favourites and mark them as liked.

Choose **Less of this** beside a reason in **For you** to see fewer suggestions for that reason. To bring it back, tap **Showing less of** and choose **Undo**. This choice applies to the household. It leaves your saved titles and ratings alone, and the same title can still appear for another reason.

**Library** lets you open or remove **Saved** titles, undo **Not interested**, and change or remove your own ratings in **Rated**. Removing a rating lets FireSky use what it observed on the TV again. An unavailable title can still be saved on the phone. Only titles with an available app can open on TV. Older hidden titles may show a film or show number until TMDB can supply a name.

### Getting a TMDB API key

The page your phone opens from the QR code walks through this too.

1. [Create a free TMDB account](https://www.themoviedb.org/signup) and confirm your email.
2. Open [Settings > API](https://www.themoviedb.org/settings/api), choose **Create**, then **Developer**, and fill in the short form. Personal use is fine.
3. Copy the **API Key** (not the longer "API Read Access Token").

## Usage

| Button | Action |
|---|---|
| **OK** | See info for a film or show. On the info page, choose the highlighted action. On an app tile or an unnamed resume card, open the app |
| **Left / Back** when the guide invitation appears | Open the guide or dismiss the invitation. Inside the guide, **Back** closes it without marking it done |
| **Right** on the featured suggestion when **More** appears | Reveal the rest of the row and select the next suggestion |
| **Left / Right** in Finish by | Change the finish time in 15-minute steps. Keep the same title if it still fits |
| **Up / Down** in Finish by | See the previous or next match. The counter shows your place when several titles fit. Moving past either end wraps around |
| **Seen it** on the info page | Choose **Liked it** or **Didn't like it**. **Back** returns to **Seen it** without recording an answer. **Play/Pause** still plays the title |
| **OK / Back** in Finish by | See info for the match or try a later time if offered. **Back** goes from info to the same time and match, then back to Home |
| **Hold OK** or **Menu (☰)** | Choose **Finish by…**, **Not tonight** or **Not interested** on a suggestion. Use **Not tonight** on an unfinished title or **Hide this** on Continue and new episodes. On Settings, choose FireSky settings or Amazon home |
| **Play/Pause** | Play or resume the highlighted title from Home, Finish by or info. Some services open the title page or app instead. From the dock, continue the first unfinished title in the row. On the music card, control the music |
| **Up** to the temperature in the corner, then **OK** | Weather |
| **Left** from the temperature to the phone, then **OK** | Connect or remove a phone. The icon is dim until one is paired, and has a green dot while a phone has FireSky's page open |
| **Home** | Return to FireSky, on the tile you left from. Press again for the first card |
| **Hold ≡** in another app | The time, the weather and your apps over what's playing |
| **Back** | Close All apps, the weather, a title page or the settings. On Home, fold the longer row back up |

When you return from a show, FireSky keeps it selected as your progress updates. If a suggestion becomes a Continue card, FireSky follows it when it can match the show and service. Once you move the selection, it stays with your choice.

**How your picks work.** FireSky uses your likes and dislikes, saves, and what supported apps report even when you start a film or show inside the app. Finishing counts in its favour. A partial watch only counts against a title after two weeks away, with most of the effect on its themes. FireSky needs a title and usable progress from the app. Some players share neither.

Picks favour distinctive things several favourites have in common. FireSky looks for variety among close matches and gives more weight to scores with more votes. The day's picks stay where they are until the next viewing day, apart from the one for the weather, which follows the sky outside. Your choices can change the row sooner.

Suggestions include Disney+, Peacock and Paramount+ where available. Disney+ and Peacock can open a title directly when Wikidata has an ID. Paramount+ opens the app. Availability varies by country and subscription.

**Your saved titles.** Saves stay on this TV when the suggestions change. Opening an app keeps the bookmark. To remove it, choose **Unsave** on the info page. Marking a title as seen or choosing **Not interested** also removes it. **Not tonight** only sets it aside until 4 a.m. FireSky keeps the original service with the bookmark. If you hide or uninstall that app, its saves stay out of sight until the app returns.

**How Finish by chooses.** FireSky looks on the TV for titles with a known running time. It tries what you're partway through first, then new episodes, saved films and other suggestions. A new episode needs its own length. A typical episode length or a progress report that only names an app isn't enough. Named titles with progress and duration work without a TMDB key. Films and new episodes from TMDB use details FireSky already has. Finish by uses artwork already on your TV. If a title appears in plain text, it stays that way while you read. Its logo may be ready the next time you come back. A new episode gets a sky illustration and its episode number. Press **OK** to see the series description and artwork when available. Episodes already in progress can still show a picture and series description.

The estimate leaves three minutes to get started. Ads, pauses and time spent in an app can change when you finish. If nothing fits, **OK** can try a later time. You'll see the new choice before anything opens. **Back** leaves the time choice behind.

The Settings tile opens Fire TV's own settings. Press **Back** or **Home** to come back.

## Updates

FireSky checks this repository for a new release a few times a day and downloads it in the background. An **Update** card appears at the front of the row and lists what the update brings while it's selected. Press **OK** and confirm, and FireSky opens again as the new version.

To check now: **FireSky settings > Version**.

## Uninstall

Run this on the computer you set it up from (the TV goes back to Amazon's home screen):

```bash
~/.firesky/platform-tools/adb uninstall com.firesky.launcher
```

If that computer already had `adb`, use `adb uninstall com.firesky.launcher`.

## Build it yourself

For working on FireSky. You'll need [JDK 17](https://adoptium.net/temurin/releases/?version=17) and the [Android SDK](https://developer.android.com/studio).

```bash
git clone https://github.com/jeffersonaaron25/firesky-launcher.git
cd firesky-launcher
cp local.properties.example local.properties
```

Set `tv=` and, if Android Studio hasn't added it, `sdk.dir=` in `local.properties`. Then build, install and set up in one go:

```bash
./install.sh
```

`local.properties` can also hold defaults for your own builds: a TMDB key, dock and hidden apps, units and so on (see `local.properties.example`). Builds of your own don't update themselves; releases are built and signed by the release workflow when a version tag is pushed. Releases go up the middle number (`v1.2.0`, `v1.3.0`); the last number is for test builds between releases, built with `-Pfiresky.version=1.2.1` and so on. A release needs its points in [`CHANGELOG.md`](CHANGELOG.md): the TV shows the first three on the update card.

The phone protocol tests in `./gradlew testDebugUnitTest` use Node.js 18 or newer for the bundled JavaScript. With Playwright and Chromium installed, `node tools/test-phone-page.cjs` checks the mobile page with simulated replies. To also exercise two tabs against the local Android test server, run `FIRESKY_BROWSER_TEST=1 ./gradlew testDebugUnitTest --tests "*PhoneLinkTest"` with `CHROMIUM` set to the browser executable. These tests use no TV.

## Privacy

FireSky has no account, analytics or cloud server. Your viewing history stays on the TV. The TV contacts these services directly:

| Service | Used for |
|---|---|
| [GeoJS](https://www.geojs.io) or [ipwho.is](https://ipwho.is) | Your approximate location from your IP address, once a week. Only the city-level result is kept. |
| [Open-Meteo](https://open-meteo.com) | Weather and air quality for that location |
| [TMDB](https://www.themoviedb.org) and [Wikidata](https://www.wikidata.org) | Titles, artwork, logos and keywords, and links to them in your apps (with your own TMDB key). For picks, FireSky looks up titles by name and requests matches using public title, person, keyword and provider IDs, original language codes and your streaming region. Ratings, progress and learned weights stay on the TV. |
| [NOAA SWPC](https://www.swpc.noaa.gov) | Northern lights forecast |
| [CelesTrak](https://celestrak.org) | The space station's orbit |
| [GitHub](https://github.com/jeffersonaaron25/firesky-launcher/releases) | New releases of FireSky |

**Phone is optional.** The Home button service listens on the TV’s private Wi-Fi or Ethernet address on port 48116 only while the code is showing or at least one phone is paired. It works while other apps are open. Do not forward this port. Each code contains a fresh 256-bit secret in the address fragment. The browser removes it from the address bar, except while you're adding the page to your home screen, because the icon needs it. It remembers the secret locally and uses AES-256-GCM for requests and replies. The TV remembers which requests it has accepted across restarts. Remove the last phone and close the panel to turn the listener off. The page contacts only the TV. The regular title search uses TMDB when configured. Tapping an app icon below a query also sends it to that app. The separate **Type in …** field sends your text only to the chosen TV app when you tap the arrow. It bypasses TMDB. The TMDB key stays on the TV.

**Typing on the TV.** The existing Home button accessibility service requests access to window content so it can identify a focused search field. The paired page checks automatically every three seconds while visible. The TV reuses its last answer while focus is unchanged for up to a minute. FireSky checks which streaming app the selected field is in, then the field’s type and its search label or ID. In Sun NXT, where the remote can’t select the search box, it asks for that box by its ID. It doesn’t read back the current value, send screen contents to your phone or save your search text. Changing focus invalidates the offer. FireSky skips password fields, numeric fields and fields it cannot identify as search.

Everyone with a paired browser can wake the TV, open visible apps and inputs, see recommendations, and view or change the household’s saves, hidden suggestions, reduced reasons and explicit ratings. The page has no viewing history or logs. Explanations omit the names of previously watched titles. Removing a phone blocks its next request.

**Use only a trusted home network.** The page itself loads over plain HTTP. Someone already on the network who can tamper with traffic could alter the page as it loads and gain access to the pairing key. The page uses a local copy of [noble-ciphers 2.5.0](app/src/main/assets/phone/noble.LICENSE).

The **New and Trending** code is separate. When you add a TMDB key from your phone, the TV serves the page itself, on your home network only, and only while the QR code is on screen.

The setup grants these permissions over ADB. What they read stays on the TV, except the names of titles, which are looked up on TMDB.

| Permission | Why |
|---|---|
| Read system logs | Catch the Home button the moment it's pressed, and read Netflix's Continue Watching list |
| Usage stats | Which apps you open, and when |
| Notification listener | What's paused, for the Continue card and the pause clock |
| Storage | Kodi's watch history |
| Accessibility service | Home button handling, Glance, and checking and filling supported search fields on a paired phone’s request |
| Install apps | Installing FireSky's own updates, after you confirm on screen |

Android grants one more by itself: keeping the TV awake, used for the moment it takes to turn the screen on when a paired phone asks.

## How it works

Fire OS doesn't allow replacing its home screen. FireSky uses an accessibility service, as other Fire TV launchers do. To make Home feel instant, it watches the system log for the Home press, covers the screen with a snapshot of itself, and brings itself to the front, avoiding the five-second delay Fire OS normally applies.

On wake, FireSky steps aside when Fire OS identifies an HDMI or casting wake, or a voice wake that opens an app. A previous app reappearing by itself doesn't count. Unrecognised wakes work like a remote wake, and if nothing takes the screen after an HDMI or casting wake, FireSky comes back in place of Amazon's home. Home still works afterwards, and the brief waits for a wake when you can see it. If FireSky doesn't start, it retries within its crash guard and removes the cover after three seconds, allowing up to five if the activity has started. See [`HomeKey.kt`](app/src/main/java/com/firesky/launcher/HomeKey.kt).

The sky is computed on the TV from published formulas (Meeus for the sun and moon, JPL orbital elements for the planets, SGP4 for the space station) and rendered with OpenGL ES. The unit tests check it against [Astronomy Engine](https://github.com/cosinekitty/astronomy) and [satellite.js](https://github.com/shashwatak/satellite-js).

The daily picks refresh shares a limit of 70 uncached title searches and detail requests across restarts and feedback. Without a network it stops after three tries, which don't count, and starts again next time. Discover results and TV credits are cached for a week. Film discovery supports people, themes and up to two favourite original languages. Show discovery supports themes, so FireSky checks the TV credits of the strongest matches against regional availability. Wikidata requests group titles from all services together. The links it gives are kept on the TV, so only titles new to FireSky are asked about.

Built with Kotlin and Jetpack Compose.

## Troubleshooting

<details>
<summary><b>Home goes to Amazon's home screen</b></summary>

Run the setup command again (step 2 of [Install](#install)). Some Fire OS updates turn ADB debugging off, so check that first. **FireSky settings > Home button** shows whether it's working.
</details>

<details>
<summary><b>The setup can't reach the TV</b></summary>

Check the IP address, that the computer and TV are on the same network (guest networks often isolate devices), and that ADB debugging is still on. Some Fire OS updates turn it off.
</details>

<details>
<summary><b>No New or Trending cards</b></summary>

In **FireSky settings**, check that **New and Trending** is On and that **Streaming country** is where your subscriptions are.
</details>

<details>
<summary><b>The Netflix card says "Netflix" instead of the show</b></summary>

Netflix shares its Continue Watching list with the TV only from time to time. The card picks up the title once it does.
</details>

<details>
<summary><b>Reading the logs</b></summary>

Each Home press is logged on the TV:

```bash
adb shell cat /sdcard/Android/data/com.firesky.launcher/files/home.log
```

Live logs:

```bash
adb logcat -s FireSkyHome FireSkyLive FireSkyTitles FireSkyWatching FireSkyKodi FireSkyHdmi
```
</details>

## Contributing

Issues and pull requests are welcome. Reports from Fire TV Stick and Cube owners are especially useful.

Run the unit tests (no TV needed) with:

```bash
./gradlew testDebugUnitTest
```

## Acknowledgements

- Film and show data and images from [TMDB](https://www.themoviedb.org), with availability from JustWatch. This product uses the TMDB API but is not endorsed or certified by TMDB.
- Weather from [Open-Meteo](https://open-meteo.com) (CC BY 4.0)
- Star positions, constellation lines and names from [d3-celestial](https://github.com/ofrohn/d3-celestial) by Olaf Frohn (BSD-3-Clause); the Milky Way from the [Milky Way Outline Catalog](http://www.skymap.com/milkyway_cat.htm) by Jose R. Vieira, via d3-celestial. `tools/make_sky.py` builds the TV's star catalogue from them
- Space station orbits from [CelesTrak](https://celestrak.org), computed with SGP4 ported from [satellite.js](https://github.com/shashwatak/satellite-js) (MIT)
- Northern lights forecast from [NOAA SWPC](https://www.swpc.noaa.gov)
- Streaming links from [Wikidata](https://www.wikidata.org) (CC0)
- The [Outfit](https://github.com/Outfitio/Outfit-Fonts) typeface (SIL Open Font License 1.1)
- QR codes by [ZXing](https://github.com/zxing/zxing) (Apache License 2.0)

## License

[MIT](LICENSE). Third-party licences are in [licenses](licenses).

Amazon, Fire TV and Fire OS are trademarks of Amazon.com, Inc. or its affiliates. FireSky is not affiliated with or endorsed by Amazon.
