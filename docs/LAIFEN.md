# Laifen: protocol notes

## What Bürstli shows

| Model | Bluetooth name | Status | Shows |
|---|---|---|---|
| Wave (LFTB01) | `LFTB01-…` except `-SE`, `-C` | ✅ tested on a real LFTB01-P | battery, modes, edit and switch modes, brushing time, 30-second nudge, high frequency ([the hidden fourth mode](#the-hidden-fourth-mode)), start/stop, flight mode, firmware version |
| Wave Pro (LFTB02) | `LFTB02-S-…` | 🧪 experimental; reading confirmed by an owner's reports ([#14](https://github.com/damnms/buerstli/issues/14)); **changes settings** (exception to ADR-6, see [writing](#wave-pro-writing)) | battery, firmware, brushing time (set and live), brushing/idle, pressure warning while brushing; switch: 30-second nudge, high frequency, flight mode, deep clean, anti-splash, ramp-up, spin dry, pressure warning, bristle protection; set: brushing time, the modes' values (amplitude, angle, speed), active mode; shown only: lift to wake |
| Wave SE (LFTB01-SE) | `LFTB01-SE…` | 🧪 experimental, connects and listens, writes nothing | battery, modes, brushing time, brushing/idle, 30-second nudge, high frequency, flight mode (shown) |
| Kids TC51 (LFTB01-C) | `LFTB01-C…` | 🧪 experimental, connects and listens, writes nothing; its charging base (`TC51BB…`) is left alone | battery, brushing time, brushing/idle, child lock, 30-second nudge, high frequency, flight mode, ramp-up, spin dry, pressure warning (shown) |

Drivers: `LaifenWaveV1Driver`, `LaifenWaveProDriver`, `LaifenWaveSeDriver`, `LaifenTc51Driver`.

Sources, studied to understand the protocol, no code copied:
[laifen-toolbox](https://github.com/marc-alexis-com/laifen-toolbox) (`docs/PROTOCOL.md`, including
an appendix read from the vendor app), [UrbanTechIO/Laifen](https://github.com/UrbanTechIO/Laifen)
(Home Assistant integration; it saw the Wave Pro's features change on a real brush), and the
official app, for the layouts of the newer brushes. The Wave's packets were captured from a real
brush; they are in the driver's tests (`drivers/laifen/.../Packets.kt`), and so are the Wave Pro's
frames from its owner's Bürstli reports (`WaveProPackets`).

## Wave (LFTB01)

GATT service `0xFF01`, one characteristic `0xFF02` (read, write, notify). Every packet starts with
`AA` and ends with the XOR of all bytes before it.

| Packet | Meaning |
|---|---|
| `AA 0A 02 [len] [payload] [xor]` | status. Payload: active mode index, then 4 × (strength, range, speed), flight mode, battery %, one unknown byte, brushing time in seconds (16 bit, big-endian) |
| `AA 04 01 04 [mode] [strength] [range] [speed] [xor]` | set a mode's values |
| `AA 05 01 02 [seconds hi] [seconds lo] [xor]` | set the brushing time |
| `AA 07 01 01 [01/00] [xor]` | flight mode on/off |
| `AA 01 00 00 AB` | ask for the firmware; the brush also sends it on its own right after connecting, e.g. `AA 01 02 09 02 00 08 59 04 04 03 00 03 F3` = `V2.0.8.Y44.303` (LFTB01-P) |
| `AA 09 00 00 A3` | ask for the history (not used, see below) |

Details in
[`LaifenWaveV1Codec.kt`](../drivers/laifen/src/main/kotlin/io/github/damnms/buerstli/drivers/laifen/LaifenWaveV1Codec.kt).

### The hidden fourth mode

The Wave has a fourth mode, **high frequency**, with the strongest vibration (strength 11–20
instead of 1–10). It is not part of the button's mode cycle until high frequency is switched on,
and as far as is known (laifen-toolbox's protocol notes, reviews of the official app) that is only
possible from an app – the button alone never gets you there.

In Bürstli: turn on **High frequency**, then either press the button twice to cycle
Mode 1 → 2 → 3 → 4, or tap **Use this mode** on the mode 4 card. Turning high frequency off while
mode 4 is active switches to mode 3 first, like the official app does.

### Brushing history: not shown

The Wave remembers its brushing sessions – mode, settings, how long you brushed and how long was
set – and hands them to an app that asks. Bürstli could show them, but the brush **deletes every
entry once it has handed it out**, and keeps no date. So Bürstli would have to store the history
on the phone (it stores nothing of it today), and every entry it fetched would be gone for the
official app.

How it works: `AA 09 00 00 A3` asks; the brush sends one `AA 09 02 [len] …` notification per entry
and deletes it. With nothing stored it answers `AA 09 02 01 00 A0` (seen on a real LFTB01-P).
Short sessions aren't stored at all. Entry layout as the official app reads it: ?, number, mode
(`FF` = empty), strength, range, speed, then the brushed seconds (length 8) or set seconds,
brushed seconds and two unknown bytes (length 12+).

Worth it for you? Give the [brushing history issue](https://github.com/damnms/buerstli/issues?q=is%3Aissue+%22brushing+history%22)
a 👍. Enough thumbs, and it gets built.

## Newer brushes: the long frame (Wave Pro, SE, TC51)

They wrap everything in a longer frame (appendix of laifen-toolbox's notes, read from the vendor
app):

    start | function << 14 | command (16 bit BE) | counter | length (16 bit BE) | payload | xor

Function 0 is write, 1 read, 2 report, 3 answer. Commands from the app start with `AA`, frames from
the brush with `5A`. The status is command `0x0103`; the Home Assistant integration's Wave Pro
packets (`5A C1 03 …`, `5A 81 03 …`) are its answer and report. A boolean is on only for exactly
`01`. The XOR is confirmed on frames from a real Wave Pro too.

Status payloads, as the official app reads them:

| Byte | Wave Pro (LFTB02-S) | Wave SE (LFTB01-SE) | Kids TC51 (LFTB01-C) |
|---|---|---|---|
| 0 | active mode | active mode | active mode |
| 1 | flight mode | 1–12: 4 × (strength, range, speed) | flight mode |
| 2 | battery % | | battery % |
| 3 | 30-second reminder | | (low-frequency value, not read) |
| 4–11 | 4 × brushing time, s (16 bit BE) | | 4 × brushing time, s (16 bit BE) |
| 12 | high frequency | | (low frequency, not read) |
| 13 | 0 idle, 1 brushing, 2 just stopped | flight mode | 0 idle, 1 brushing, 2 just stopped |
| 14 | | battery % | (charging, not read) |
| 15 | Pro feature | 30-second reminder | child lock |
| 16–23 | 16: Pro feature | 4 × brushing time, s (16 bit BE) | (brush head uses left at 18–19, last times at 20–23, not read) |
| 24 | Pro feature | high frequency | power ramp-up |
| 25 | Pro feature | motor running | spin dry |
| 26 | Pro feature | (emergency power, charging, constant power at 26–28, not read) | pressure warning |
| 30, 32 | Pro features | | |
| 36 | | | 30-second reminder |
| 41 | | | high frequency |

The Wave Pro's features (bytes 15, 16, 24–26, 30, 32) are named as UrbanTechIO/Laifen saw them
change on a real brush; the app calls 16 "pressure sensor on" and 30 "sleep protection". Up to byte
15 the SE's status has the order of the Wave's. The TC51's status is a relative of the Wave Pro's;
the app reads its bytes from 29 on only if they are there. The Pro and the TC51 send only which
mode is active, not the modes' values; the SE sends them too.

### Wave Pro: seen on a real brush

Two Bürstli reports from a Wave Pro (firmware `2.0.2.3`, issue #14):

- Right after subscribing, unasked, it sends `0x0104` – the firmware as text, e.g.
  `V1024.T03.B00.H10.D109` – and the status `0x0103`. The status comes again every few seconds
  and on every change (brushing starts: byte 13 = 1; it stops: byte 13 = 2). Nothing has to be
  asked for.
- While brushing, about ten times a second each:
  - `0x020D`, 5 bytes: `00`, **seconds brushed**, **`02` while the brush warns of too much
    pressure** (else `00`), a smoothed pressure (16 bit BE). The warning comes shortly after the
    pressure stays above the threshold – not on short peaks.
  - `0x020C`, 4 bytes: `03 01`, the **raw pressure** (16 bit BE). Byte 2 is its high byte, not a
    warning (the Home Assistant integration reads it as one).
- Status bytes 26–29: pressure warning on, its threshold (16 bit BE: `00 DC` light, `01 4A`
  medium, `01 B8` hard – the same unit as the raw pressure), one more byte (`01`). Bytes 20–23
  changed from `00 00 00 78` to `00 78 00 78` between the two reports: probably the last brushing
  times, as on the TC51 (unconfirmed).

### Wave Pro: writing

Exception to ADR-6, decided by the maintainer, so that an owner's single test covers it. The
commands are what the **official app 3.3.4** sends from its Wave Pro screen (studied for
interoperability; the log tag is `TbDataCommandManager`), in the long frame with counter 0:
`AA [command] 00 [length 16 bit] [payload] [xor]`. Every change is read back from the next status
(ADR-2).

| Command | Payload | Setting (status byte) |
|---|---|---|
| `0x010C` | `01`/`00` | 30-second nudge (3) – the SE screen sends the same for its nudge |
| `0x0202` | `01`/`00` | flight mode (1) – also confirmed live by UrbanTechIO/Laifen |
| `0x0203` | `01`/`00` | high frequency (12) – the app refuses it while deep clean is on ("Please turn off Deep Clean mode first"), Bürstli too |
| `0x0207` | `01`/`00` | deep clean (15) – the app also has a 4-byte form, not used on this screen |
| `0x0210` | `01`/`00` | anti-splash (16) |
| `0x0211` | `01`/`00` | 3-second ramp-up (24) |
| `0x0212` | `01`/`00` | quick spin-dry (25) |
| `0x020B` | on, threshold (16 bit BE), one byte | pressure warning (26–29) – Bürstli sends bytes 27–29 back as reported, only on/off changes |
| `0x0213` | `01`/`00` | bristle protection (30) |
| `0x0200` | mode, seconds (16 bit BE) | brushing time (4–11), sent once per mode like the app; 60–300 s in 30 s steps |
| `0x0109` | mode, amplitude, angle, speed | a mode's values, 1–10 each – the app's mode screen (`Tb92ModeActivity`) sends its three sliders unchanged; read back from the mode table |
| `0x0109` | mode | makes the mode active (status byte 0) |

**Mode table.** The modes' values aren't in the status; the app asks for them with a read,
`AA 41 09 00 00 00 E2`, and so does Bürstli, on connecting and after a change. The answer
(command `0x0109`, parsed in the app by `k3.l.g` into `g3.k`) has 44 bytes on the Wave Pro:

| Bytes | |
|---|---|
| 0 | active mode |
| 1 | (read by the app as "high frequency on") |
| 2–4 | high frequency (mode 3): amplitude, angle, speed |
| 5 · 6–9 · 10–13 · 14–17 | soft: zones on · all teeth (index 0) · sides (4) · chewing surfaces (5) |
| 18 · 19–22 · 23–26 · 27–30 | gum care: zones on · (1) · (6) · (7) |
| 31 · 32–35 · 36–39 · 40–43 | powerful: zones on · (2) · (8) · (9) |

Each entry is index, amplitude, angle, speed – the same as the write. Bürstli shows modes 0–3 as
modes 1–4 (4 high frequency, only while it is on), with amplitude as strength and angle as range.
A 19-byte form (no zones, no high frequency, but orthodontics and interdental) belongs to another
model. **Not used yet: the zones.** The app writes entries 4–9 the same way and switches a mode's
zones with `0x0217` (mode, on/off); what "zones on" does on the brush, and so how to label it, is
not clear from the app alone.

Not written: **lift to wake** (32–33). Its command `0x0208` has two bytes, but the one place
in the app that sends it couldn't be tied to the switch for certain. Also in the app, not used:
`0x0108` power, `0x0216`, `0x0217` (a mode's zones, see above), `0x021C`, `0x021D`, `0x0201`,
`0x0223`, `0x02B4`, `0x02BD`, `0x02BF`; reads: `AA 41 0B …`.

## To check on a real brush

1. **Wave Pro:** do the switches and the brushing time change on the brush, and does the next
   status say so? Is the pressure warning in Bürstli in step with the brush's own? Do the modes
   in Bürstli match the official app's, and does changing one change how the brush moves?
2. **Wave SE:** does it send its status on its own at all? If not, the screen stays empty – and a
   report shows what it sends instead.
3. **Kids TC51:** do battery, brushing time, child lock and the switches match what the official
   app shows?
4. All three: does the status change when you switch something in the official app?
