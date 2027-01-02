<p align="center"><img src="art/Samtaka.png" width="140" alt="Samtaka icon"></p>

# Samtaka

A phone or tablet as a digital slate. It connects to a Zoom F8n Pro, or an F6 with a BTA-1 adapter, over Bluetooth, reads its timecode, runs it on
its own clock and shows the estimated error in milliseconds and frames. It only reads: it never changes anything on the recorder.

**[Download the app (APK)](https://github.com/Dthgrnds/samtaka/releases/latest/download/Samtaka.apk)** for Android 8 or later. A test version: try it before you use it on a job.

**[Try the demo](https://samtaka.app/demo/)** in your browser, without a phone or a recorder.

> **If you have version 0.3.0 or earlier:** uninstall it first. From 0.4.0 the app is signed with its own permanent key, and Android
> does not update across the change. The list of claps and the drift reports are lost, so share the reports first. This happens only once.

![The slate on a phone](docs/images/slate-landscape.png)

| Upright | Clap | Start screen |
|---|---|---|
| ![Upright](docs/images/slate-portrait.png) | ![Clap](docs/images/clap-flash.png) | ![Start screen](docs/images/home.png) |

- `core`: timecode, clock, recorder messages and a simulated recorder. No Android.
- `app`: the Android app. Package `app.samtaka`.
- `web`: the emulator. Open `web/index.html` in a browser; nothing to install. `emulators` has every version as one file.

The error is also shown in frames, rounded up, as "0.26 frame".

The frame of film shows the frame rate, and the sign beside it where the rate comes from: a chain for the recorder, a broken
chain when the recorder is away, a person when you have set it by hand. The sign is red when the slate and the recorder differ.

## Drift without the recorder

When contact is lost, the slate runs on the phone's clock. When the same recorder is connected again, the app compares the two
for about 12 seconds and reports:

| Row | Example |
|---|---|
| Without contact | 2 h 0 min |
| Drift, with its margin | +144.2 ms, ±8.3 |
| In frames | +3.60, ±0.21 |
| Drift rate | +20.02 ppm, ±1.16 |
| Per hour | +72.1 ms, +1.802 frame |
| One whole frame off after | 33 min |
| Slate's own estimate | ±228 ms, was enough |

- **+** means that the phone runs fast. ppm is millionths: 1 ppm is 3.6 ms an hour.
- Half an hour or more gives a useful result. If the drift is within its margin, the report says that it is too little to measure.
- It works also if Android closes the app meanwhile, but not if the phone is restarted.
- It cannot be measured if the recorder's timecode or frame rate was changed. If the recorder was switched off, its clock may run
  less exactly then, and that is included in the result.
- The last 50 reports are kept, and can be shared as text.
- In 540 simulated absences the drift was within the stated margin every time. A real recorder has not been measured yet.

The slate can be black or white. The screen does not turn while the timecode is frozen. There is no button for leaving the slate: go back twice within
4 seconds, or hold the name samtaka for a second.

**Die hard mode (experimental, from 0.6.2)** reads the phone's temperature while the recorder is away and draws how the drift changes with it, with 95 % limits. After two measurements it can also correct the slate while it runs by itself. It is off until you turn it on, near the bottom of the start screen. Check it against your recorder before you rely on it.

## Language

The app starts in English, whatever language the phone uses. Swedish can be chosen near the bottom of the start screen.

## Updates

The app looks for a newer version when you tap **Check for updates**, or once a day if you say yes when it asks. It only reads a version number
from samtaka.app and sends nothing about you or the phone. The browser downloads the new version, and Android asks before it installs.
The daily check can be turned off. [Privacy](https://samtaka.app/privacy)

## The clap

A sound from the built-in speaker: 1 kHz, 3 kHz, rising from 2 to 4 kHz, or a classic clapper. It lasts 40, 80 or 160 ms, at 25, 50 or 100 % volume,
whatever the phone's own volume is. 1 kHz, 80 ms and 100 % is the normal choice. The phone needs some time before the
sound is heard. The app measures it at every clap, and the flash and the frozen timecode belong to the moment of the
sound, not of the press. The first clap uses a common value, 60 ms. Claps are listed with timecode, error, scene, take and date.

## Build and test

```
export JAVA_HOME=/opt/homebrew/Cellar/openjdk@17/17.0.21.1/libexec/openjdk.jdk/Contents/Home
./gradlew --parallel :core:test :app:testDebugUnitTest :app:assembleRelease
node web/test.js
```

The app is written to `app/build/outputs/apk/release/app-release.apk`, screenshots to `app/build/screens`.

## The error in ms

The recorder sends its timecode as whole frames every 60-90 ms, and each message is late by an unknown time. The slate
uses the messages that were least late and adds up:

| Part | From |
|---|---|
| Radio delay | Half the fastest round trip to the recorder in the last minute; 15 ms if not measured |
| Spread | How closely the four best messages of the last 10 s agree |
| Drift | 30 ppm of the time since the last message: 1.8 ms a minute, 108 ms an hour |
| Correction | What is left while the slate moves slowly to a better value |

**Not included, because the phone cannot see them:** the time the recorder needs before it sends, and the time the
phone's screen needs to show the picture. Film phone and recorder together and enter the difference as a correction.
The error is therefore an estimate until it has been measured on a real recorder.

Green is less than half a frame, yellow less than one frame, red more or not known.

## Not done

- The F6 with BTA-1 is built from measurements by others ([LifoSuello/F6-Remote](https://github.com/LifoSuello/F6-Remote), MIT) and has not been tried on an F6.
- Tested phones: Google Pixel 8 Pro, Samsung Galaxy S22 5G and S9. The error has not been measured against a camera yet.
- Does the recorder's timecode message carry the frame it is sent in, or an older one? The film test answers that.
- No jam-sync by cable (LTC), no iOS, no Google Play key.

## License

Free to use, also on paid jobs, and free to change and share. **Nobody may sell it**, or a service that is mainly this app. In legal terms: MIT with the
[Commons Clause](LICENSE). That makes the code open to read and use, but not "open source" in the strict sense. The names and logos Liuku, Samtaka and Tilvik are not
included. Thanks to the projects in [NOTICE](NOTICE).
