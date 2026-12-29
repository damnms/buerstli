# Changelog

All notable changes to Bürstli are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.26.0] - 2026-12-29

### Added
- Philips Sonicare 6500 and 7100: brushing history with date, mode and the time at too high
  pressure, and a live pressure warning. Experimental, waiting for a test.

### Changed
- Philips Sonicare 7100 (HX742X): reading is confirmed by broetchenrackete36, thanks!

## [0.25.0] - 2026-12-28

### Added
- Philips Sonicare 6500 and 7100 (HX741X, HX742X), read-only: battery, status, mode, intensity,
  brushing time and brush head wear. These brushes speak a protocol of their own ("Condor") and
  want to be paired once. Experimental, waiting for a test.

## [0.24.0] - 2026-12-23

### Added
- Xiaomi MES613: with its bindkey (optional), Bürstli reads the battery level just by listening,
  without a login – confirmed by El3ctro99, thanks! Whatever else the brush broadcasts goes into
  the log for nerds, decrypted.

### Changed
- The log for nerds keeps more lines and repeats itself less.

## [0.23.0] - 2026-12-23

### Added
- Xiaomi Electric Toothbrush Pro MES613, read-only: battery, charging and firmware, with the
  brush's token – researched and confirmed by El3ctro99, thanks!

### Changed
- Oral-B: Bürstli understands the brush's live pressure (too low, fine, too high, as its ring
  shows it). Shown once connecting while brushing is confirmed to work.
- Built with Compose 1.13 and Material 3 1.5; the sliders use its current API, nothing changes
  on screen.

## [0.22.0] - 2026-12-16

### Added
- Laifen Wave Pro: the modes – strength, range and speed of each, as the official app sets
  them – shown, changed and used, each change read back from the brush.

## [0.21.0] - 2026-12-16

### Added
- Oral-B: switch the area timer off and on, tell the brush how long its head has been in use,
  switch the light while charging (and the rainbow on iO4/5), and go back to the brush's own ring
  colours – all as the official app does. The brush doesn't report its lights, so Bürstli says
  "sent" for those.

## [0.20.1] - 2026-12-16

### Fixed
- Oral-B: a mode taken off the button can be put back after reconnecting. Bürstli now offers
  the modes the official app offers for your iO series.

## [0.20.0] - 2026-12-15

### Added
- Oral-B: change the modes on the button, the area timer, the ring colour and "new brush head",
  as the official app does, each read back from the brush; Bürstli also sets the brush's clock.
  Experimental, waiting for a test.

## [0.19.2] - 2026-12-15

### Fixed
- Long values such as "New brush head in 86 days, or after 335 min of brushing" no longer squeeze
  against their label.

### Changed
- Oral-B: protocol notes now describe the settings the official app changes (modes, sector timer,
  ring colour, brush head reminder, clock) – groundwork for changing them in Bürstli.

## [0.19.1] - 2026-12-15

### Fixed
- Oral-B iO (and other newer Oral-B brushes): the brushing history stayed empty because the brush
  wants a key first. Bürstli now sends it like the official app – thanks to an iO6 owner's logs.
- Oral-B: the brush head reminder is read directly, so it shows up.

## [0.19.0] - 2026-12-14

### Added
- Laifen Wave Pro: change its settings and the brushing time, as the official app does, each
  change read back from the brush. Experimental – waiting for its owner's test.
- Laifen Wave Pro: live brushing time and firmware version.

### Fixed
- Laifen Wave Pro: the pressure warning came too early; it now follows the brush's own warning.

### Changed
- Settings that Bürstli only shows now say so.

## [0.18.0] - 2026-11-05

### Added
- Oclean X Pro Elite, X Pro Digital and Z1: their brushing history too, experimental. The X Pro
  Elite keeps no year, so Bürstli takes the latest one that isn't in the future. Untested – reports
  welcome!

## [0.17.0] - 2026-11-05

### Added
- Oclean, experimental and read-only: model, firmware and battery; the X series also shows its
  brushing history with the score. Untested – reports welcome!
- Xiaomi T700, T700i and T501, experimental: read with the brush's key, which you enter and can
  remove again. Untested – reports welcome!
- Xiaomi: the nerd log shows decrypted frames; reports describe each frame in words.

### Fixed
- The notes on experimental brushes are right again: only Philips Sonicare also changes settings.

## [0.16.0] - 2026-11-04

### Added
- Philips Sonicare: sets the brush's clock to the phone's time when it is off, as the official app
  does, so new sessions get the right date. Untested on a real brush.
- README: the Sonicare 7100 (HX742X) protocol is written down – testers wanted!

## [0.15.0] - 2026-11-04

### Added
- Philips Sonicare: live pressure warning while brushing, as in the official app. Untested on a
  real brush – reports welcome!
- Xiaomi T500, experimental: brushing, score of the last session, battery and brush head wear,
  from what the brush broadcasts. Untested – reports welcome!
- Recognizes every toothbrush in Xiaomi Home's device catalog: 25 models, from Xiaomi, Mijia
  and partner brands.

## [0.14.0] - 2026-11-04

### Added
- Philips Sonicare: model, firmware, brushing history (reading deletes nothing), switch mode and
  intensity; Max Care, Comfort, Polish. From the official app, untested – reports welcome!

### Changed
- The diagnostics log names the characteristic of each read, write and notification.

### Fixed
- Philips Sonicare: mode names follow the model; some had Sensitive and Tongue Care swapped.

## [0.13.0] - 2026-11-04

### Added
- Oral-B: battery, brushing history and when a new head is due. Bürstli connects briefly while
  the brush is idle; reading deletes nothing.
- Oral-B: exact iO series (iO 4–10), more iO models, Gentle White, pause. All from the official
  app, untested on a real brush – reports welcome!

### Fixed
- Oral-B: unknown iO models showed wrong mode names; mode 7 on older brushes is Pro Clean.

## [0.12.0] - 2026-11-04

### Added
- Laifen Wave: switch flight mode in the app, see the firmware version.
- Laifen Wave SE and Kids TC51, experimental: battery, brushing time and switches. Reports welcome!
- Laifen Wave Pro: also shows flight mode, the 30-second nudge and high frequency.

### Fixed
- Laifen Wave Pro: brushing times over 4 minutes showed wrong.

## [0.11.0] - 2026-10-31

### Added
- Reports for nerds: “record until I stop”, chosen before the start, listens for up to 10 minutes,
  e.g. a whole brushing session. The screen stays on while a report is recorded.

### Fixed
- A report now ends as soon as the brush disconnects, instead of waiting out its time.
- Experimental brushes showed the report button twice.

## [0.10.0] - 2026-10-31

### Added
- Recognizes the Xiaomi T501.

### Changed
- Philips Sonicare: confirmed on a real DiamondClean 9000 – thanks to my awesome brother! Other
  Sonicare models stay experimental.

## [0.9.0] - 2026-10-30

### Added
- Recognizes Oclean and Xiaomi (T500, T700, T700i) brushes.
- "My brush isn't supported": pick any brush from the devices nearby and record a report for it
  (Playbrush, usmile, Ailoria, MOVA, Tesla, …). Reports now include service data, too.

### Fixed
- Privacy: reports could show part of the brush's Bluetooth address in raw bytes.

## [0.8.0] - 2026-10-30

### Added
- Laifen Wave Pro (LFTB02): experimental support that only listens – battery, brushing time,
  brushing or idle, pressure warning, and its Pro features as a display. Built on what the Home
  Assistant integration UrbanTechIO/Laifen confirmed on a real Wave Pro and on the frame format
  described by laifen-toolbox. Other brushes named LFTB02 may show nothing: please send a report.

## [0.7.0] - 2026-10-30

### Added
- Oral-B (iO, Genius, Smart, Pro, Triumph): experimental support that only listens to what the
  brush broadcasts, without connecting – status, mode, brushing time, pressure and mouth area.
  Oral-B brushes don't broadcast their battery level. Built on oralb-ble, the library behind Home
  Assistant's Oral-B integration, and tested against real recordings from its test suite.

## [0.6.3] - 2026-10-30

### Changed
- Updated tools and libraries (Kotlin 2.4, Gradle 9.8, Android Gradle Plugin 9.5, Compose
  2026.09). If anything behaves differently, please report it.
- Targets Android 17 and uses its new Bluetooth connection API there.

### Fixed
- Privacy: the "For nerds" log no longer shows the address part of brush names (e.g.
  "LFTB01-P-XXXX"), so it can be shared safely, too.

## [0.6.2] - 2026-10-29

### Fixed
- Privacy: brush reports could still contain the brush's Bluetooth address – Laifen brushes put
  it, byte-reversed, into their radio packets and partly into their name. It is now masked
  everywhere in the report. If you shared a report before, it may contain the address.
- Reports listed successful subscriptions as "no answer".

## [0.6.1] - 2026-10-29

### Added
- Install and stay up to date with Obtainium, straight from the GitHub releases (see README).

### Changed
- The fine print in the app now also says that Bürstli has nothing to do with Philips or Oral-B.

## [0.6.0] - 2026-10-29

### Added
- Philips Sonicare (classic models such as DiamondClean, Prestige, ExpertClean, Kids):
  experimental, read-only support for battery, status, mode, intensity, brushing time and brush
  head wear. Built on the protocol research of philips_sonicare_ble, not yet tried with Bürstli –
  if something looks off, use "Record a report for this brush".
- "Record a report for this brush" works for every connected brush, not only unknown ones.

## [0.5.0] - 2026-10-29

### Added
- Found a toothbrush Bürstli can't control yet (Philips Sonicare, Oral-B, other Laifen models)?
  Bürstli now says so and can record a report in about a minute – it only listens, nothing on the
  brush is changed – to send by messenger, e-mail or on GitHub. This is brand new and hasn't met a
  real Sonicare or Oral-B yet, so feedback is very welcome.
- "Use this mode" on every mode card: switch modes from the phone instead of pressing the
  button again and again.
- The README and the app explain the hidden fourth mode: the Laifen Wave only offers its
  strongest mode while high frequency is on, which as far as is known can't be switched on at
  the brush.

### Changed
- Saving a mode's settings also makes it the active mode – that's how the brush works – and the
  button now says so ("Save and use").
- Mode 4 can only be used or changed while high frequency is on, and turning high frequency off
  while in mode 4 switches to mode 3 first, as in the official app.

### Fixed
- Laifen LFTB01-SE and LFTB01-C are no longer treated as a Wave V1; according to laifen-toolbox
  they use a different protocol.

## [0.4.0] - 2026-10-29

### Added
- 30-second nudge on/off.
- High frequency on/off; mode 4 says when it isn't used.
- Start and stop brushing from the phone.
- Flight mode is shown as a switch (read-only: it can only be changed on the brush).

## [0.3.2] - 2026-10-29

First public release. Bürstli talks to your Laifen Wave (LFTB01) over Bluetooth – no account,
no internet permission, no data leaving your phone.

### Added
- Find and connect to a Laifen Wave (LFTB01) and show battery, active mode, flight mode and the
  settings of all four modes.
- Change strength, range and speed of every mode.
- Show and change the brushing time (1–5 minutes in half-minute steps).
- Every change is only reported as saved once the brush itself reports the new value.
- Unsaved changes survive the brush falling asleep.
- "For nerds: log" with timings of every Bluetooth step. Stays on the phone; copy it to report
  problems.
- German and English.

### Changed
- Connecting takes about 2 seconds: Bürstli asks the brush for its state instead of waiting up
  to 10 seconds for it.

### Fixed
- Saving no longer shows "ignored" or "connection lost" when it actually worked.

## [0.1.0] - 2026-10-29

### Added
- Internal preview: find and connect to a Laifen Wave (LFTB01) and show its status.
