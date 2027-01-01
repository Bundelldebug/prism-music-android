# Prism version history

[README](../README.md) · [한국어](CHANGELOG-ko.md) · [Downloads](https://github.com/Bundelldebug/prism-music-android/releases)

## 9.5 B1F5

- **The G style is new**: it follows the screens and the motion of [OneMusic](https://github.com/fahadalijaved/OneMusic) (Android, Windows, Linux). The A style and the Android style stay as they were.
  - A player filled with the slowly drifting colors of the cover, a seek bar that ripples with the music, and play, shuffle and repeat buttons that change shape
  - A playback pill in the color of the song with a progress ring, and moving dots on the song that is playing
  - On Android the tabs are now at the top of the screen.
- **It rests when you cannot see it** (Windows): playback and moving on to the next song work as before.
  - When other windows cover it completely, it stops drawing. With the player open, processor use dropped by about 88%.
  - Minimized, processor use dropped by about 60% and memory by about 90 MB.
- **Linux**: hiding or minimizing the window gives back the memory of pictures that are not in use.
- **Android**: the player in the G style uses about 22% less processor time (measured on an emulator; phones may differ).

## 9.5 B1F4

- **Getting ready for your NAS**: Settings → Content has a new Prism NAS page (Android). Prism NAS, the part you install on the NAS, is not released yet, so you cannot connect for now.
  - You connect by scanning a QR code. The app shows the address of the NAS and asks first.
  - Songs on the NAS appear in your device music with their album covers.
- **The license is now GPL-3.0.** Versions up to 9.5 B1F1 were released under MIT.
- **Unknown values are no longer made up**:
  - YouTube Music songs whose length is not known yet no longer show 3:30. The player shows `--:--` until it knows (Android).
  - Recap no longer adds guessed lengths to the listening time; the real length is added once it is known (Android, Windows, Linux).
  - The audio quality window leaves out what it does not know (Windows, Linux).
- **Fixed**:
  - 48 kHz M4A files were shown as 44.1 kHz (Windows). Songs that were read before change after a rescan.
  - The official YouTube Music Recap, the USB DAC details and the failed-update message were in Korean in English and Japanese too (Android).
- **Code**: everything that made the app behave differently under test is gone.

## 9.5 B1F1

- **All albums, singles and EPs of a Spotify artist are shown**: Spotify sends 10 at a time, and the app stopped after the first 10. It now reads the list to the end (Android, Windows, Linux).
  - A single with the same name as an album is no longer left out.
  - Windows and Linux now also show compilations and albums the artist appears on.
  - "Appears On" stops at 50. On Android TV, albums and singles stop at 50 each.
  - When Spotify limits requests, the app waits briefly and goes on. If that is not enough, a button lets you try again.
- **Less load on the player screen**: it looks and moves the same as in 9.5 B1E9.
  - PC (180 Hz display): 39–57% less processor use with the player open and a song playing, depending on the style.
  - Android: about 35% less on average on the player without lyrics (measured on an emulator; phones may differ).

## 9.5 B1E9

- **Larger cover on a wide foldable's outer screen**: with the buttons in the right-hand column, the album cover now uses the space they left free. It has the same gap on both sides, and the seek bar, playback buttons and volume are centred under it (Android).
- **The real audio format under the seek bar**: for example "MP3 · 320kbps · 44.1kHz" (Android, Windows, Linux). The Hi-Res badge is back to how it was before 9.5 B1E5. For Spotify it shows the official figure for Premium in the web player, because the player does not report it.
- **Choosing several songs**: the black bar is now a glass pill that shows the list behind it. Its menu grows out of the whole pill and turns back into it when closed (Android, Windows, Linux).
- **Smoother movement**: the waves, lyrics and background light on the player screen now move in step with the display.
  - Background on a PC: every 50–61 ms, unevenly → an even 33 ms
  - Background light on Android: every 100 ms → about 33 ms. This uses more processor time than 9.5 B1E8; the battery saver goes back to fewer frames.
- **Sharper cover in the system media player**: up to 720 pixels, was 256 (Android).
- **Fixed**:
  - The search icon was cut off at the bottom while dragging along the tabs in the side column of a foldable (Android).
  - The glow around the cover kept the shape of a wide video after changing to a square cover (Windows, Linux).
  - The queue heading and the shuffle and repeat buttons were white on white in the light Android style (Android).
  - The full-screen cover and the output device were slightly off-centre (Windows, Linux).

**Not yet tried:** a real phone or foldable, running the Linux build, and the format of a signed-in TIDAL account.

## 9.5 B1E8

Three rounds of debugging and performance work, and nothing else. The figures were measured with 3,960 test songs.

- **Starts faster** (Windows): a needless name lookup held up every start for about two seconds (home on screen after 2.8 s → 0.8 s).
- **Long lists are smooth** (Windows, Linux): the song list, the queue and playlists only build the rows you can see.
  - Longest pause while scrolling the song list: 160 ms → 17 ms
  - Pause when jumping to the end of a playlist: over 5 s → 0.03 s
  - Pause after playing all songs: 719 ms → 74 ms; next song: 388 ms → 15 ms
- **A lighter player screen** (Windows, Linux): it redraws only as often as needed, also on fast displays (less than half the CPU time with the queue open).
- **TIDAL shows up sooner**: long albums and playlists show their first songs at once and load the rest after that (Android, Windows, Linux). On a PC the TIDAL home starts with what it showed last time.
- **The recap story** uses less battery: it stops when it is covered and redraws less often once everything has appeared (Android).
- **Fixed**:
  - Working out the Override security keys could hold up the app at the start and when coming back to it (Android).
  - Choosing an early song while a playlist was still loading played only the songs loaded so far (Windows, Linux).
  - Lists opened from TIDAL stayed in memory after signing out (Android).

**Not yet tried:** speed and battery on a real phone or tablet, running the Linux build, and a signed-in TIDAL account.

## 9.5 B1E7

- **Remove from play history**: the menu of a song in the play history can remove that one play, or every play of the song. It leaves the recap as well, and can be undone right away (Android, Windows, Linux).
- **Your own sleep timer length**: choose hours and minutes, up to 12 hours. Prism remembers the last choice (Android, Windows, Linux).
- **Open music files with Prism on a PC**: Prism is on the "Open with" list, and plays several files or a folder in order. It never makes itself the default app; Settings → General opens the Windows default app settings (Windows, Linux).
- **Fixed in a full debugging pass**:
  - TIDAL albums, playlists and liked songs could show only their first part. Up to 300 songs are now loaded.
  - Opening the audio output sheet before the Spotify player was ready could close the app (Android).
  - With Spotify playing on another speaker, choosing this phone in the audio output sheet did not bring it back (Android).
  - Changing the volume on the PC could also change Spotify's volume on another device (Windows, Linux).
  - After adding a song to a Spotify playlist of more than 100 songs, its later part stayed old for a while (Windows, Linux).
  - The home and library of the previous Spotify account stayed after disconnecting (Windows, Linux).
  - The loudness of 24-bit, 32-bit and 5.1 files could be measured wrongly.
  - The years for new music in Spotify's Explore were fixed, and lyric source names were in Korean on English and Japanese screens.

**Not yet tried:** a real phone or tablet, running the Linux build, long lists on a signed-in TIDAL account, bringing Spotify back from another speaker, and opening files from Explorer itself.

## 9.5 B1E6

- **Fullscreen album cover on wide screens**: with fullscreen album cover mode on, the cover now reaches the edges on tablets, unfolded foldables and PC windows too, and fades out towards the lyrics and the title (Android, Windows, Linux).
- **Songs that fit**: below a shared playlist, Prism suggests songs that match its artists and genres. Add one with the plus button, or ask for others. Songs on the device come first; a YouTube Music mix fills up the rest (Android, Windows, Linux).
- **Real song lengths in the YouTube Music queue**: lengths that showed as 0:00 or as a guess are filled in, so the time left is right as well (Android, Windows, Linux).
- **Fixes** (Windows, Linux):
  - Playing a song from the YouTube Music home also put the mixes and playlists of that row into the queue.
  - The YouTube Music subscribe button and moving a playlist to YouTube Music always failed.
  - Lyric lines with only "♪" were shown as words. They are now shown as an instrumental break.

**Not yet tried:** a real phone or tablet, running the Linux build, and subscribing or creating a YouTube Music playlist on a real account.

## 9.5 B1E5

- **Skip silence at the start and end of songs**: for music on the device, long silent parts at either end are skipped and the next song follows right away. It is off at first; turn it on under song transitions in settings (Android, Windows, Linux).
- **Hidden songs are explained on phones too**: Prism shows how many songs of a YouTube Music playlist arrived out of how many it says it has (Android).
- **Honest quality badge**: streamed songs and MP3s no longer say "HI-RES"; the badge shows the real format instead. On PC it reads like "OPUS · 48kHz" or "MP3 · 320kbps · 44.1kHz" (Android, Windows, Linux).
- **Fixes**:
  - With crossfade on, the "end of this song" sleep timer cut off up to 12 seconds of the song (Android).
  - Lyrics were taken from the first search result, which could be another song or a live version. Prism now takes the one closest in length and title (Windows, Linux).
  - Translated lines stayed the same after you edited the lyrics or changed the translator (Android).
  - Chinese lyrics were not translated when the app was in Japanese (Android).
  - The lyrics editor showed some Korean text in English and Japanese (Android).
  - Playlists over 2,500 songs were wrongly said to have hidden songs (Windows, Linux).
  - With Bit-Perfect Assist on, the "Hi-Res" list held every song (Windows, Linux).

**Not yet tried:** a real phone, a signed-in TIDAL account, running the Linux build, and the Android note about hidden songs on a real account.

## 9.5 B1E4

- **Choose several songs in the queue**: long-press a song in the queue on a phone, or press "Select" in the queue on PC. Play the chosen songs next, add them to a shared playlist, or remove them from the queue, all at once. On PC, Shift+click chooses everything in between (Android, Windows, Linux).
- **Vibration on playback buttons**: play, previous, next, shuffle, repeat and like give a short tick. You can turn it off in the player settings (Android).
- **Hidden songs are explained**: when YouTube Music sends fewer songs than a playlist says it has, Prism shows how many of them arrived. Before, it only said there were no songs to show (Windows, Linux).
- **Fixes**:
  - The one-line lyrics stayed on "Loading..." for songs without lyrics (Windows, Linux).
  - One song was written as "1 songs" in English (Windows, Linux).

**Not yet tried:** a real phone (how the vibration and the long press feel), a signed-in TIDAL account, and running the Linux build.

## 9.5 B1E3

- **Search, sort and switch views for albums and artists**: find on-device albums and artists by name, sort them by title, artist, recently added or most songs, and show them as a list or as covers. Your choice is remembered, and only the rows on screen are built, so large libraries open right away (Android). The library on PC gained "Most songs" and "Show as list", and remembers its order (Windows, Linux).
- **Quick Settings tile**: play and pause from Quick Settings. Add it in Settings, Playback (on Android 12 and earlier, in the Quick Settings editor). Even when Prism is not running, it resumes the last queue without opening the app, and so do the widget and the play button on earphones. On-device music only (Android).
- **Fixes**:
  - Opening an album or playlist from Spotify, YouTube Music or TIDAL showed a loading error even though the songs had arrived. Present since 9.5 B1D9 (Windows, Linux).
  - Moving a playlist to another service could pick a remix, live or instrumental version instead of the original. Songs whose whole title is in brackets were never found (Android, Windows, Linux).
  - Closing the window while a playlist was being moved hid the result, and TIDAL connection errors were shown as missing songs (Windows, Linux).
  - When a TIDAL sign-in expired, several requests tried to renew it at once (Windows, Linux).
  - A renewal still under way while signing out could bring a Spotify or TIDAL sign-in back (Android, Windows, Linux).
  - Leaving the phone link screen on a TV right after opening it left the TV waiting for a connection (Android TV).
  - Albums without an album artist showed Korean text in English and Japanese (Windows, Linux).
  - One song was written as "1 songs" in English (Android).

**Not yet tried:** the Quick Settings tile on a real phone (checked only in the emulator), playing from the widget or an earphone button while the app is not running, renewals and playlist moves with signed-in TIDAL and Spotify accounts, a real TV, and running the Linux build.

## 9.5 B1E2

- **Send your listening history to ListenBrainz**: enter your ListenBrainz user token in Settings, Playback, and the songs you hear on any service are added to your account. A song counts after you have actually heard half of it or four minutes. Without a connection, up to 1,000 songs wait and are sent later. Nothing is sent until you enter a token; the token is stored encrypted and left out of backups (Android, Windows, Linux).
- **Reorder and hide rows on the on-device music home**: move or hide continue listening, smart playlists, shared playlists, recently played, most played and artists in Settings, Content. This home on Android now also has a shared playlists row (Android, Windows, Linux).
- **Resume when earphones are back**: a song that stopped because your earphones were unplugged or disconnected goes on when you connect them again within 30 minutes, unless you picked another song meanwhile. Off by default (Android).
- **Keep the screen on in the player**: the screen stays on while the player is open and playing. Off by default (Android).

**Not yet tried:** listens arriving in a real ListenBrainz account (checked only against a test server), reconnecting earphones and keeping the screen on with a real phone, and running the Linux build.

## 9.5 B1E1

- **Continue listening on Home** (music on the device): long tracks you left unfinished are collected on Home, most recent first, with the time left and a progress bar. Select one to go on where you stopped. Press and hold, or right-click on PC, to play it from the start or remove it from the list (Android, Android TV, Windows, Linux). On TV you can only view and play them.
- **Find your own playlists on TV**: shared and smart playlists come first in search results, whichever service is selected. Smart playlists also appear in the TV library (Android TV).
- **Fixed**:
  - Old Korean tags showed up garbled, like "¾ÆÀÌÀ¯". A library already saved that way is read once more after the update (Windows, Linux). Old Korean lyrics inside files are also read correctly (Android, Windows, Linux).
  - Playing a song right after starting the app could erase your listening history (Windows, Linux).
  - When a playlist or history file could not be read, it was overwritten with an empty one. Damaged files are now kept next to the new one, and on Windows the app waits if another program is briefly using the file (Windows, Linux).
  - The recap merged albums by different artists when they had the same title (Android, Windows, Linux).
  - LRC lyrics you add yourself can use times such as `[00:05:50]` and `[00:05.5]`, and `[offset]` now shifts them (Windows, Linux). Lyrics with a malformed time could also close the app (Windows).
  - Volume leveling used a great deal of memory while analyzing long files. Files of 15 minutes or more now use the average level (Windows, Linux).
  - Tracks over an hour show "1:02:05" instead of "62:05" (Android, Windows, Linux).

**Not yet tried:** real phones and TVs, genuinely old files with Korean tags (checked only with a file made for testing), and running the Linux build.

## 9.5 B1D9

- **Long tracks resume where you left off** (music on the device): mixes, radio shows and audiobooks of 15 minutes or more remember where you stopped and start there next time. To start over, choose "Start over" in the message on PC, or press Previous on Android. The position is cleared once you reach the end. You can turn this off in the settings for song transitions (Android, Windows, Linux).
- **See which songs an M3U import could not find**: Prism now lists their titles and artists instead of only a count. On Android you can copy the list. Titles are also read correctly from M3U files that have commas inside quotes (Android, Windows, Linux).
- **More albums by the artist** (music on the device): below an album's songs you now see the artist's other albums, newest first. On Android, the artist screen for music on the device also lists albums (Android, Windows, Linux).
- **Fixed**: the artist's name appeared a second time under the back button on the artist screen for music on the device (Android).

**Not yet tried:** real phones, resuming a real long file on Android, and running the Linux build.

## 9.5 B1D8

- **Better search**: Korean first consonants work ("ㅈㅇㄴ", "좋ㅇ"), words can be in any order, and spaces in Korean do not matter. Titles that start with what you typed come first. Shared and smart playlists now appear in the results, and on Android so do artists and albums on the device. Searching inside an album or playlist works the same way (Android, Windows, Linux).
- **Show each song once** (music on the device): when a song is stored in several files, such as MP3 and FLAC, only the best-quality one is shown. Turn it on in Settings → Content; it is off by default. "Songs with more than one file" lists the quality and location of each file. No files are deleted (Android, Windows, Linux).
- **Fixed**:
  - Playback stopped at a deleted or damaged file. Prism now tells you and goes on to the next song. It stops after ten unplayable songs in a row (Windows, Linux).
  - Moving to another screen while a list was loading could leave the old screen's title there (Windows, Linux).
  - Restoring a backup made in another language did not change the display language right away (Windows, Linux).
  - Cover pictures of deleted shared playlists were never removed (Android, Windows, Linux).

**Good to know:** files count as the same song only when title, artist, album and length match. Songs on different albums and files without an artist are left alone.

**Not yet tried:** real phones, restoring a real backup made in another language, and running the Linux build.

## 9.5 B1D7

- **Play similar songs** (music on the device): choose it in a song's More menu to go on with up to 25 songs by the same artist or in the same genre. If that song is already playing, it continues without a break and only what follows changes (Android, Windows, Linux).
- **Better autoplay** (music on the device): when the queue ends, songs similar to the last one follow, instead of the whole library shuffled. The PC adds new songs instead of going back to the start of the queue, and remembers whether autoplay is on after a restart (Android, Windows, Linux).
- **Find songs by their lyrics**: type a phrase into search and songs with that line appear under "Found in lyrics". It searches only lyrics saved on the device and ones you added yourself (Android, Windows, Linux).
- **Listening history in Song info**: it now shows when you first and last played the song, plus genre, year, and folder or file location. The PC also shows the play count. On Android you can open it from a song's menu in lists too (Android, Windows, Linux).

**Good to know:** genre and year come from the file's tags. If nothing similar is found, autoplay continues with other songs in random order.

**Not yet tried:** real phones, finding and playing a signed-in service's song by its lyrics, and running the Linux build.

## 9.5 B1D6

- **Share lyrics as a picture**: hold a lyric line (Android) or right-click it (PC), choose up to five lines, and get one picture with the cover. It is also in the More menu, and the PC can save or copy the picture (Android, Windows, Linux).
- **Notification area menu and file windows translated**: the menu of the notification area icon, the windows for choosing files and the page shown after signing in now follow the language you set. They used to stay in Korean (Windows, Linux).
- **Fixed**:
  - Files without an artist got the lyrics of another song with the same title. Lyrics now appear only when both title and length match (Android, Windows, Linux).
  - "Unknown artist" was treated as a name when sharing a song, moving it to another service or exporting M3U, and it took a place among the top artists in Recap (Android, Windows, Linux).
  - With the sleep timer or device menu open over the player, the remote lost the menu after about five seconds (Android TV).
  - An older save could overwrite the playback position stored when the app closes (Android).
  - Buttons in the lyrics editor, the following list and the Override settings showed as plain text (Windows, Linux).
  - Songs were not found in M3U files with `file://` addresses (Linux, and network folders on Windows).

**Not yet tried:** real phones and TVs, pasting a copied picture from the real clipboard and the save window, how the translated notification area menu looks, and running the Linux build.

## 9.5 B1D5

- **English and Japanese on the PC**: Settings → General → Language now changes every menu, setting and message. Before, only a few texts changed. "System" follows the language of the computer, and YouTube Music sends its list names in the same language (Windows, Linux).
- **Add to a shared playlist** (Android TV): the menu you get by holding a song adds it to a shared playlist or makes a new one.
- **Sleep timer** (Android TV): the moon button on the player stops the music after 15 to 90 minutes, or at the end of the song.

**Good to know:** changing the language reloads the screen and pauses playback. The menu of the notification area icon and the windows for choosing files are still in Korean. Playlists you already made keep their names.

**Not yet tried:** a real TV, English and Japanese lists of a signed-in YouTube Music account, and running the Linux build.

## 9.5 B1D4

- **Better smart playlist page** (Android): it now has a cover, search within the list, sorting and "Select songs", like other lists.
- **Your own album covers** (PC): the More menu of an on-device album has "Change cover" and "Original cover" (Windows, Linux).
- **Covers move between phone and PC**: covers you picked for albums and shared playlists now travel in the backup file (Android, Windows, Linux).
- **Fixed**:
  - "Go to album" did nothing for on-device songs (Windows, Linux).
  - The cache size included covers you picked, so it never went down to zero after clearing (Windows, Linux).
  - The More button on the artist page had no icon (Windows, Linux).
  - Shared playlists counted TIDAL songs as Spotify songs (Android).
  - 30 texts appeared in English when the app was set to Japanese (Android).
  - Searching on-device music saved every half-typed word as a recent search (Android TV).

**Not yet tried:** real phones and TVs, moving a backup between a real phone and a PC, and running the Linux build.

## 9.5 B1D3

- **Choose several songs at once**: "Select songs" in the More menu of an album or playlist lets you mark songs and then play them next, add them to the queue or add them to a shared playlist. In a shared playlist you can also remove them together, and undo it. On the PC, Shift-click marks everything in between (Android, Windows, Linux).
- **Your own cover for a shared playlist**: "Change cover" in the More menu uses one of your pictures. "Original cover" brings the old one back, and backups include it (Android, Windows, Linux).
- **Save a smart playlist as a shared playlist**: keeps the songs it holds right now. The saved list no longer changes with the rules, and you can edit it (Android, Windows, Linux).

**Good to know:** covers you picked do not move between phone and PC through a backup. Smart playlists on Android do not have "Select songs".

**Not yet tried:** real phones, choosing songs in lists of signed-in Spotify, YouTube Music or TIDAL accounts, and running the Linux build.

## 9.5 B1D2

- **More rules for smart playlists**: you can also collect songs by genre, year, folder and quality (lossless or compressed) (Android, Windows, Linux).
- **Better sorting of lists** (Android): you can also sort by album and date added, and choosing the same order again reverses it. Each list remembers its order. Shared playlists now remember theirs on the PC too.
- **Remove duplicate songs**: the More menu of a shared playlist finds songs that are in it twice, including the same song from another service. You can undo the removal (Android, Windows, Linux).
- **Fixed** (Android):
  - Choosing one of the next songs in the widget only worked for Spotify songs.
  - Pausing right after skipping a song could leave the old state in the widget.
  - After restarting the app while shuffling, turning shuffle off did not bring back the original order.
  - Changes made to the queue after a restart, before pressing play, were lost when playback started.
  - A sorted or searched shared playlist played in a different order from the one on screen.
- **Fixed** (M3U import):
  - Songs whose title differs from the file name were not found (Android).
  - Paths starting with `../` were not found (Windows, Linux).
  - The song length was not read when other details followed it (all).

**Good to know:** Android cannot tell whether an m4a file is lossless (ALAC), so it counts as compressed.

**Not yet tried:** real phones and home screen widgets, sorting lists of signed-in Spotify, YouTube Music or TIDAL accounts, and running the Linux build.

## 9.5 B1D1

- **Pick the songs a playlist copy could not find**: before the playlist is made, Prism shows the songs it did not find. Choose one to see similar songs or to search yourself; your pick keeps its place in the playlist. If a song was missed because of a connection error, "Search again" looks up only those songs (Android, Windows, Linux).
- **Better sorting of lists** (PC): you can also sort by album and date added, and choosing the same order again reverses it. Each list remembers its order. Albums show the track numbers from your files, so each disc of a multi-disc album starts at 1 (Windows, Linux).
- **More orders for smart playlists**: album, not played for longest, longest first and shortest first (Android, Windows, Linux).

**Not yet tried:** real phones, copying with signed-in Spotify, YouTube Music or TIDAL accounts, and running the Linux build.

## 9.5 B1C9

- **Multi-disc albums are split by disc**: the PC app now reads disc numbers from your files, and shows and plays "disc 1", then "disc 2". It reads your music files again once after the update (Windows, Linux).
- **Long YouTube Music lists play to the end**: the card menu and the play button on the home page used to take only the first page of songs. Playback still starts at once, and the other songs join the queue as they load (Android).
- **Your own lyrics are part of PC backups**: you can move them to your phone, and lyrics from a phone backup arrive on the PC (Windows, Linux).
- **Fixed** (PC): headphone crossfeed and mono downmix did not change the sound when turned on.
- **Fixed** (Android):
  - The "Mono downmix" switch did nothing. "Mono audio" now opens the Android accessibility settings, which have this feature.
  - "Headphone crossfeed" only raised the lows a little, so it is now called "Warmer headphone lows". The sound is the same.
- **Fixed** (all): importing an M3U file could pick another artist's song with the same title.

**Good to know:** lyrics you wrote on the PC before this version for songs that are not files on that PC (such as streaming songs) need to be saved once more to be included in a backup.

**Not yet tried:** real phones, long lists with a signed-in YouTube Music account, listening to crossfeed on real headphones, and running the Linux build.

## 9.5 B1C8

- **Play albums and playlists without opening them**: press and hold a card (right-click on PC) for Play, Shuffle, Play next and Add to queue. It works on the large covers of the home page too (Android, Windows, Linux).
- **Play history**: the songs you played, day by day. You can filter by service, and choosing a song plays on through that day. On Android it is in the on-device home and in Recap; on PC it is in the sidebar (Android, Windows, Linux).
- **Undo for deleting**: after you delete a shared playlist, a song in one, or a smart playlist, "Undo" stays for 6 seconds (Android, Windows, Linux).
- **Fixed** (PC): YouTube Music songs in Recap did not play when clicked.
- **Fixed** (Android):
  - Albums without track numbers played from the home page in a different order than the album page shows.
  - A deleted shared playlist stayed visible in the list.

**Good to know:** on Android, adding a long YouTube Music list to the queue from its card only adds the songs of the first page. To add all of them, open the list and use its More menu.

**Not yet tried:** real phones, the card menu and play history with signed-in services, and running the Linux build.

## 9.5 B1C7

- **Whole albums and playlists in the queue**: "Play next" and "Add to queue" in the More menu add every song in order (Android, Windows, Linux).
- **Undo in the queue**: after you clear the queue or remove a song, "Undo" stays for 6 seconds (Android, Windows, Linux).
- **Backups now move between phone and PC.** Until now only the settings did; listening history and most songs of shared playlists were left out. Songs on the device are matched by title and artist.
- **Fixed** (PC):
  - With the volume at 0, the next song played at 85%.
  - "Play next" and "Add to queue" started nothing when nothing was playing.
  - If Prism was closed at the moment it saved, playlists, listening history or sign-ins could be lost.
- **Fixed** (Android, PC): YouTube Music and TIDAL songs imported from an M3U file had the wrong address. On PC the YouTube Music ones did not play.
- **Fixed** (Android): with the same song in the queue twice, removing one and switching shuffle off made the other one disappear.

**Not yet tried:** real phones, playing songs of signed-in services, moving a real backup file between a phone and a PC (only checked with data in the same format), and running the Linux build.

## 9.5 B1C6

- **"Play next" and "Add to queue" in every song menu** (Android). Songs from a service other than the one playing now join the queue too. While Spotify is playing, only Spotify songs can be added.
- **Press and hold a song to open its menu** (Android). Albums and folders on the device and smart playlists had no song menu before; now they do.
- **Queue**: it shows how many songs and minutes are left, and opens at the song that is playing (Android, Windows, Linux). Android has a new button that clears the upcoming songs.
- **Shortcuts that work while you use other apps** (PC, off by default): Ctrl + Alt with P (play), ← → (previous, next), ↑ ↓ (volume) or W (mini window). Switch them on in Settings → General. Keys already taken by another program are skipped, and Prism tells you which.
- **Fixed** (Android): "Add to queue" in YouTube Music put the song next instead of last.

**Not yet tried:** real phones, a queue mixing songs of signed-in services, pressing the shortcuts on a real keyboard, and running the Linux build.

## 9.5 B1C5

- **Repeat a section** (music on the device): pick the start and then the end in the player's More menu, and only that part repeats. Press once more to switch it off. On PC the A key does the same (Android, Windows, Linux).
- **Mini window that stays on top** (PC): a small window with the cover, title and controls floats above other apps. Open it with Ctrl + Shift + M or the button in the player bar, and press Esc to go back.
- **Shuffle plays every song once before mixing again** (PC). The previous button follows what was really played, and a song added with "Play next" comes right after the current one.
- **More shortcuts** (PC): player (P), shuffle (S) and repeat (R). The button hints already named these keys, but they did nothing.
- **Fixed** (Android):
  - Switching shuffle off brought back songs removed from the queue and forgot a changed order.
  - After "Play next", the song prepared earlier could play instead. Adding to the queue did not work in shared playlists and TIDAL.
  - A playlist mixing several services only played songs of one service after the app was restarted.
- **Fixed** (Android, PC): with the same song twice in the queue, a restart went back to the first one.

**Not yet tried:** real phones, adding to the queue and resuming mixed playlists with signed-in services, the mini window on several monitors, and running the Linux build.

## 9.5 B1C4

- **Lyrics text size**: small, normal, large or extra large. Translations and romanization follow it (Android, Windows, Linux).
- **Playback speed for music on the device**: 0.5× to 2× in the player's More menu. The pitch stays the same, and it goes back to normal when the app is closed. Not available during Bit-Perfect output. On Android, gapless playback and crossfade pause while the speed is changed (Android, Windows, Linux).
- **Save the queue to a playlist** (Android): the + button above the queue puts every song into a new or existing shared playlist.
- **Keyboard shortcut list** (PC): press F1 or open Settings → General. New shortcuts: volume (Ctrl + ↑ / ↓), mute (M), lyrics (L) and queue (Q).
- **Fixed**: the output device name briefly changing to "Spotify" while the player folds away after sending music to another device (Android).

**Not yet tried:** real phones, playback speed over Bluetooth and USB outputs, the text sizes with real lyrics on screen, and running the Linux build.

## 9.5 B1C3

- **The player folds away after an Override is sent** (Android), also from the two-finger device menu. A device found while that menu is searching now appears in it by itself.
- **Live activity shows the album cover instead of the app icon** (experimental, Android): in the notification, on the progress bar and in the status bar chip. Phones that paint status bar icons in one colour show it in shades of that colour.
- **Covers of files playing on another device** (Android, Windows, Linux). Before, only streamed songs had one. Both devices need this version.
- **Sleep timer**: the sound fades over the last 20 seconds before it stops. A running timer can be extended by 10 minutes, and there is a 90-minute option (Android, Windows, Linux).

**Not yet tried:** real phones, the look in the Samsung Now Bar, the fade with signed-in services, and running the Linux build.

## 9.5 B1C2

- **Player**: volume bar on bar-type phones, full-screen cover mode, and the queue can be reordered, swiped away and added to a playlist on Android and PC.
- **New artist page** on Android and PC. On foldables and tablets the photo starts at the very top of the screen.
- **Radial Override**: swipe up on the cover with two fingers and pick a device around it. A tap anywhere else closes it. Pulling music from another device has its own animation.
- **Now Bar / live activity** (experimental, Android): shows what another Prism device is playing, with a button to bring it here.
- **Lyrics**: clear messages while loading, during instrumental parts and when a song has none.
- **Windows**: more of the library, lyrics and cache work moved to the Rust library `prism_scan.dll`.
- **Fixed**: the app closing shortly after launch when the last song was restored paused, the system UI restarting when the output switcher was opened, and the player and menus redrawing constantly.

**Not yet tried:** smoothness on real phones and foldables, the Samsung Now Bar, and Override between real devices with this version.

## 9.5 B1C1

- **Built-in LUFS loudness analysis & cache** (Android, Windows, Linux): measures tagless on-device songs using ITU-R BS.1770-4 / EBU R128 K-weighted gated loudness, caches the gains locally, analyzes missing songs in the background while playing, and provides a batch analyzer in Settings.
- **Session & queue restore on restart** (Android, Windows, Linux): saves the last track, position, queue (up to 300 tracks), shuffle and repeat state, and restores paused on relaunch (never auto-plays).
- **Embedded & sidecar `.lrc` lyrics** (Android, Windows, Linux): reads sidecar `.lrc` files and embedded tags (ID3v2 `USLT`/`SYLT`, FLAC/Ogg/Opus `LYRICS`/`UNSYNCEDLYRICS`/`SYNCEDLYRICS`, MP4 `©lyr`) before querying online sources.
- **Folder browsing & library filters** (Android, Windows, Linux): browse on-device music by folder, filter out short clips (off / 15s / 30s / 60s), and exclude chosen folders.
- **Queue drag-and-drop reorder & delete** (Android, Windows, Linux): reorder upcoming songs with drag handles and remove non-playing items directly.
- **M3U / M3U8 playlist import & export** (Android, Windows, Linux): import `.m3u`/`.m3u8` playlists into Unified Playlists and export Unified Playlists as UTF-8 `.m3u8`.
- **Cross-platform backup & restore**: adds `format: 1` ZIP backup/restore to Windows and Linux with Android ↔ PC preference key mapping and idempotent merging.
- **DeviceLink extended to Windows & Linux**: adds a QR / 6-digit pairing receiver using BCrypt P-256 ECDH + AES-256-GCM on Windows and `node:crypto` on Linux, plus manual pairing-code entry on Android.
- **Linux BLE Override GATT server**: exports a BlueZ GATT server, persistent peripheral advertising, and unknown-peer GATT discovery.
- **Parity polish**: adds "stop at end of current song" sleep timer on Windows/Linux and exposes the Cover Showcase Home toggle across all platforms.

**Not yet tried:** physical phone/foldable testing, live Bluetooth GATT connections (including Linux), live phone-to-PC QR pairing over LAN, signed-in Spotify/YTM/TIDAL showcase playback, and running the Linux build.

## 9.5 B1B8

- **Less battery while the app is open** (Android). Moving parts are redrawn only while they are on screen, and only as often as needed. Measured on an emulator, CPU use while playing is about a third or less on the home screen and less than half on the lyrics screen. Settings has a new battery saver (automatic / always / off).
- **Volume leveling uses the ReplayGain and R128 values stored in your files** (music on your device): album values when an album plays in order, song values otherwise. Songs without values are only turned down by the average, so they are not matched to each other.
- **Backup and restore** (Android): settings, playlists, recap, saved lyrics and your own covers in one file. Sign-ins are not included.
- **Windows and Linux**: Spotify, YouTube Music and TIDAL homes also show the large covers, and searching inside an album or playlist folds the header away.
- Fixed the "Recently added" smart playlist, which was empty or listed every song.

**Not yet tried:** battery savings on a real phone, the play buttons on signed-in service homes, and running the Linux build.

## 9.5 B1B5

- **Much less battery in the background.** Prism no longer rebuilds its notification, lock-screen controls and home-screen widgets every second while a song plays; they change only when something on them changes. Widgets wait while the screen is off. Hidden web players for YouTube Music, Spotify and TIDAL rest 30 seconds after you pause from the notification or lock screen, and crossfade checks run only near the end of a song. Everything works as before.
- **Wear OS**: album covers show on the watch while it controls the phone, also when the phone app was closed or the cover arrived late. The watch's ongoing activity (watch face, recents) is now Prism, and tapping it opens Prism's player.
- **Bit-perfect assist** (from a pull request by ssch71): effects are not rebuilt when nothing changed, the equalizer steps aside while the assist is on, and Snapdragon 865/870 is supported.

## 9.5 B1B4

- **New home for music on your device: Cover Showcase.** Swipe through big album covers; the top of the screen takes the colour of the cover in front. Play or shuffle right under it, then your smart playlists, recently played, most played and artists.
- **Smart playlists**: playlists that fill themselves from rules — plays, last played, date added, length, title, artist or album — with match all/any, sort order and a song limit. Four come ready: Most played, Recently added, Forgotten favourites and Never played. They use what you listened to in Prism.
- **Move playlists between services**: copy a playlist to Spotify, YouTube Music, TIDAL, a shared Prism playlist or music on this device. Prism looks up each song by title, artist and length and lists the ones it could not find.
- **Gapless playback and crossfade** for music on your device: the next song is loaded in advance and starts without a gap, or the two overlap for up to 12 seconds. Songs from the same album can stay gapless.
- **Android Auto**: browse recently played, smart playlists, albums, artists and shared playlists in the car, and ask for a song by voice.
- **Wear OS tile and watch-face complication**: the song playing with its cover, and previous / play / next, one swipe from the watch face; a complication shows the song on the watch face itself.
- **Android TV home screen**: a Prism row with recently played songs, smart playlists and albums, and a "continue listening" card for a song you stopped part-way. The remote's microphone key searches by voice, and "play … on Prism" plays the best match.
- **Override on the PC**: a phone on another network finds the PC over Bluetooth alone and can send it songs (the PC now answers over Bluetooth too), and the PC no longer treats its own addresses as another device's.

**Not yet tried on real hardware:** the tile, complication and TV voice keys were checked on emulators; Android Auto, the TV home row on a real Google TV, crossfade on a real phone, Bluetooth Override between a real phone and the PC, and creating playlists on the music services (no signed-in account here) are untested.

## 9.5 B1B3

Prism now runs on your phone, TV, watch, Windows PC and Linux PC, and Override moves the music between all of them.

- **Android TV / Google TV**: a ten-foot interface for the remote control with home rows, search, library, a full-screen player, synced lyrics and the queue. The same APK as on the phone.
- **Wear OS, rebuilt**: player, library, queue, lyrics and the output picker made for a round screen and the crown. The watch controls the phone, plays songs from the watch itself, or takes over what another device is playing. Also the same APK.
- **Linux (x86_64)**: the interface and features of the Windows version, with Widevine for Spotify and TIDAL, desktop media controls (MPRIS), the sound output shown by name, tray and automatic updates.
- **Set up a TV or watch from your phone**: on the TV open **Settings → Get from phone**, then scan the code or pick the TV on the phone. Both screens show the same six digits; after you confirm on both, the TV receives the Override passkey, the YouTube Music sign-in and your Prism settings over an encrypted connection. For Spotify and TIDAL the phone opens the sign-in page and only the TV keeps the result, so neither service signs the other device out. The watch gets the same from the phone it is paired with.
- **Override**: when an old address of a device belongs to another one now, the song is fetched from the right device instead of failing. Messages name the device they are meant for on Windows and Linux too.

**What the watch cannot do:** Spotify and TIDAL do not play on the watch itself, only as a remote for the phone. YouTube Music plays on the watch only for songs whose stream YouTube hands out directly.

**Not yet tried on real hardware:** the TV, watch and Linux versions were checked on emulators and in a virtual machine: the interface, local playback, TV pairing and Override between phone, TV, watch and Linux. Signing in to the music services on the TV, watch and Linux, pairing a real watch with a real phone, and Bluetooth Override on Linux are untested. Google may refuse its sign-in page inside the Linux app.

## 9.5 B1A5

Covers `9.5 B1A1`–`9.5 B1A5` (Android and Windows PC are released together under the same version).

- **Override that actually finds your devices (Android · PC)**:
  - **Background phones answer again (B1A3)**: Android 15+ freezes a backgrounded app and blocks its network, so a phone in your pocket could not answer a pull ("connection forcibly closed" on PC). While Override is on, a silent, minimized listener notification keeps Prism reachable, it starts again after reboot, and Prism asks once to be excluded from battery optimization.
  - **Phones find each other without a PC or Tailscale (B1A4)**: many routers drop broadcasts between Wi-Fi clients, so phones never saw each other. Prism now checks its own Wi-Fi subnet directly, and devices pass the addresses they know (LAN / Tailscale only) to each other inside the encrypted hello.
  - **Bluetooth Override on any network (B1A5, Android)**: nearby phones/tablets now appear and hand off Spotify, YouTube Music and TIDAL even on different Wi-Fi, mobile data or without Tailscale. Fixed why Bluetooth never worked before: advertising stopped after 12 s, Bluetooth-found devices were never added to the list, a GATT write-ordering bug, unpaced replies, and different accounts not matching (the shared passkey tag is advertised now).
  - **Battery (B1A5)**: the chip-level wake filter now reacts only to real wake requests (it used to wake on every nearby Prism advertisement), two devices no longer wake each other in a loop, advertising stops when the screen is off and nothing is playing, and Bluetooth scans run only while the screen is on.
  - **Your own device name and icon (B1A3)**: set the name and icon (phone, foldable, tablet, PC, watch) other devices see under **Settings → Override**. The output chip turns into a round icon when the name does not fit.
  - Shared passkey key fallback when a peer has no matching account tag (B1A2).
- **Output sheet (B1A2, Android)**: switch between phone speaker, Bluetooth, USB and wired outputs, other Prism devices, Spotify Connect and Cast, with volume and the audio pipeline in one sheet.
- **Lyrics (B1A1–B1A2)**: 8 more sources (lrc.red, BiniLyrics, BetterLyrics/Portato, LyricsPlus, Unison, YouTube Music, Genius) raced in parallel for word sync, romanization/translation button, a one-line lyric strip under the title that follows the song, a source picker that lists only sources that actually found lyrics, saved lyrics for instant display, and lyrics immersion (controls slide away).
- **YouTube Music ad blocking (B1A5, Android · PC)**: the ad schedule (`adPlacements` / `playerAds` / `adSlots`) is removed from player responses so ads are never queued; the earlier mute/skip/16x handling stays as a fallback. Toggle under **Settings → YouTube Music**.
- **More (B1A1–B1A3)**: rich card "More" menu (like/dislike, radio, play next, download, sleep timer, song info), Recap stories with a shareable poster, YouTube Music subscribe button, pull-to-refresh, loading spinner on the cover, new white/dark app icon, TIDAL artist details fix (PR #14), Namuwiki lyrics import (PR #13), foldable unfold layout fix.

## 9.5 A1B2

- **Zero-Notification Cold/Background Android Override Wake & Playback (Android)**:
  - Fixed `MainActivity.onDestroy()` tearing down `OverrideService` whenever `Override` remained enabled on app close, added headless `PrismApp` bootstrap and `PrismWakeReceiver`, and waited for `SpotifyWeb.whenReady()` before firing cold background Spotify playback — keeping closed/background Override ready without persistent idle notifications.
- **Cross-Network BLE Wake + Encrypted GATT Override Fallback (Android · Windows PC)**:
  - Added unified `0x7052` BLE Manufacturer Wake bursts (`SHA-256` account tag + device hash) + OS hardware passive scan wake (`PendingIntent`) and chunked BLE GATT direct delivery (`BleOverride.java` / `BleOverride.cs`) carrying the existing `AES-256-CBC + HMAC-SHA256` encrypted envelope when LAN/VPN TCP is unreachable (verified structurally & via Robolectric chunk/payload roundtrip tests).

## 9.5 A1B1

- **Foldable Right Safe-Area Back Button Placement (Android)**:
  - Positioned `Header` Back button (`<`) directly beneath the top-right `[Playback Source | Profile]` vertical glass pill in the foldable/wide-cover right safe-area column (`Dock.railFor`), keeping left-side header titles unobstructed and routing back touches cleanly inside the right column.
- **Liked Songs Library Section Restored (PC)**:
  - Added a dedicated persistent **좋아요 표시한 곡 (`Liked Songs`)** view in the sidebar library section and pinned playlist grid card, aggregating Spotify, YouTube Music, and Local liked tracks in `Prism_PC`.
- **Quarterly & Year-End Recap + Spotify Official Wrapped Integration (Android · PC)**:
  - Added built-in **Quarterly (`분기별`)** (`YYYY-Q1`–`Q4`) and **Year-End (`연말 리캡`)** listening Recap periods with monthly breakdown and unique track/artist counts across Prism unified history, Spotify, YouTube Music, and Local sources.
  - Added official **Spotify Year-End / Wrapped** playlist fetching & selector inside the Spotify Recap tab (matching *"Your Top Songs"*, *"Wrapped"*, *"내 최애 곡"*, *"연말 결산"* across paged `/me/playlists` with on-device fallback).
- **Offline Override Peer Persistence & PC Native SMTC Cleanup (Android · PC)**:
  - Paired same-account Override peers now remain persisted for up to 30 days and stay visible as offline (`앱 꺼짐 (대기)`) targets even when their Prism app is closed, with a 30-second auto-delivery wait window when launching the receiver and zero persistent background Android notifications. Offline peers never trigger the remote spinning CD pull pill.
  - Added Watch / Wear OS icon mapping (`deviceWatch` / `Icons.DEVICE_WATCH`) across Android & PC Override device pickers.
  - Closing or hiding the Windows PC window (`FormClosing` / tray hide / exit) now stops playback and clears both Windows native `SystemMediaTransportControls` (`ctrl.IsEnabled = false` + `ClearAll()`) and WebView2 Chromium `MediaSession` state cleanly.

## 9.5 A1A9

- **G-Style One UI 8.5/9.0 Floating Bar & Scroll-Driven Header Overhaul (Android · PC)**:
  - Refactored `Header` in G style so back & action icons sit cleanly borderless at scroll top and smoothly morph into luminous floating frosted pills (`22dp` blur + soft elevation shadow) when scrolling.
  - Updated `Dock` in G style (`unifiedG`) to use a soft neutral translucent active-tab capsule (`0x15000000` light / `0x26FFFFFF` dark) matching One UI 8.5/9.0 Phone/Settings navigation bars and smoothly slide the floating bottom tab pill away while scrolling down.
- **Solid Rotating CD Cover Pill Positioned Above Search (Android · PC)**:
  - Removed the center spindle hole from the remote active-peer CD pill so full circular album artwork rotates cleanly, and positioned the circular pill directly above the Search button (above the Search button on A-style, above the rightmost Search slot on G-style, above the right-rail stack on foldables, and at bottom-right on tablet/PC).
- **Override Reliability & Mobile↔PC CD Pull Fixes (Android · PC)**:
  - Fixed Android falsely reporting remote Spotify Connect playback (`!onThisPhone()`) as `playing = true` via `Player.playingLocally()`, preventing remote playback from hiding the spinning CD pill.
  - Fixed PC `handlePullRequest` field mapping (`senderId`/`senderHost`/`senderPort`/`senderPlatform`/`ff`), populated multi-interface IPs on pull-back, and pre-warmed `SpotifyWeb` on pull taps.
- **Smooth Translucent Liquid Glass Override Pill & Zero-Stall Sucks (Android · PC)**:
  - Replaced dark charcoal dock tinting and heavy screen dimming with clear translucent Liquid Glass refracting live `NowPlaying` artwork (`bgNode`), zero per-frame allocations (`ovOuterPill`), spring-eased hover shrinking (`ovHoverSpring`), and instant cover suck-in on release.
- **Wide Foldable Cover Screen Right-Rail Option & Safe Area (Android)**:
  - Added **Right-side buttons on wide cover screen** (`cover_right_rail`) in Settings → Appearance/Interface, grouping tabs/search/actions along the right safe edge (`sideInset()` reserved) just like unfolded foldables.

<table>
<tr>
<td width="50%"><img src="images/pc-override-pill-hover.png" alt="Prism Windows PC Liquid Glass Pill Hover with Lyrics Open"></td>
<td width="50%"><img src="images/pc-remote-cd.png" alt="Prism Windows PC Remote Active-Peer Spinning CD Pill"></td>
</tr>
<tr>
<td align="center">Cover Long-Press Liquid Glass Pill &amp; Color Wave over Open Lyrics (9.5 A1A7 PC)</td>
<td align="center">Remote Active-Peer Spinning Liquid Glass CD Pull Pill (9.5 A1A7 PC)</td>
</tr>
<tr>
<td width="50%"><img src="images/pc-lyrics-editor.png" alt="Prism Windows PC Local Lyrics &amp; Template Editor"></td>
<td width="50%"><img src="images/pc-override-suck.png" alt="Prism Windows PC Override Suck-in &amp; Foldable Icon"></td>
</tr>
<tr>
<td align="center">Local Lyrics Editor &amp; Template Check (9.5 A1A6 PC)</td>
<td align="center">Override Suck-In Handoff &amp; Foldable Target Status (9.5 A1A6 PC)</td>
</tr>
<tr>
<td width="50%"><img src="images/pc-override-drag.png" alt="Prism Windows PC Long-Press Cover Override"></td>
<td width="50%"><img src="images/pc-recap.png" alt="Prism Windows PC Ranked Artists Recap"></td>
</tr>
<tr>
<td align="center">Long-Press Cover Drag-Up Override (PC)</td>
<td align="center">Ranked Top Artists &amp; Tracks in Recap (PC)</td>
</tr>
<tr>
<td width="50%"><img src="images/pc-devices.png" alt="PC Audio Device Icons"></td>
<td width="50%"><img src="images/a1a4_recap_ranked_artists.png" alt="Android Ranked Artists Rows"></td>
</tr>
<tr>
<td align="center">Expanded Hardware &amp; DAC Icon Catalog (PC)</td>
<td align="center">Ranked Top Artists Rows (Android)</td>
</tr>
</table>

<div align="center">
<img src="images/a1a4_device_icons.png" width="820" alt="Android Image-1 Hardware &amp; DAC Icon Grid">
</div>
