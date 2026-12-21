# Oral-B: protocol notes

Status: experimental (`OralBPassiveDriver`): listens, and connects only briefly to read the battery,
the brushing history and the brush head reminder.
First tried by an owner of an iO6 with Bürstli 0.18.0 ([#15](https://github.com/damnms/buerstli/issues/15)):
see [seen on a real brush](#seen-on-a-real-brush).

Two sources, and every value below says which one it comes from:

- **oralb-ble** – [Bluetooth-Devices/oralb-ble](https://github.com/Bluetooth-Devices/oralb-ble)
  (MIT), the library behind Home Assistant's Oral-B integration. Verified on many real brushes;
  its test suite provides the real advertisements in our tests.
- **app** – the official Oral-B app (Android, version 10.8.1; the access key and the
  [settings](#settings--app-1092) from 10.9.2), studied to understand the protocol.
  Sound because it is what the vendor's own app does, but **not seen on a real brush yet**. Where
  it disagrees with oralb-ble, the app wins (ADR-6), and the table says so.

No code was copied from either; this file describes the protocol in our own words.

## What Bürstli shows

| Models | Recognized by | Status | Shows |
|---|---|---|---|
| iO, Genius, Smart, Pro, Triumph | manufacturer data of Procter & Gamble in the broadcast | 🧪 experimental: listens, connects briefly for what it doesn't broadcast; **changes settings** (exception to ADR-6, see [writing](#writing)) | status, mode, brushing time, pressure, mouth area, exact iO series, battery level, brushing history, brush head reminder; change: modes on the button, area timer, ring colour, new brush head; sets the clock |

## Advertisements

Manufacturer data, company id `0x00DC` (Procter & Gamble). Byte positions after the company id:

| Byte | Meaning | Source |
|---|---|---|
| 0 | protocol version (1–9) | oralb-ble, app |
| 1 | model id, see below | oralb-ble, app |
| 2 | software version | app |
| 3 | state, see below | oralb-ble, app |
| 4 | bit 7 high pressure, bit 3 power button, bit 2 mode button | oralb-ble, app |
| 5–6 | brushing time: minutes, seconds | oralb-ble, app |
| 7 | mode, see below | oralb-ble, app |
| 8 | bits 0–2 sector (0 none, 1–6, 7 = last), bits 3–5 a "smiley" (not used) | oralb-ble, app |
| 9 | up to protocol 7: sector timer; **from protocol 8: iO series** | oralb-ble; series: app |
| 10 | number of sectors (only in the 11-byte form) | oralb-ble, app |

### Model ids (byte 1)

| Id | Model | Source |
|---|---|---|
| 0–2 | Triumph D36 | oralb-ble, app |
| 32–34 | Genius D701 | oralb-ble, app |
| 39–41 | Smart D700 | oralb-ble, app |
| 48–50, 54 | iO | oralb-ble, app |
| 52 / 53 | iO Series 4 / iO Series 5 | oralb-ble, app |
| 64–70 | Smart D21 | oralb-ble, app |
| 80–87 | Pro D601 | oralb-ble, app |
| 112–114 | Genius X D706 | oralb-ble, app |
| 117–119 | Genius X D706 | oralb-ble only |
| 165 / 166 | iO ("HCB Galaxy iO5" / "HCB ePlatform") | app |

The app also knows 63, 127 and 255 as "experimental" prototypes; Bürstli ignores them. Its own
names for the iO ids (10.9.2): 48 `SONOS_X_MODE`, 49 `SONOS`, 50 `SONOS_BIG_TI`, 52 `SONOS_G4`,
53 `SONOS_G5`, 54 `SONOS_EPLATFORM` (the iO6 seen in #15), 165 `HCB_G5`, 166 `HCB_EPLATFORM`.
"Galaxy" are 52, 53 and 165; "ePlatform" 54 and 166.

### iO series (byte 9, protocol 8 and later) – app

1 iO 9 · 2 iO 8 · 3 iO 7 · 4 iO 6 · 5 iO 5 · 6 iO 4 · 16 iO 10. Bürstli only uses it for iO
models (or unknown ones). The real oralb-ble advertisement `08-36-…-01-00` thereby reads as iO 9.

### State (byte 3)

| Value | Meaning | Bürstli shows | Source |
|---|---|---|---|
| 1, 2 | initializing, idle | standby | oralb-ble, app |
| 3 | brushing | brushing | oralb-ble, app |
| 4 | charging | charging | oralb-ble, app |
| 5, 6, 8, 10 | setup, menu, about to start, post-brushing statistics | standby | oralb-ble, app |
| 7 | on the charger, charging not allowed | nothing | app |
| 9 | **paused** | paused | app; oralb-ble says "off" |
| 115, 116 | sleeping, transport mode | off | oralb-ble, app |
| 113, 114, 117 | factory tests | nothing | app |

### Mode (byte 7)

The **protocol version** decides the numbering, not the model (app). oralb-ble picks it by model,
so an iO it doesn't know by id got the old names.

- Protocol 1–5: 0 off · 1 Daily Clean · 2 Sensitive · 3 Massage · 4 Whitening · 5 Deep Clean ·
  6 Tongue Clean · 7 **Pro Clean** (app; oralb-ble says "turbo").
- Protocol 6 and later: 0 Daily Clean · 1 Sensitive · 2 Gum Care · 3 Whitening · 4 Intense ·
  5 Super Sensitive · 6 Tongue Clean · 7 off · 8 settings · 11 Smart Adapt · 12 **Gentle White**
  (app). The app calls them internally clean, soft, massage, polish, turbo, soft plus, tongue;
  the names above are the ones on the brush, as oralb-ble uses them.

## Battery level (short connection)

Service and characteristics use the base `A0F0xxxx-5047-4D53-8208-4F72616C2D42`. The battery
is in characteristic `FF05` (read). oralb-ble reads it over a short active connection; a user
reports for iO10/iO Sense that no pairing or bonding is needed.

Layout of `FF05` by protocol version (app):

- 1–3: one byte, the level in percent;
- 4–7: four bytes, byte 0 & `0x7F` = level, bytes 1–2 seconds left (big-endian);
- 8 and later: at least three bytes, byte 0 & `0x7F` = level, bytes 1–2 seconds left
  (little-endian), optional voltage, current and temperature after that.

Reading byte 1 instead of byte 0 gives values like 189 %, as an ESPHome example in the Home
Assistant forum shows.

What Bürstli does: once it heard the brush idle or charging and has no battery level yet, it
stops listening, connects, reads `FF05` and disconnects; then it listens again. Not while
brushing or paused: a user in the Arduino forum reports that the connection drops when brushing starts. At most
two tries per listening, a minute apart. The brush doesn't advertise while connected, so live
values pause for those few seconds.

## Brushing history (same short connection) – app

To read session *n* (0 = newest), the app writes `02 n` ("read data") to `FF21` and then reads
`FF29`. From protocol 7 the brush takes that only after the access key: see
[access control](#access-control). Reading deletes nothing; the app itself remembers which sessions it already has.
Bürstli reads sessions 0, 1, 2, … and stops at session id 0, at the app's "no data" filler (every
byte `0x44`), or after 30 (newer brushes keep 30). If a later read fails, it keeps what it got.

Byte positions in `FF29` (little-endian; time in seconds since 2000-01-01 by the brush's clock):

| | protocol 1–5 (16 bytes) | protocol 6–7 (21) / 8–9 (23) |
|---|---|---|
| start time | 0–3 | 0–3 |
| session id (low 13 bits) | 14–15 | 4–5 |
| set brushing time (low 13 bits; top 3: sectors) | 12–13 | 6–7 |
| brushing time | 4–5 | 8–9 |
| mode (numbering by protocol, as above) | 7 | 19 |
| high pressure, tenths of a second | 8–9 (×10 up to protocol 3) | 10–11 |
| battery at the end | 11 | 20 |

The app also reads low pressure, pressure events, average and maximum pressure and, from
protocol 8, tongue time; Bürstli doesn't show those. The brush's clock is set by the official app;
before 2015 Bürstli assumes it never was and shows no date.

## Live pressure (`FF0B`)

From the official app 10.9.2 (`ep1.N` → `PressureDataWithMotor`), checked against an nRF
Connect log of an iO6 pushed to red and let go (#16). Notifies about every 50 ms while brushing;
10 bytes, 16 bit values little-endian:

| Bytes | |
|---|---|
| 0 | the brush's own state: `00` too low (white), `01` fine (green), `02` too high (red) |
| 1–2 | timestamp |
| 3–4 | force, signed (unit not known; the session statistics count in 100 mN) |
| 5–6 | motor angle in 1/100 °: 28.00 normally, 20.00 while too high (the brush backs off) |
| 7–8 | motor target value |
| 9 | identifier |

In the log the state follows the force with the brush's own thresholds and some hysteresis:
`01` from about 830 up, `02` from about 2700, back to `01` and `00` when let go. Depending on the
brush type the app reads a second 10-byte form instead (`PressureData`: two timestamped force
records; which types, not traced); not seen on a brush yet. Bürstli decodes it
(`OralBCodec.livePressure`) but doesn't connect while brushing yet: in the same log a connection
made while the brush was running streamed, one made before switching it on was dropped by the
brush 2 s after subscribing – to be confirmed by the owner.

## Access control – app, seen on a real iO6

Right after connecting, the app writes `4D 47 53` (ASCII "MGS") to `FF10` ("access control"), for
brushes with protocol 7, 8 or 9 only (`Brush.supportsAccessControl()`; app 10.9.2). Until then
such a brush refuses every write to `FF21` with GATT status 8 (insufficient authorization) –
reading works without it. A real iO6 (protocol 8) did exactly that with Bürstli 0.18.0. The app
doesn't pair or bond; there is no `createBond` in it.

Bürstli writes the key before its first session request, for protocol 7 to 9 like the app.

## Brush head reminder (same short connection) – app

`FF2D` is readable and also notifies; the app subscribes. A real iO6 answered the read
(`00 56 00 EF 4E 00 00 00 00`: on, 86 days, 20,207 s left) but sent no notification within three
seconds. So Bürstli reads it, and only if that gives nothing subscribes and waits up to 3 seconds.
Once per listening (not every brush has it).

| Byte | Meaning |
|---|---|
| 0 | state. Up to protocol 6: `00`/`01` on (counted by the brush / by the app), `FF` off. From protocol 7: `FF` off, `FE` interval, `00` on, `01` reset, `02` snoozed, other values a stage |
| 1–2 | days left |
| 3–4 | brushing seconds left |
| 5–8 | from protocol 7 (9 bytes in total; 5 before): days and seconds since the reminder came up |

Bürstli shows days and brushing time left unless the reminder is off; "interval" it treats as off
too, because the app doesn't say what the numbers mean then.

## Writing

Exception to ADR-6, decided by the maintainer after the iO6 owner confirmed the reading
(Bürstli 0.20.0). Bürstli writes exactly what the official app 10.9.2 writes, only these, and
reads every setting back (ADR-2):

- the access key `4D 47 53` to `FF10` (protocol 7 to 9) at the start of every short connection;
- `02 n` to `FF21` for session *n* of the history;
- the **clock**, once per listening, where the brush has `FF22`: `26` to `FF21`, then `FF22` and
  `FF23` from the phone's clock and time zone;
- what the user changes, each as an announcement on `FF21` and the value
  ([settings](#settings--app-1092)): **modes on the button** (`29`, `FF25`; the choices are the
  official app's list for the iO series, see below; without one the modes aren't offered),
  **area timer** (`2A`, `FF26`; only the
  8-byte form, the same seconds for every area, 10–60 s in steps of 5 – Bürstli's choice – or
  off; back on after "off" it uses the app's four areas), **ring colour** (`2F`, `FF2B`, then
  `10 31`), **brush head** (`31`, `FF2D`: new, or in use for about 14, 30 or 60 days, like the app).

Exception to ADR-2, decided by the maintainer (0.21.0): the **lights** – while charging
(`10 70`/`10 71`), rainbow (`10 60`/`10 61`, iO 4 and 5 only) and "own ring colour off"
(`10 30`) – are sent as the app sends them, but no brush reports them back; the app only
remembers what it sent. Bürstli says "sent", never "saved", and remembers nothing.

A change waits for the next short connection; the adapter starts one at once (every 5 s at most)
while the brush is idle, and gives up after 2 minutes. `FF21` also takes commands that change or
reset the brush (in the app, `32` resets the settings, `34` is a factory reset, `F0` are debug
commands), so the codec builds only the ones above; a test checks every write. A user also
reports that writing to `FF06` resets the brush (the app calls it the button state); Bürstli never
touches it.

## Seen on a real brush

An iO6 (protocol 8, model id 54, `08 36 52 …`) with Bürstli 0.18.0, reports, logs and nRF Connect
in [#15](https://github.com/damnms/buerstli/issues/15):

- Recognized as **iO Series 6**: byte 9 = `04` is right for it. Status, mode, brushing time,
  sector and mode order (`FF25` = `00 01 03 02 04 …`) match the brush.
- **State 9 is a pause** (the app is right, not oralb-ble): pressing the power button during
  brushing gives 9, and brushing continues the same session.
- Pressure: the advertisement only says "too high" (bit 7), confirmed; the brush's white (too
  low) and green (fine) aren't in it. They are in `FF0B` ([live pressure](#live-pressure-ff0b)),
  but only over a connection while brushing.
- The short connection works; reading `FF05` too (byte 0 & `0x7F` = level, e.g. `0x39` = 57 %).
  Writing `02 00` to `FF21` failed with GATT status 8 → [access control](#access-control). The
  brush ends an idle connection itself after about 30 s.
- **With the access key (Bürstli 0.19.1) the history and the brush head reminder work**, also
  after a firmware update by the official app. Sessions from before the app set the clock show no
  date, later ones do.
- `FF2B`, `FF2D` and `FF2E` didn't show in the first report, but in all later ones. The brush's
  clock was never set (it had only met Bürstli).
- The brush names its characteristics itself (user descriptions, nRF Connect): `FF21` "Command
  Status", `FF22` "RTC", `FF23` "Timezone", `FF25` "Brushing Modes", `FF26` "Quadrant Times",
  `FF29` "Selected Data", `FF0A` "Smiley", `FF0D` "Motion Data Stream", `FF0E` "Dashboard Data
  Stream", `FF2B` "Color", `FF2D` "Refill", `FF2E` "Brushing Statistics", `FF81`–`FF85` "OTA …".

## To check on a real brush

- Live pressure: does a connection made while the brush is already running last, and does one
  made before switching it on always drop? That decides whether Bürstli can show white/green/red.
- The settings of 0.21.0: area timer off and on again, brush head age (does the Oral-B app show
  the new days?), the light while charging, the brush's own colours again.
- Does the history match the official app's (sessions, times, modes)? Are the session times
  right once the clock is set?
- "Too much pressure": the iO6 showed 1 s on nearly every session (bytes 10–11, tenths of a
  second, rounded). Does the official app show the same? Bürstli takes the brush's clock as UTC, since the app
  sets it from UTC and writes the time zone separately (`FF23`).
- Mode 7 on older brushes: Pro Clean (the app) or Turbo (oralb-ble)?
- Which products are model ids 165 and 166 (the app only says `HCB_G5` / `HCB_EPLATFORM`)?
- Brush head reminder in state `FE` ("interval"): what do the numbers mean then?

## Looking things up again

So nobody has to start from scratch: the source was the official app **10.8.1** (XAPK from
APKPure; the base APK is `com.pg.oralb.oralbapp.apk`). Flutter draws some screens, Bluetooth is
plain Java/Kotlin. `jadx --no-res` decompiles it (about 28,000 files); everything about the brush
is in `codes.alchemy.oralb.blesdk` (196 files, readable names):

- `data/characteristic/CharacteristicParser.java` – parsing of everything: battery, sessions,
  brush head, modes by protocol version.
- `data/characteristic/model/Advertisement.java` and `devices/model/Brush.java` – advertisement
  layout, model ids, iO series.
- `data/characteristic/model/` – one class per characteristic with its short UUID (base UUID in
  `Characteristic.java`); `Configure.java` and `Control.java` build the `FF21` commands.
- `devices/BluetoothInteractor.java` – what the app reads and writes, in which order (session
  sync, settings).
- Protocol versions are matched in the order UNKNOWN, V001 … V009 (the `WhenMappings` tables).

**10.9.2 is obfuscated** (most class names are two or three letters), but it needs no full
decompile: a targeted search of the DEX files with androguard takes seconds. Still readable are
`Brush` (the feature flags), `BrushModes`, `RefillReminder` and the short UUID strings
(`"FF25"` …) in the model classes; the others give themselves away by their `toString()`:
`MyColor` (`FF2B`), `BrushTimer` (`FF24`), `RTC` (`FF22`), `Timezone` (`FF23`), `TongueTime`
(`FF27`), `QuadrantTimer` (`FF26`), `Configure` and `Control` (`FF21`), `ConfigureDashboard`
(`FF2C`). The settings screen's view model writes each setting as a list of writes (`FF21`, then
the value); look for the callers of the GATT write methods.

## Reference: what else the app does (not used by Bürstli)

Read from the official app for later; nothing here was seen on a real brush. Under ADR-6 anything
that changes the brush waits for an owner who tries it.

**Characteristics** (`A0F0xxxx-…`): `FF04` state · `FF05` battery · `FF06` buttons (0 none,
1 power, 2 mode) · `FF07` mode · `FF08` brushing time · `FF09` sector · `FF0A` smiley · `FF0B`
pressure · `FF0D` motion sensor · `FF0E` dashboard data stream · `FF10` access control · `FF21`
commands · `FF22` clock · `FF23` time zone · `FF24` brushing timer · `FF25` mode list · `FF26`
sector timers · `FF27` tongue time · `FF28` pressure settings · `FF29` selected data · `FF2B`
ring colour · `FF2C` dashboard settings · `FF2D` brush head reminder · `FF2E` post-brushing
statistics · `FF81`–`FF85` firmware update.

**Commands to `FF21`** (hex):

- Reading (no change): `02 n` session *n*, `02 FA` / `02 FB` service data A / B, `01 n` a
  parameter, `04 n` calibration, `05 n` metadata (`01` device id, `02` business unit, `03` BLE
  profile, `04` device type, `05` PCBA, `06`–`08` software versions, `09` git hash, `0A` GCAS,
  `10` brush settings, `FF` iO type), `12 n` device colour. Sessions, service data and metadata
  are then read from `FF29`; where the others answer, the app code doesn't make clear.
  `31 n` keeps the connection open for *n* more seconds.
- Changing a setting is two writes: first announce it on `FF21` – the code alone from protocol 6,
  `37` + code before – then write the value to its own characteristic. Codes: `26` clock
  (`FF22`, `FF23`), `28` brushing timer (`FF24`), `29` modes (`FF25`), `2A` sector timers
  (`FF26`), `2B` tongue time (`FF27`), `2C` pressure settings (`FF28`), `2F` ring colour
  (`FF2B`), `30` dashboard (`FF2C`), `31` brush head reminder (`FF2D`).
- Direct: `03 n` clear a notification, `33 50`/`33 51` smart guide off/on, `47` flight mode,
  `50 n` first day of the week.
- **Destructive:** `32 52` resets the settings, `34 52` resets the brush to factory settings,
  `F0 n` are debug commands (among them erasing the session data).
- Brush commands ("Control") are `10` + command, see [settings](#settings--app-1092).

## Settings – app 10.9.2

What the official app changes on a brush and how. Bürstli uses all of it except the brushing timer
signals (`FF24`), smart guide and first day of the week ([writing](#writing)). The modes and the ring
colour were changed on an iO6 (#15). Every setting is the announcement on `FF21`
(above) immediately followed by the value on its own characteristic, as one list of writes; the
access key comes first on protocol 7 to 9.

| Setting | Announce | Value | Notes |
|---|---|---|---|
| Clock and time zone | `26` | `FF22`: seconds since 2000-01-01 UTC, 4 bytes LE · `FF23`: UTC offset in quarter hours, 1 byte (hours × 4 + minutes / 15) | written together, from the phone's clock |
| Modes the button cycles through | `29` | `FF25`: 8 bytes, mode numbers in order, the rest "off" (`07` from protocol 6, `00` before) | the iO6 had `00 01 03 02 04 07 07 07` |
| Sector ("quadrant") timer | `2A` | `FF26`: seconds per sector – 8 bytes, one per sector, unused `FF` (iO6: `1E 1E 1E 1E FF FF FF FF`); some protocols use 16 bytes, two per sector | "custom": the app splits a total time evenly over *n* sectors and spreads the rest; presets "professional" 4 × 30 s, "two minutes" 1 × 120 s; "off" (`QuadrantTimer.DISABLE`) writes `00 FF FF FF FF FF FF FF` on protocol 6 to 9 (the 8-byte form), 16 × `00` before |
| Brushing timer signals | `28` | `FF24`: 1 byte – the app writes `08` + `02` + `01` if its timer setting is on + `04` if the "quadrant timer visual" is on; when both are off it also switches the sector timer off | after a reset `0F`. The iO6 has no `FF24`; not used by Bürstli |
| Light ring colour | `2F` | `FF2B`: red, green, blue, identifier; then Control `10 31` | own colour off: `10 30` (back to the brush's colours), on: `10 31`; whether the own colour is on, the brush doesn't report – the app keeps it in its preferences. Only where `Brush.hasSmartRing()`: all iO ids above and Genius D701/D706, Smart D700. The iO6 had `FF 64 00 00` |
| Brush head reminder | `31` | `FF2D`: state, days (2 bytes LE), brushing seconds (2 bytes LE), from protocol 7 four more `00` | state `00`, *n* days, *n* × 240 s (two 2-minute sessions a day). The app asks how long the head has been in use: new (90 days, 21,600 s), about 14, 30 or 60 days (76, 60, 30 days left). It never writes "off" (state `FF`) |
| Light while charging | – | Control `10 70` off / `10 71` on | protocol 7 to 9 (`supportsChargeIllumination`). Not reported by the brush: the app remembers it (`CHARGE_ILLUMINATION`, on after a reset) |
| Rainbow light | – | Control `10 60` off / `10 61` on, `10 62` shows it | protocol 7 and 9, only the "Galaxy" ids 52, 53, 165 (iO 4 and 5; `supportsRainbowIllumination`). Not reported either (`RAINBOW_ILLUMINATION`) |
| Flight mode | `47` | – | in the SDK, but no screen of the app sends it; neither tongue time (`2B`, `FF27`) nor pressure settings (`2C`, `FF28`) |
| Smart guide | `33 50` off / `33 51` on | – | only protocol 3 can choose (`canAdjustSmartGuide`), 1–2 always use it |
| First day of the week | `50 n` | – | |

The app doesn't offer the modes the brush happens to have on its button, but a fixed list by iO
series (`SonosMetadata` variant, the same numbers as byte 9): iO 9 and 10 all seven (daily clean,
sensitive, gum care, whitening, intense, super sensitive, tongue clean), iO 8 without tongue
clean, iO 4 to 7 and an undefined series five, without tongue clean and super sensitive; with no
variant known, none. Bürstli 0.20.0 offered the modes it had seen on the button instead, so a mode
taken out was gone after reconnecting (iO6, #15); from 0.20.1 it uses the app's list.

**Control** (`FF21`, no announcement): `10 mm` switches to mode *mm* now (the mode numbers of
protocol 1–5) · `10 29` resets the memory timer · `10 20` stops the timer signal · `10 30`/`10 31`
own ring colour off/on · `10 40`/`10 41` motion data off/on, `10 42` high resolution · `10 50`
pressure sensor off · `10 60`/`10 61` rainbow light off/on, `10 62` show it · `10 70`/`10 71`
light while charging off/on · `10 83` connection light · `10 21`/`10 22` short/long stutter,
`10 23`/`10 24` short/long light signal · `10 0E`/`10 0F` mode switching on/off · `10 90`/`10 91`
eco settings off/on · `2E n` motor ramping (`00` none, `01` soft start, `02` at low charge, `03`
both) · `2B n` tongue time · `2C n` pressure settings. The app itself uses own colour, rainbow
light, light while charging, motion data, memory timer reset and stop timer signal.

**After brushing** the display shows the screens listed in `FF2E` (read only in the app): `01`
smiley, `02` pressure, `03` pressure high/low, `04` pressure in full, `05` battery, `06` brush
head, `07` "enable via app", `08`–`0A` session tracker (week, day, week bars), `FF` none. The iO6
shows smiley, pressure, battery and brush head (`01 02 05 06`).

## Legal

As far as we know, studying a program to make another program work with the same device is allowed for
interoperability (EU Software Directive, Art. 6; Swiss Copyright Act, Art. 21). That's what
happened here, and nothing else: no code, images or texts from the app are in Bürstli.
