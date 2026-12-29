# Philips Sonicare: protocol notes

Status: experimental (`SonicareClassicDriver`; the 6500 and 7100 series have a protocol and a driver of
their own, see [Condor](#condor)). Battery, status, mode, intensity, brushing time and
routine length were confirmed on a real brush (see "Seen on a real brush"); the model number, the
mode names per model, the brushing history, live pressure, setting the clock and switching mode and intensity come
from the official app and were **not seen on a real brush yet**.

Two sources, and every value below says which one it comes from:

- **psb** – [mtheli/philips_sonicare_ble](https://github.com/mtheli/philips_sonicare_ble) (MIT), a
  Home Assistant integration, verified by its authors on several models. Bürstli's first driver
  was built on its [BLE_PROTOCOL.md](https://github.com/mtheli/philips_sonicare_ble/blob/main/docs/BLE_PROTOCOL.md).
- **app** – the official Philips Sonicare app (Android, version **10.21.1**), studied to understand
  the protocol. Sound because it is what the vendor's own app does, but not seen on a real brush
  unless the table says so. Where it disagrees with psb, the app wins (ADR-6).

No code was copied from either; this file describes the protocol in our own words.

## What Bürstli shows

| Models | Bluetooth name | Status | Shows |
|---|---|---|---|
| classic: DiamondClean, Prestige, ExpertClean, Kids, … | `Philips Sonicare`, `Philips OHC` | 🧪 experimental; ✅ reading confirmed on a DiamondClean 9000 (HX960X) | battery, status, mode, intensity, brushing time, brush head wear; from the official app, untested: model number, firmware, mode names per model, brushing history, live pressure, switching mode and intensity, setting the clock |
| 6500, 7100 (HX741X, HX742X) | `Philips Sonicare` | 🧪 experimental, read-only; ✅ reading confirmed on an HX742X: a different protocol, [Condor](#condor) | battery, status, mode, intensity, brushing time, brush head wear, model number, firmware; untested: brushing history, live pressure |

## Seen on a real brush

A brush reported as "DiamondClean 9000", model number **HX960X**, firmware 1.5.3, with Bürstli
0.9.0 on 2026-10-31 (the values are in `SonicareTest.diamondClean9000`): handle state, battery,
brushing state, mode, intensity, brushing time and routine length as described below. Its head
has no chip, so brush head limit and usage were 0/0.

Open: the app files HX960X under the ExpertClean family, and its mode list for HX960X has no
White mode (see "Modes"). The mode value the brush sent was `1`; Bürstli 0.9.0 showed "White+",
the app's table says "Gum Care". Which mode was really set wasn't noted.

## Recognizing a Sonicare

- Advertised name `Philips Sonicare` (the app uses exactly this as the device name; psb also
  knows `Philips OHC`).
- Classic service `477ea600-a260-11e4-ae37-0002a5d50001` (psb, app).
- The 7100 series (HX742X) only offers the Condor service `e50ba3c0-af04-4564-92ad-fef019489de6`
  (psb); the app has a separate Condor stack for it, and Bürstli a separate driver (see
  [Condor](#condor)).

### Model number – app

The app tells models apart by their model number, not by the name. Bürstli reads it from the
standard Device Information characteristic `2A24` (Model Number String). That this is where the
app gets it is our assumption: it reads Device Information through a generic handler.

| Model number | App's internal name | Notes |
|---|---|---|
| HX741X | cairo1 | 7100 series |
| HX742X, HX74XX | cairo2 | 7100 series |
| HX84XX / HX85XX / HX92XX | mykonos5m / mykonos6m / mykonos7m | |
| HX98XX, HX9XXX | mykonos8m | |
| HX9120 | tuscany | |
| HX960X, HX961X, HX97XX | viking | app: "ExpertClean" |
| HX962X | medium | app: "ExpertClean" |
| HX991X | osaka | |
| HX992X, HX993X, HX99XX | shanghai | |
| HX9996, HX999X | xian | |

Bürstli shows the model number as the brush sends it; the product names are in the app's
resources, which weren't studied. The app compares the number with its short forms above as they
are. In case a brush sends the full product number instead (e.g. `HX9611/62`), Bürstli takes the
most specific short form that fits (`HX961X`, not `HX9XXX`); that a brush does this is our guess.

## Characteristics (classic GATT)

Base `477ea600-a260-11e4-ae37-0002a5d5xxxx`; integers little-endian. "u8/u16/u32" are the formats
the app reads them with. Bürstli column: what it does with it.

| Service | Char. | Meaning | Format | Source | Bürstli |
|---|---|---|---|---|---|
| `0001` Sonicare | `4010` | handle state: 0 off, 1 standby, 2 run, 3 charge, 4 shutdown, 6 validate, 7 background | u8, notify | psb, app, **seen** | reads, subscribes |
| | `4020` | available routines | bytes | app | – |
| | `4022` | available routine ids (read); the app writes a routine id here to change the mode | bytes | app | reads; writes a listed id |
| | `4040` | cumulative motor runtime | ? | app | – |
| | `4050` | handle clock, seconds since 1970 (the app writes the phone's time) | 32 bit | app | reads; sets it if off by more than 60 s |
| `0002` Routine | `4070` | current session id | u16, notify | app | – |
| | `4080` | mode (routine number), meaning per model, see "Modes" | u8, notify | psb, app, **seen** | reads, subscribes |
| | `4082` | routine state: 0 inactive, 1 running, 2 paused, 3 completed, 4 terminated, 5 failed | u8 | psb, app, **seen** | reads, subscribes (2 = paused) |
| | `4090` | brushing time, seconds | u16, notify | psb, app, **seen** | reads, subscribes |
| | `4091` | routine length, seconds | u16, notify | psb, app, **seen** | reads, subscribes |
| | `40B0` | intensity: 0 low, 1 medium, 2 high; the app writes it to change it | u8, notify | psb, app, **seen** | reads, subscribes, writes |
| `0004` Storage | `40D0` | latest session id | u16 | app | reads (history) |
| | `40D2` | number of stored sessions | u16 | app | reads (history) |
| | `40D5` | data type to read, see "Brushing history" | u8, write | app | writes `00` |
| | `40E0` | session id to start at / the one being sent | u16, write, notify | app | writes the first id |
| | `4100` | session data | notify | app | subscribes (history) |
| | `4110` | control (write) and status (notify) | u8 | app | writes `01`, `02` |
| `0005` Sensor | `4120` | which sensors to stream, bit mask (see "Sensor stream") | u16, write | app | writes `01 00` |
| | `4130` | sensor stream | notify | app | subscribes; reads pressure |
| `0006` Brush head | `4210` | NFC tag version | | app | – |
| | `4220` | factory mode | u8 | app | – |
| | `4230` | serial number of the head | text | app | – |
| | `4280` / `4290` | lifetime limit / usage | u16 | psb, app, **seen** (0/0, head without chip) | reads |
| | `42C0` | ring id | u16 | app | – |
| `0007` Diagnostics | `4310`–`4370` | error values, pressure sensor, proximity, invalid-charger count, debug info, external flash | | app | – |
| `0008` Extended | `4420` | handle settings | u32, write | app | – (never written) |
| `180F` Battery | `2A19` | level, percent | u8, notify | psb, **seen** | reads, subscribes |
| `180A` Device Information | `2A24` / `2A26` | model number / firmware | text | app (model number) | reads |

psb notes that the brush drops the connection after about 6 seconds unless something is
subscribed, so Bürstli subscribes first.

## Modes – app

The value in `4080` (live) and in byte 11 of a stored session is a **routine number**, and its
meaning depends on the model. For every model except xian, routine number *n* is entry *n + 1* of
the model's list below; entry 0, Touch-up, can't be reached that way. Numbers 0–7 only; anything
else the app shows as Clean.

| Model number | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
|---|---|---|---|---|---|---|---|---|
| HX741X | Clean | Sensitive | White | | | | | |
| HX742X, HX74XX | Clean | Sensitive | White | Gum Care | | | | |
| HX84XX | Clean | Deep Clean | White | Gum Care | Sensitive | | | |
| HX85XX | Clean | Deep Clean | White | Gum Care | Sensitive | Max Care | | |
| HX92XX | Clean | Deep Clean | White | Gum Care | Sensitive | Max Care | Comfort | |
| HX98XX, HX9XXX | Clean | Deep Clean | White | Gum Care | Sensitive | Max Care | Comfort | Polish |
| HX9120, HX961X | Clean | White | Deep Clean | | | | | |
| HX960X | Clean | Gum Care | Deep Clean | | | | | |
| HX991X | Clean | White | Gum Care | Deep Clean | | | | |
| any other (HX962X, HX992X, HX993X, unknown) | Clean | White | Gum Care | Deep Clean | Tongue Care | Sensitive | Max Care | Comfort |

**xian** (HX9996, HX999X) uses a routine *id* instead, without the +1: 0 Clean, 1 White, 2 Gum
Care, 3 Tongue Care, 4 Deep Clean, 5 Sensitive, 6 Max Care, 7 Comfort, 8 Polish. In stored sessions
the app then takes byte 13 instead of byte 11.

psb's table (0 Clean, 1 White+, 2 Gum Health, 3 Deep Clean+, 4 Sensitive, 5 Tongue Care), which
Bürstli used up to 0.13.0 for every model, matches the "any other" list except that 4 and 5 are
swapped.

The names are the app's internal ones. What each brush prints on its handle (e.g. "White+",
"Gum Health", "Deep Clean+") is in the app's resources, which weren't studied; Bürstli keeps
showing White+, Gum Health and Deep Clean+ for White, Gum Care and Deep Clean.

## Brushing history (storage service) – app

The brush keeps its sessions. How the app fetches them, and what Bürstli does the same way right
after connecting:

1. Write the data type `00` (brushing sessions) to `40D5`.
2. Read the latest session id (`40D0`) and the number of stored sessions (`40D2`). The first
   session is latest − number + 1; Bürstli fetches at most the newest 30.
3. Write the first session id to `40E0` (u16, little-endian) and `01` ("all from here") to `4110`.
4. The brush sends the data as notifications on `4100`, the session id it is sending now on
   `40E0`, and status `00` on `4110` when a session is complete. Done when the latest session is
   complete.

Other values for `4110`: `00` a single session, `02` cancel (the app sends it when the brush stops
answering; so does Bürstli, after 8 seconds in total). The app has **no delete command** for
stored sessions; it remembers itself which ones it already has. Other data types for `40D5`:
1 pressure, 2 temperature, 3 motion, 4 brush id, 5 brush head replacement, 6 gyro compensation,
7 diagnostics, 8 session summary, 9 ML estimates, 10 mouth map summary.

A session is the first notification of that session; its length gives the version:

| Bytes | Meaning | Version |
|---|---|---|
| 0 | not read by the app (probably the data type) | all |
| 1–4 | start, seconds since 1970 by the brush's clock (u32) | all |
| 5–6 | session id | all |
| 7–8 | brushed seconds | all |
| 9–10 | set routine length, seconds | all |
| 11 | routine number (mode, see "Modes") | all |
| 12 | intensity: 0 low, 1 medium, 2 high | all |
| 13 | routine id (xian: the mode) | 2 (16 bytes), 3 (18 bytes) |
| 14 / 15 | how often the intensity adapted / was changed | 2, 3 |
| 16 | mouth map starting position | 3 |
| 17 | 1 regular session, 2 touch-up | 3 |

Version 1 is 13 bytes. The app sets the brush's clock from the phone (`4050`), so Bürstli reads
the start as UTC and shows no date before 2015, assuming the clock was never set. Bürstli sets the
clock too (see "Clock"), but that only helps sessions brushed afterwards: a stored session keeps
the time it was stamped with.

## Clock – app

The app writes the phone's time to `4050` on every connection: seconds since 1970, 4 bytes
(`writeHandleTime`, `System.currentTimeMillis() / 1000`). That the bytes are little-endian like
everything the app reads is our assumption; the helper that builds them (`qh.d`) wasn't read.

What Bürstli does: read `4050`; if that fails, leave the clock alone. If it is off by more than
60 seconds from the phone, write the phone's time and read it back (the read shows in the
diagnostics log). Never if the phone's own date is before 2015. Not seen on a real brush.

## Sensor stream (live pressure) – app

The app switches the stream on by writing a bit mask (u16, little-endian)
to `4120` and gets the data as notifications on `4130` (`CBTSensorServiceHandler`,
`tuscany/ble/SensorDataParser.java`). Bits, as far as the packet types show: 1 pressure, 4 motion,
64 ML estimates. The app writes 64 if the model supports ML estimates, otherwise 5 (pressure and
motion); without a choice the handler writes 7.

A packet starts with its type in bytes 0–1 (u16); bytes 2–3 aren't read by the app, the data
starts at byte 4:

| Type | Content |
|---|---|
| 1 pressure | 7 bytes: bytes 4–5 pressure value (u16), byte 6 state. Shorter: byte 4 state. State 2 = too much pressure, anything else normal. |
| 4 motion | bytes 4–15: gyro X, Y, Z, then acceleration X, Y, Z, each a signed 16-bit value; at least 16 bytes |
| 64 ML estimate | bytes 4–7 a u32, then the estimate; at least 12 bytes |

What the pressure value means (unit, scale) wasn't traced, so Bürstli doesn't show it.

**What Bürstli does:** after connecting it subscribes to `4130` and writes `01 00` to `4120`, the
pressure sensor only (the app's mask without motion and ML). From type 1 packets it shows "too
much pressure" (state 2) or "fine"; other packets are ignored. Pressure is shown only while
brushing or paused. A brush without the sensor service skips this. Not seen on a real brush.

## Changing mode and intensity – app

The app's settings for a classic Sonicare (`handle_controls/settings`): the mode is switched by
writing its **routine id** (not the routine number) to `4022`, one byte; the intensity by writing
0, 1 or 2 to `40B0`. The routine ids are the xian list above: 0 Clean, 1 White, 2 Gum Care,
3 Tongue Care, 4 Deep Clean, 5 Sensitive, 6 Max Care, 7 Comfort, 8 Polish. The app's mode screen
knows Clean 0, White 1, Gum Health 2, Deep Clean 4 and Sensitive 5. Reading `4022` gives the ids the
brush offers; the app checks a mode against that list.

Which models the app offers these settings for wasn't traced. What Bürstli does:

- It shows only the modes listed in `4022`; if `4022` can't be read, no mode can be switched.
- Switching: write the id to `4022`, then read `4080` back (up to 6 times, 0.3 s apart) until it
  shows that mode, translated with the model's table above. Only then is it confirmed (ADR-2);
  otherwise "not applied".
- Intensity belongs to the active mode. Saving it for another mode switches to that mode first.
  Confirmed the same way, by reading `40B0` back.

For an HX960X, `4022` should then list 0, 2 and 4 (Clean, Gum Care, Deep Clean), if the app's table
for it is right; the report shows it.

## Writing

**What Bürstli writes to a Sonicare, and nothing else:** `4022` (a routine id the brush listed),
`40B0` (0–2), the clock `4050` (the phone's time, only if off by more than a minute), for the
history `40D5` (`00`), `40E0` (a session id) and `4110` (`01`, `02`), and `01 00` to `4120` for the
pressure stream. The codec builds nothing else, it rejects ids, levels and times out of range, and a
test checks every write. It never writes the routine state (`4082`, which starts and stops), the
settings (`4420`) or anything in the brush head or diagnostics services.

Mode, intensity and the clock are an exception to ADR-6: the driver is experimental, but it changes
them. The maintainer decided that, so that one test by an owner covers everything; the guards are
the brush's own list of modes, reading back, and for the clock reading it first.

## Condor

The newer protocol of the 6500 and 7100 series (HX741X, HX742X) and the Sonicare for Kids HX6600
(psb): they only offer the Condor service `e50ba3c0-af04-4564-92ad-fef019489de6`, no classic one.
`SonicareCondorDriver` reads it, experimental and read-only.

Sources: the app 10.21.1, and psb as of 2026-12-27, which by now supports these brushes and holds
captures of a real HX742X with firmware 1.8.20.0. **What was seen on a real brush wins** (ADR-6);
marked "psb" below. An owner tried Bürstli on another one, see
[Seen on a real Condor brush](#seen-on-a-real-condor-brush).

Condor has three layers: a byte stream over a few characteristics (reliable, with sequence numbers
and acks), Condor messages in that stream, and ports with JSON properties in the messages. There is
no encryption on any of them, only Bluetooth pairing below. (The app's code has a `SecurityPort`
with `key` and `nextKey`, probably for Philips' Wi-Fi devices; an HX742X doesn't have that port,
psb.)

### Recognizing and pairing

- The advertisement has the Condor service, and `Condor` as text in Philips' manufacturer data
  (`0x01DD`; psb, issue #18). The name is `Philips Sonicare`, like the classic models'.
- The brush wants to be **paired** before it accepts the first subscription; Device Information
  (model `2A24`, firmware `2A26`) is readable without (psb). Android asks the user when Bürstli
  subscribes.
- Its Bluetooth address changes, on some brushes every 15–20 s; a paired phone still knows it (psb).

### Byte stream

Philips' generic "byte streaming" service (`com/philips/connectivity/bluetooth/services/handlers/bytestreaming/`),
here on the Condor service; the same code also runs on `a651fff1-4074-4131-bce9-56d4261bc7b1`
with `a6510001`–`a6510005` for other Philips devices. The names are the app's; "Rx" and "Tx" are
from the brush's point of view.

| Char. | Name | Bürstli does |
|---|---|---|
| `e50b0001-af04-4564-92ad-fef019489de6` | Rx | writes its packets (without response) |
| `e50b0002-…` | Rx ack | subscribes: the brush acknowledges Bürstli's packets |
| `e50b0003-…` | Tx | subscribes: the brush's packets |
| `e50b0004-…` | Tx ack | writes its acks for the brush's packets (without response) |
| `e50b0005-…` | protocol configuration | nothing: only version 3 has it, an HX742X doesn't (psb, issue #18) |
| `e50b0006-…` | server configuration | subscribes: the brush's answers while setting up |
| `e50b0007-…` | client configuration | writes while setting up (without response) |

**Packet:** one header byte, then the payload. Bit 7 the channel (0 or 1), bit 6 "start", bits
0–5 a sequence number (0–63, then 0 again). Channel 0 carries the Condor messages, channel 1 binary
data (`protocol/v4/ByteStreamingProtocolV4.java`); Bürstli only opens channel 0, like psb.

**Setting up**, in this order (psb; the app does the same steps,
`internal/protocol/ByteStreamingProtocolFactory.java`):

1. Subscribe to the server configuration. **Nothing else yet:** firmware 1.8.20.0 drops the
   connection if Tx is subscribed before the version is settled.
2. Write `03 04` (the versions the app knows) to the client configuration; the brush answers with
   the version it picked, 4. Bürstli stops at any other.
3. Subscribe to Tx and Rx ack.
4. Write `FF FF FF FF` to the client configuration; the brush answers with 3 × u16, little-endian:
   maximum packet size, receive buffer of channel 0, of channel 1. Bürstli sends at most 20 bytes a
   packet, what fits into Bluetooth's smallest, as psb does.
5. Write `40` to Rx (start bit, sequence 0, no payload); the brush acknowledges it.
6. Send an empty InitializeRequest and wait for the answer.

**Sending:** data packets count on from 1. The app only sends as long as the brush's receive buffer
has room; Bürstli's messages are at most three packets, one question at a time, so it doesn't
count (neither does psb).

**Receiving:** every packet is acknowledged with one byte on Tx ack: the channel bit and the
sequence number, start bit 0. If that takes longer than about 250 ms, the brush hangs up (psb), so
Bürstli does it from `keepUp`, which runs as long as the connection lasts. A packet that comes
twice is acknowledged twice and read once.

### Messages

A message may span several packets; the pieces of channel 0 are collected until a message is
complete (`condor/bluetooth/communication/f.java`). Framing (`e.java`): `FE FF`, one byte message
type, two bytes payload length (big-endian), then the payload.

| Type | Message | | Type | Message |
|---|---|---|---|---|
| 1 | InitializeRequest | | 2 | InitializeResponse |
| 3 | PutPropsRequest | | 4 | GetPropsRequest |
| 5 | SubscribeRequest | | 6 | UnsubscribeRequest |
| 7 | GenericResponse | | 8 / 9 | ChangeIndication request / response |
| 10 | GetProdsRequest | | 11 | GetPortsRequest |
| 12 / 13 | AddProps / DelProps | | 15 | RawRequest |

**Requests** (`kr/a.java`), UTF-8 strings each ending in a zero byte. The product id is `1` for
every toothbrush port; product `0` has the firmware port.

- GetPorts: `1` `00`; the answer is a JSON list of names.
- GetProps: `1` `00` port `00`, e.g. `31 00 53 6F 6E 69 63 61 72 65 00` for `Sonicare`.
- Subscribe: `1` `00` port `00` JSON. The app's code has `{"ttl": …, "subscriber": …}`
  (`BluetoothCommunicationStrategy`); what works on a real brush is `{"timeout": 31536000}` without
  a zero byte at the end (psb), so Bürstli sends that. The brush answers with the port's values.
- PutProps: `1` `00` port `00` JSON, without a zero byte at the end (psb). Sets properties; for the
  few Bürstli sets, see [What Bürstli sets](#what-bürstli-sets).
- Unsubscribe: `1` `00` port `00` `{}` (psb).

**Responses:** one byte status, the rest are the values as JSON, with a zero byte at the end (psb).
They don't say which request they belong to, so Bürstli asks one at a time. Status codes: 0 no error,
1 not understood, 2 out of memory, 3 no such port, 4 not implemented, 5 version not supported, 6 no
such property, 7 no such operation, 8 no such product, 9 property already exists, 10 no such method,
11 wrong parameters, 12 invalid parameter, 13 not subscribed, 14 protocol violation.

**Change indications** (type 8): `1/Battery` – with a slash –, a zero byte, then only the
properties that changed, as JSON (psb), or raw bytes on the ports ending in `.b`. Bürstli answers with type 9 and payload `00 00`.

The port `sub` on product 0, the brush's list of subscriptions, must not be read: the brush may
not answer and then hangs up (psb).

### Ports

The toothbrush ports (`com/philips/cdp/ohc/condor/services/`, product id 1) are the classic
services again, as JSON properties. Bürstli reads the first six:

| Port | Properties |
|---|---|
| `Sonicare` | `HandleState`, `HandleTime`, `RoutineIDs` (list), `UserMode` (list), `UserModesPos`, `PhysModes` |
| `RoutineStatus` | `Mode`, `Intensity`, `MaxIntensity`, `Length`, `Duration`, `SessionID`; the app also knows `RoutineState`, `BrushingType` and thresholds, which an HX742X doesn't send (psb) |
| `Battery` | `BatteryPercent`, `BatteryMV` |
| `BrushHead` | `LifetimeLimit`, `LifetimeUsage`, `SerialNumber`, `NfcTagVersion`, `RingId`, `FactoryMode`; in the app also `RemainingBrushings`, `BHRR` |
| `SessionStorage` | `ID`, `LatestID`, `Count`, `Type`, `Version`, `MinSessions`, `Control`; the data on the binary port `SessionStorage.b` |
| `SensorData` | `Control`, `Sensors`, `Types`; the data on the binary port `SensorData.b` |
| `Diagnostics` | `PErrors`, `VErrors`, `ExternalFlash`, `InvalidCharger`, `PressureSensor` |
| `Extended` | `FeatureCtrl`, `FeedbackMode` |
| `Languages` | `ID`, `Supported` (not on an HX742X) |

- `HandleState`, `Intensity`, `Length`, `Duration` and the brush head's two numbers mean the same as
  their classic characteristics (psb). There is no "paused".
- `Mode` is a **position** in `RoutineIDs`, which holds the classic routine ids. An HX742X has
  `[0, 5, 1, 2, 0]`: Clean, Sensitive, White+, Gum Health – the same four, in the same order, as the
  app's list for that model. The HX6600 for kids means other modes by the ids, so Bürstli shows a
  mode only for HX74 models.
- `BrushHead.SerialNumber` is the number of the chip in the head. Bürstli doesn't show it and leaves
  it out of the decoded lines in the log for nerds; the raw Bluetooth lines still contain it.

### Brushing history

As psb found it on an HX742X; the layouts are the classic ones. After subscribing to
`SessionStorage` (its answer has `LatestID` and `Count`) and `SessionStorage.b`, for each session:

1. PutProps `{"ID":27}` on `SessionStorage`: which session.
2. `{"Type":0}`: the session itself, or `{"Type":5}`: its pressure.
3. `{"Control":0}`: send it. The record comes as change indications on `SessionStorage.b`, every
   piece starting with its number; then `SessionStorage` reports `Control` 128 and the layout's
   `Version`. Bürstli reads only the versions psb saw: 2 for type 0, 1 for type 5.

At the end Bürstli puts `{"Type":0}` again, because the port's counters are about the chosen type.

- **Session** (type 0): start (u32), number (u16), seconds brushed (u16), routine length (u16), mode
  position, intensity, routine id, from byte 1 on. The mode is taken from the routine id.
- **Pressure** (type 5): from byte 2 on 3 × u16, the time at too high, medium and low pressure in
  hundredths of a second. It doesn't name its session, so Bürstli takes it only if the three add up
  to the time brushed.
- **When it was:** a brush whose clock was never set counts seconds from 0, like the one in issue
  #18 (`HandleTime` 14631662, 169 days). Bürstli doesn't set the clock; it takes the distance to the
  brush's clock now. If the count started over (empty battery), older sessions can't be dated.
  Bürstli notices when a session's stamp isn't below the next one's, and shows the number instead of
  a date from there on. It can't notice if the new count has already passed the old stamps; then a
  date from before the restart is wrong.

Bürstli reads up to 30 sessions after connecting, newest first, and new ones 3 s after brushing
(the brush needs that long to store them, psb). Not while brushing.

### Live pressure

Subscribe to `SensorData.b`, then PutProps `{"Sensors":1}` on `SensorData` (bit 0: pressure; psb).
Packets as on the classic `4130`, only when the pressure gets too high and when that is over; a
packet can lose the zeros at its end. Bürstli does this when brushing starts and unsubscribes when
it ends, like psb; the brush switches the sensor off by itself.

### What Bürstli sets

Only what is above: `ID`, `Type` and `Control` on `SessionStorage`, `Sensors` on `SensorData`. They
choose what the brush sends and change no option. Nothing else can be built (`CondorRequest`), and a
test checks every one.

### Seen on a real Condor brush

An HX742X (sold as HX742C), firmware 1.8.20.0, with Bürstli 0.25.0 on 2026-12-29
([issue #18](https://github.com/damnms/buerstli/issues/18)); the packets are in
`CondorRealBrushTest`. Confirmed by its owner: connecting and reconnecting, battery, status, mode,
intensity, brushing time and brush head, and the connection holds while brushing. The brush offered
version 4, packets up to 244 bytes and buffers of 765 and 0 bytes, so channel 1 can't be used.

### To check on a Condor brush

- History: do the sessions show up, are number, date, mode and time right, and are they still there
  in the official app? Does a new one appear a few seconds after brushing?
- Pressure: does "too high" show when pressing hard?
- Does Android ask for pairing the first time?
- On the stand: does the status say charging?
- HX741X: is `RoutineIDs` there, and do the mode names fit?

## To check on a real brush

- Model number: does `2A24` give the short forms above (HX960X, HX991X, …) or the full product
  number? Is the DiamondClean 9000
  really an HX960X, or an HX991X (whose list matches its four modes)?
- Modes: set every mode on the brush once and note what Bürstli shows next to the value in the
  log. Does the app's table for the model fit?
- History: does the brush have the storage service? Do `40D0`/`40D2` and the sessions arrive as
  described, are times and durations right, and are the sessions still there afterwards in the
  official app?
- Does `2A26` hold the firmware version as the official app shows it?
- Clock: does the log show `4050` read, written and read back with the phone's time, and do new
  sessions get the right date afterwards?
- Pressure: does `4130` send type 1 packets after `01 00` on `4120`, and does "too high" show
  when pressing hard?
- Mode and intensity: which ids does `4022` list? Does switching a mode and changing the
  intensity work, and does the handle show the same afterwards? Does it work while brushing?

## Looking things up again

So nobody has to start from scratch: the source was the official app **10.21.1** (XAPK from
APKPure, package `com.philips.cdp.ohc.tuscany`, base APK `com.philips.cdp.ohc.tuscany.apk`).
Plain Java/Kotlin, no Flutter. `jadx --no-res` decompiles it; Bluetooth is in `classes4.dex` and
`classes5.dex`, and the useful parts have readable names:

- `com/philips/cdp/ohc/cbt/services/` – one handler per classic service with its UUIDs
  (`CBTSonicareServiceHandler`, `CBTRoutineServiceHandler`, `CBTBrushHeadServiceHandler`,
  `CBTSensorServiceHandler`, `CBTDeviceDiagnosticServicesHandler`, `CBTExtendedServiceHandler`,
  `storage/CBTStorageService`). The number in `readIntCharacteristicIO(…, 17|18|20|36, …)` is the
  Android format: 17 u8, 18 u16, 20 u32, 36 s32.
- `com/philips/cdp/ohc/connectivity/services/` – `HandleState`, `RoutineState`,
  `storage/SessionDataType`, `storage/data_extraction/SessionDataExtractor` (how the history is
  fetched).
- `com/philips/cdp/ohc/utility/datamodel/model/device/Device.java` – model numbers and families.
- `com/philips/cdp/ohc/tuscany/handle_controls/settings/` – changing mode (`ModeChange`, the ids in
  `d.java`) and intensity (`Intensity`, levels in `c.java`).
- `com/philips/cdp/ohc/tuscany/data_extraction/routineSession/b.java` – layout of a stored
  session; `RoutineIdToBrushMode.java` – the xian modes; `views/mouthmap/BrushMode$Mode.java` – the
  default mode list.
- Obfuscated, outside those packages: `dp/d1.java` (`h`: routine number → mode, `g`: xian) and
  `dp/e0.java` (`b(device)`: the default list without a device, otherwise the private `e(device)` with the list per model number).
- Condor: psb has it in `condor_link.py` (byte stream, messages) and `condor_adapter.py` (values),
  captures in `tests/fixtures/condor_*.json`. In the app: `com/philips/connectivity/condor/` (framing in `bluetooth/communication/e.java`, message
  stream in `f.java`, responses in `g.java`, change indications in `d.java`, message types and
  status codes next to them, requests in `requests/`), the byte stream in
  `com/philips/connectivity/bluetooth/services/handlers/bytestreaming/` (characteristics in
  `ByteStreamingServiceHandler`, packets and acks in `internal/ByteStreamingChannel`, setup in
  `internal/protocol/`), and
  `com/philips/cdp/ohc/condor/services/` (one port per service, properties in
  `*PortProperties.java`). Obfuscated: `kr/a.java` (request payloads), `gr/` (v3 configuration),
  `ar/` (only a UUID type and interfaces).
- Byte order: the app reads integers with `qp/a.java`, little-endian (`a` as an int, `b`/`c` as a
  signed 16-bit value). Stored sessions and sensor packets use it.

## Legal

As far as we know, studying a program to make another program work with the same device is allowed for
interoperability (EU Software Directive, Art. 6; Swiss Copyright Act, Art. 21). That's what
happened here, and nothing else: no code, images or texts from the app are in Bürstli.
