# Bürstli 🪥

[![Build](https://github.com/damnms/buerstli/actions/workflows/build.yml/badge.svg)](https://github.com/damnms/buerstli/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/damnms/buerstli)](https://github.com/damnms/buerstli/releases/latest)
[![License: GPL-3.0](https://img.shields.io/github/license/damnms/buerstli)](LICENSE)

**Open-source Android app for Bluetooth toothbrushes. No account. No internet permission. No nonsense.**

Works with brushes from **Laifen, Oclean, Oral-B, Philips Sonicare and Xiaomi** – the Laifen Wave is
tested on a real brush, the Sonicare DiamondClean 9000 confirmed, the others are experimental.
Any other brush can record a report, so it can be added.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Bürstli connected to a Laifen Wave: battery, start button, 30-second nudge, high frequency and brushing time" width="280">
</p>

The official app wants you to register with an e-mail address or phone number and confirm a
verification code. To adjust a toothbrush. Bürstli doesn't. It talks to your brush over
Bluetooth, and that's it — the app doesn't even have the permission to access the internet.

> *Bürstli* is Swiss German for "little brush". Rhymes with *Brötli*. Pronounce it however you like.

## Supported brushes

| Brand | Model | Status | What you see |
|---|---|---|---|
| [Laifen](docs/LAIFEN.md) | Wave (LFTB01) | ✅ tested | battery, modes, brushing time, start/stop, the [hidden fourth mode](docs/LAIFEN.md#the-hidden-fourth-mode) – and you can change them |
| | Wave Pro | 🧪 experimental ³ | battery, brushing time, brushing/idle, pressure warning; changing settings, brushing time and modes |
| | Wave SE, Kids TC51 | 🧪 experimental | battery, brushing time, brushing/idle, settings |
| [Oclean](docs/OCLEAN.md) | X series (X, X Pro, X Ultra, X Pro Elite, …), Z1 | 🧪 experimental | battery, brushing history, score |
| | other Oclean models | 🧪 experimental | model, battery |
| [Oral-B](docs/ORAL-B.md) | iO, Genius, Smart, Pro, Triumph | 🧪 experimental | status, mode, pressure, battery, brushing history; changing modes on the button, area timer, ring colour, brush head reminder, lights |
| [Philips Sonicare](docs/SONICARE.md) | DiamondClean, Prestige, ExpertClean, Kids, … | 🧪 experimental ¹ | battery, mode, intensity, brush head; switching mode and intensity |
| | 6500, 7100 (HX741X, HX742X) | 🧪 experimental ⁵ | battery, status, mode, intensity, brushing time, brush head, pressure, brushing history |
| [Xiaomi](docs/XIAOMI.md) | T500, T700, T700i, T501 | 🧪 experimental ² | brushing/off, score of the last session |
| | Electric Toothbrush Pro MES613 | 🧪 experimental ⁴ | battery, charging, firmware; with the bindkey, battery also without a login |
| | 20 more models in Mi Home | 🔍 recognized | a report |
| Any other brush | Playbrush, usmile, Ailoria, MOVA, Tesla, … | ✋ pick it by hand | a report |

¹ Reading confirmed on a DiamondClean 9000 – thanks to my awesome brother!
² The T700 and T501 broadcast encrypted: Bürstli needs the brush's key ([how to get it](docs/XIAOMI.md#bindkey)).
The T500 must have been set up with Mi Home once.
³ Reading confirmed by an owner's reports – thanks! Changing settings is new and waits for their test.
⁴ Reading confirmed by an owner – thanks! It gives its values only after a login: Bürstli connects for a moment and logs in with the brush's token
([details](docs/XIAOMI.md#token)). How owners get the token isn't confirmed yet.
⁵ Reading confirmed by the owner of a 7100 (HX742X) – thanks! Pressure and history are new and wait for a test.

Everything each brush shows, its Bluetooth name and what is still untested: follow the brand's link.

✅ **tested**: confirmed by an owner with Bürstli. 🧪 **experimental**: built from other people's
research verified on real brushes, or from what the official app does, not yet tried with Bürstli.
Experimental drivers only read – except the classic Philips Sonicare models, where Bürstli also switches mode and
intensity and sets the clock, as the official app does ([details](docs/SONICARE.md#writing)), and
the Laifen Wave Pro, where it switches settings and sets the brushing time and the modes
([details](docs/LAIFEN.md#wave-pro-writing)), and Oral-B, where it changes the modes on the
button, the area timer, the ring colour, the brush head reminder and the lights and sets the clock
([details](docs/ORAL-B.md#writing)).
🔍 **recognized**: Bürstli knows the brush and records a report for it. ✋ **any other brush**: pick
it from the list of nearby devices to record a report.

## Install

[<img src="docs/badges/obtainium.png" alt="Get it on Obtainium" height="60">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/damnms/buerstli)

**Recommended: [Obtainium](https://github.com/ImranR98/Obtainium).** It installs Bürstli straight
from the GitHub releases and keeps it up to date – no store, no account. With Obtainium installed,
tap the badge above on your phone, or add `https://github.com/damnms/buerstli` by hand.

**Or by hand:** grab the APK from [Releases](../../releases) and open it on your phone. You'll have
to look for updates yourself. No Google Play Services needed either way.

Tips:
- The brush only shows up while it's awake. Pick it up before tapping *Find my brush*.
- It can only talk to one app at a time. Close the official app (or nRF Connect) first.
- After a disconnect it may take up to a minute until the brush advertises again.

## Permissions

| Permission | Why |
|---|---|
| `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT` | To find and talk to the brush (Android 12+) |
| `ACCESS_FINE_LOCATION` | Android 11 and older only — the OS requires it for Bluetooth scanning |
| `INTERNET` | **not requested** |

## Help wanted: testers 🙋

Got a brush marked 🔍 or 🧪? You can help without any technical knowledge: open Bürstli, tap
**Find my brush**, then **Let's go**. Bürstli doesn't know your brush at all? Tap **My brush isn't
supported** and pick it from the list of Bluetooth devices nearby. Bürstli listens to your brush for
about a minute – it only reads, nothing on the brush is changed – and gives you a report to send by
messenger, e-mail or as a [GitHub issue](../../issues/new?template=new-brush.yml).

What a report would settle, per brand:

- **Laifen Wave Pro:** reading and switching the settings are confirmed – thanks! New: do the
  modes in Bürstli match the official app's, and does changing one change the brush? **Wave SE, Kids TC51:** does the screen fill, and does it match the
  official app? [What to check](docs/LAIFEN.md#to-check-on-a-real-brush)
- **Oclean:** model and battery for every Oclean, the brushing history for the X series and the Z1.
  Bürstli only asks for the data; it never sends the command the app deletes the history with.
  One report from an X or X Pro answers most of it. [What to check](docs/OCLEAN.md#to-check-on-a-real-brush)
- **Oral-B:** an iO6 owner confirmed status, mode, pressure, battery, the iO series, the brushing
  history and the brush head reminder, and changed the modes on the button and the ring colour –
  thanks! New and waiting for a test: area timer on and off, the brush head's age, the lights.
  One report from an older Genius or Smart would settle the rest.
  [What to check](docs/ORAL-B.md#to-check-on-a-real-brush)
- **Philips Sonicare 6500 and 7100 (HX741X, HX742X):** reading is confirmed on an HX742X –
  thanks! New: does the brushing history show up with the right dates, and does the pressure warning
  work? Nobody has tried a 6500 (HX741X) yet. [What to check](docs/SONICARE.md#to-check-on-a-condor-brush)
- **Xiaomi:** the T500, T700, T700i and T501 have drivers that only listen. The T700 and T501
  broadcast encrypted; with the brush's key ([how to get it](docs/XIAOMI.md#bindkey)) Bürstli reads
  them – brush once, then copy the nerd log. **MES613:** reading is confirmed –
  thanks! New: with its [bindkey](docs/XIAOMI.md#bindkey) Bürstli also reads the battery level just by listening. Tell us where
  you found the [token](docs/XIAOMI.md#token). A report from any other Xiaomi shows whether it can be
  read without Mi Home. [What to check](docs/XIAOMI.md#to-check-on-a-real-brush)

## For developers

```sh
./gradlew test lintDebug assembleDebug
```

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): how the code is split, and why.
- [CONTRIBUTING.md](CONTRIBUTING.md): adding a brush, the changelog, releasing
  (`scripts/release.sh`).
- [docs/](docs/README.md): the protocol notes per brand, with where every value comes from.

Releases are built by GitHub Actions when a tag `v*` is pushed. The workflow expects these
repository secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

## Credits

The protocol knowledge comes from earlier interoperability work, which deserves all the credit:

- **Laifen:** [UrbanTechIO/Laifen](https://github.com/UrbanTechIO/Laifen) (Home Assistant
  integration) and [marc-alexis-com/laifen-toolbox](https://github.com/marc-alexis-com/laifen-toolbox)
  (Linux CLI).
- **Oclean:** [deniskie/ha-oclean-integration](https://github.com/deniskie/ha-oclean-integration)
  (Home Assistant integration, MIT), whose tests and issues provide our real Oclean frames.
- **Oral-B:** [Bluetooth-Devices/oralb-ble](https://github.com/Bluetooth-Devices/oralb-ble) (the
  library behind Home Assistant's Oral-B integration, MIT), whose test suite provides the real
  advertisements our tests use.
- **Philips Sonicare:** [mtheli/philips_sonicare_ble](https://github.com/mtheli/philips_sonicare_ble)
  (Home Assistant integration, MIT).
- **Xiaomi:** [Bluetooth-Devices/xiaomi-ble](https://github.com/Bluetooth-Devices/xiaomi-ble)
  (Apache-2.0) and [custom-components/ble_monitor](https://github.com/custom-components/ble_monitor)
  (MIT), whose tests provide our real Xiaomi frames. The MES613's login and messages:
  [El3ctro99](https://github.com/El3ctro99)'s
  [MES613-BLE-SDK](https://github.com/El3ctro99/MES613-BLE-SDK) (GPL-3.0-only), whose test vectors our
  tests use, and [orangeboyChen/hass-miot-ble](https://github.com/orangeboyChen/hass-miot-ble) (MIT),
  which it builds on.

For Laifen's newer brushes, Oclean, Oral-B, Philips Sonicare and Xiaomi, the official apps were also
studied to understand the protocol; the [protocol notes](docs/README.md) say what comes from where.
No code was copied from any of them, and none from an official app.

## How this was made

Bürstli was written with the help of an AI assistant (Claude). For the Laifen Wave, the protocol
was verified step by step on a real brush, and the parser is tested against packets captured from
that brush. The Philips Sonicare drivers were confirmed on a real DiamondClean 9000 and a 7100. Everything else
is built on other people's research or on what the official app does (see Credits), and stays
experimental until an owner confirms it.

## Legal

This is an independent interoperability project. It is not affiliated with, endorsed by or
supported by Laifen, Philips, Procter & Gamble (Oral-B), Xiaomi or Oclean. "Laifen", "Laifen Wave",
"Philips", "Sonicare", "Oral-B", "Xiaomi", "Mijia" and "Oclean" are trademarks of their respective
owners and are used here only to describe compatibility. Tools by others that the docs point to
(e.g. for a Xiaomi key) are not part of Bürstli; Bürstli has no rights or duties regarding them. Use at your own risk – worst case, your toothbrush forgets its favourite
settings.

## License

[GPL-3.0](LICENSE). Fork it, improve it, share it — but keep it open. Nobody gets to turn this
into yet another closed app that wants your phone number.
