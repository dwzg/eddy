# The Wheeltop EDS Bluetooth protocol

How Eddy talks to a Wheeltop EDS GeX rear derailleur. Everything here was worked out for
interoperability with hardware we own: by observing the traffic between the official
app and the derailleur, by studying how the official Android app (2.0.13) builds its
commands, and by testing on a real GeX. Wheeltop does not publish this protocol, and
nothing here comes from them.

The code that implements it lives in [`protocol/`](../protocol/src/main/kotlin/app/eddy/protocol):
`Codec.kt` (frames), `Link.kt` (request/reply and the command allowlist), `Reader.kt`
and `Writer.kt`, and `FakeEds.kt`, a simulated derailleur that behaves as described here.

**How sure we are.** Each finding is tagged:

| Tag | Meaning |
|---|---|
| **[verified]** | Seen on a real GeX (12-speed, rear firmware 22.4, shifters 3.26 / 4.33). |
| **[app]** | What the official app sends or expects; not necessarily confirmed on hardware. |
| **[inferred]** | Our reading of names, UI text or patterns. |

Firmware updates are deliberately not covered: use the official Wheeltop app for those.

**Contents**

1. [Transport](#1-transport)
2. [Frames](#2-frames)
3. [Handshake](#3-handshake)
4. [Status and push messages](#4-status-and-push-messages)
5. [Gear positions](#5-gear-positions)
6. [Commands](#6-commands)
7. [Config block (bulk read)](#7-config-block-bulk-read)
8. [Settings flows](#8-settings-flows)
9. [Calibration](#9-calibration)
10. [What Eddy sends](#10-what-eddy-sends)
11. [Open questions](#11-open-questions)

---

## 1. Transport

The derailleur is a Bluetooth Low Energy peripheral. **[verified]**

- It advertises the name `EDS GeX`.
- It exposes the standard **Nordic UART service**: service
  `6E400001-B5A3-F393-E0A9-E50E24DCCA9E`, write to `6E400002-…`, notifications from
  `6E400003-…`. The write characteristic takes both write and write-without-response.
- No pairing or bonding. Only one phone can be connected at a time, so close the
  official app first.
- Every frame fits in 20 bytes, so the default MTU is enough.
- The derailleur sleeps after about two minutes without shifting and can't be woken over
  Bluetooth: move the bike (spin the crank or bounce the rear wheel).

The official app also knows two other service UUID sets used by other Wheeltop products
(`0783b03e-8535-b5a0-7140-a304d2495cb7` and `6E400001-E6AC-A7E7-B1B3-E699BAE8D000`). The
GeX uses neither. **[app]**

## 2. Frames

Commands and replies are "FE frames". Multi-byte fields are **big-endian** unless noted.

```
FE | R+0x32 | key^R | cmd^R | len^R | payload^R … | CRC16 hi | CRC16 lo
```

- `R` is a random byte per frame; everything after byte 1 is XORed with it. The app
  always sends `R = 0`; the derailleur's replies use a random `R`. **[verified]**
- `key` is the session key from the handshake (0 before it).
- The CRC is **CRC-16/MODBUS** over all preceding bytes, after the XOR.
- Payloads are at most 13 bytes, so a frame is at most 20 bytes.
- A reply carries the same `cmd` as its request. Some commands are also pushed
  unprompted (§4).
- A notification can carry part of a frame: the 0x60 status reply, for example, can
  arrive split across two notifications, so the receiver has to reassemble.
- The generic **OK reply** is one byte: `00` = success, anything else = failure.

Bulk-read packets (§7) are the one exception: they arrive as raw 20-byte notifications,
not FE frames.

## 3. Handshake

1. Enable notifications.
2. Send `0x11` with the ASCII password, key 0. The GeX accepts the default password
   **`yOTmK50z`** **[verified]**. Frame: `fe 32 00 11 08 79 4f 54 6d 4b 35 30 7a 1d 90`.
   A wrong password gets no reply at all.
3. The reply's one-byte payload is the **session key**. Put it in the key field of every
   later frame; replies carry it too.

Example reply **[verified]**: `fe d9 00 b6 a6 00 50 92` (R = 0xA7, session key 0xA7).

## 4. Status and push messages

| cmd | Kind | Payload | Meaning |
|---|---|---|---|
| `0x60` | request `00 0C` | 13 bytes, below | batteries, gear, mode |
| `0x97` | request, no payload | `u8 gear` | current rear gear (1 = smallest sprocket) **[verified]** |
| `0x98` | push | 6 bytes, below | sent after a gear change **[verified]** |
| `0x68` | push | `u8 gear (0-based), u16 position` | a gear's stored position, below |

**0x60 reply [verified]**, e.g. `03 24 01 1e 0c 00 00 00 01 1c 01 00 00`:

| Bytes | Example | Meaning |
|---|---|---|
| 0–1 | 804 | rear battery, raw (see the table below) |
| 2–3 | 286 | right shifter, ×0.01 V (CR2032 coin cell) |
| 4 | 12 | current rear gear |
| 5 | 0 | unknown |
| 6–7 | 0 | front derailleur battery (none on a GeX) |
| 8–9 | 284 | left shifter, ×0.01 V |
| 10 | 1 | front gear |
| 11 | 0 | unknown |
| 12 | 0 | Racing mode (≠ 0 = on) |

**Rear battery percent** (the app's table; each raw value is the lower bound of its band,
consistent with a 2S Li-ion pack, 8.20 V full **[inferred]**):

| Raw | ≥820 | 816 | 812 | 808 | 800 | 792 | 780 | 776 | 770 | 766 | 760 | 750 | 746 | 740 | 736 | 730 | 710 | 690 | <690 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| % | 100 | 95 | 90 | 85 | 80 | 75 | 70 | 65 | 60 | 55 | 50 | 40 | 35 | 30 | 25 | 20 | 10 | 5 | 0 |

**0x98 gear report [verified]**, e.g. `50 00 1c 00 0a 00`:

| Bytes | Meaning |
|---|---|
| 0–1 | rear battery **%**, u16 **little-endian** |
| 2–3 | always 28 so far |
| 4 | current rear gear |
| 5 | always 0 so far |

When it is sent:
- one report 0.1–0.5 s after a single shift;
- holding a button: one for the first shift, one with the final gear after release;
- both levers at once: the derailleur shifts and comes straight back, one report;
- nothing while idle, and nothing that tells which button was pressed.

**0x68 position report.** Nothing switches it on; the derailleur sends it by itself. The
official app shows it in its fine-tune panel, so it is most likely the answer to a trim
(`0x95 03/04`, §6): the gear's new stored position **[inferred]**. It is not a live motor
position stream.

## 5. Gear positions

The rear derailleur keeps **one u16 position per gear**. **[verified]**

- Gear 1 is the smallest sprocket; positions rise toward the bigger sprockets.
- Units are raw motor units. After an Initial calibration the zero is at the smallest
  sprocket, so gear 1 = 0. A 12-speed table looks like
  `0 111 246 365 470 603 739 866 999 1122 1355 1521`. Before a calibration, gear 1 can
  hold a non-zero value (110 on our test bike), which shifts the whole table.
- There is no separate up-shift and down-shift table: a gear that needs different
  positions depending on the direction can only get a compromise.
- Positions are read with `0x61` and written with `0x92` (§6). Writes take effect at
  once and are kept: there is no save or commit command.
- **Writing the position of the gear the derailleur is in doesn't move it.** It moves to
  the new value the next time it shifts into that gear. **[verified]** The official app
  doesn't shift afterwards either; Eddy shifts out of the gear and back in.
- **Gear 1 can't be fine-tuned.** It is the anchor every other gear is measured from:
  the derailleur rejects a trim in gear 1, and the official app then sends you to
  Initial calibration. **[verified]** Eddy never writes gear 1.

## 6. Commands

| cmd | Payload | Reply | Meaning |
|---|---|---|---|
| `0x61` | `u8 type, u8 first, u8 count` | `count × u16` | read positions. Type 2 = rear. The app reads six at a time: `(2,1,6)`, `(2,7,6)`, `(2,13,6)` **[verified]** |
| `0x92` | `u8 gear, u16 position` | OK | write one gear's position (§5) |
| `0x91` | `u8 n` | OK | number of sprockets. Wheeltop specifies 3–14 for the GeX |
| `0x99` | `u8`: 1 = up, 2 = down | OK | one shift, like a lever tap. 1 = toward the bigger sprockets (easier) |
| `0x62` | `u8`: 1 = up, 2 = down, 0 = stop | OK | continuous shifting while held **[app]** |
| `0x95` | `u8 dir` | OK | `01`/`02`: calibration step (§9). `03`/`04`: trim the current gear by one step (+/−) **[app]**; rejected in gear 1 **[verified]** |
| `0x94` | `u8 gear` | OK | move to a gear by its table position. The app only uses it to go to gear 3 when switching chain protection on **[app]** |
| `0x93` | `u8`: 1 = Racing, 2 = Standard | OK | riding mode. The app refuses Racing below 30 % battery |
| `0x63` | `u8`: 1 = stay awake, 0 = may sleep | OK | the app sends 1 after choosing Racing, 0 after Standard |
| `0x67` | `01` | `u8` + 7 bytes | chain-angle protection on (≠ 0) or off; the GeX reports on **[verified]**. Only matters for 2× |
| `0x66` | `u8 on, 7 × 00` | OK | chain-angle protection on/off **[app]** |
| `0x9C` | `[ab, a, c, 00]` | echo | button mapping, below |
| `0x64` | `u8 component` | `u8 component, 6-byte address` | paired component address: `0x36` left shifter, `0x38` right shifter, `0x39` front derailleur |
| `0xFA`, `0xFB` | | | bulk config read (§7) |

The official app also defines a factory reset (`0xBA`), power-off (`0x90`), component
pairing (`0x65`), front-derailleur commands (`0x82`–`0x89`) and the firmware update
commands. Eddy never sends them (§10).

**Button mapping (0x9C).** Each slot gets 1 (one sprocket smaller, harder) or 2 (one
sprocket bigger, easier). The derailleur echoes the mapping back. There is no read
command: the current mapping is the first three digits of `KeySwitch` in the config
block (§7). **[verified]** with the factory mapping `01 02 01`:

| Slot | Factory value | Button |
|---|---|---|
| `a` | 2 | right lever, main paddle: easier |
| `ab` | 1 | right lever, second button: harder |
| `c` | 1 | left lever: harder |

Holding any shift button keeps shifting until release. The firmware stores five more
button digits (`KeySwitch` has 8) that the official app never changes on a GeX.

## 7. Config block (bulk read)

One read returns nearly everything: positions, versions, batteries, faults, buttons.

1. Send `0xFA` (no payload). Reply: `u16 packCount, u16 crc, u8 deviceType, 4 bytes`.
   The GeX answers deviceType `0x51`.
2. For each pack `i` in `0..packCount−1`, send `0xFB` with `u16 i, u8 deviceType`. Each
   reply is a **raw 20-byte notification**: `u16 CRC (over the other 18 bytes) | u16 i |
   16 data bytes`.
3. Concatenate the data, check CRC-16/MODBUS against the `crc` from step 1, strip
   trailing zeros and decode as UTF-8.

The result is `KEY:VALUE` items separated by commas or newlines. **Values can contain
commas** (`H_Ver:22.4,3`, `ErrList:0x0,0x0,0x0`), so an item without a `:` continues the
previous value. A real GeX block **[verified]**:

```
L_Ver:3.26,L_POWER:284,R_Ver:4.33,R_POWER:286,
Q_Ver:0.0,Q_POWER:0,H_Ver:22.4,3,H_POWER:804,
H_NAME:EDS GeX,
TOTAL_CNT:12,NUM:12,PTOTECT:2,KeySwitch:12102112
RacingMode:0,HRunCnt:4,RunTime:1,
ErrList:0x0,0x0,0x0
ERRCODE:0x0
H_GEA[1]:110,H_GEA[2]:270,…,H_GEA[12]:1595,Q_TOTAL:0,Q_NUM:1,Q_PTOTECT:0,
ANT_Ver:6.4,Q_CODE:0x0,
SYSFLAG:1_0_0_0,
```

| Key | Meaning |
|---|---|
| `TOTAL_CNT` | number of rear gears |
| `NUM` | current rear gear |
| `H_GEA[n]` | rear position of gear n |
| `KeySwitch` | button mapping; the first three digits are `ab`, `a`, `c` |
| `RacingMode` | 1 = Racing |
| `PTOTECT` | follows the mode: 1 = Racing, 2 = Standard **[inferred]** |
| `H_POWER` | rear battery, raw |
| `L_POWER`, `R_POWER` | shifter batteries, ×0.01 V |
| `H_Ver`, `L_Ver`, `R_Ver`, `ANT_Ver` | firmware: rear derailleur, left and right shifter, ANT+. The official app shows `H_Ver` up to the first comma (22.4) |
| `ERRCODE`, `ErrList` | fault codes; `0x0` = none. `0x40` means "gear data abnormal: run Initial calibration" |
| `Q_*` | front derailleur; unused on a GeX |
| `HRunCnt`, `RunTime`, `SYSFLAG` | unknown counters and flags |

## 8. Settings flows

How the official app (2.0.13) uses these commands on a GeX, and what we saw on the bike.
Every write waits for the reply to the previous one.

- **Fine-tune panel:** trims the gear the derailleur is in. One tap sends one `0x95 03`
  (+) or `0x95 04` (−), no hold-to-repeat. The new value comes from the `0x68` push.
- **Gear table:** reads `0x61`, and confirming a row sends one `0x92`. No shift or
  re-read follows, so the derailleur only moves there on its next shift into that gear.
  The app's number box has no minus sign and the value is a u16, so positions can't go
  below 0. That's why only Initial calibration can move gear 1 below the current zero.
- **Save and restore a table:** `0x92` for gears 1..n.
- **Changing the cassette:** `0x91 n`, then, if the app has preset positions for the
  chosen cassette, `0x92` for every gear and a full re-read. Without a preset it only
  sends `0x91` and asks the rider to try shifting. What the firmware puts in the table
  right after `0x91` is unknown, so Eddy always writes a full table.
- **Riding mode:** Racing = `0x93 01`, then `0x63 01`; Standard = `0x93 02`, then
  `0x63 00`.
- **Buttons:** `0x9C [ab, a, c, 00]`; the factory layout is `01 02 01 00`.
- **Shifting from the phone:** `0x99 01`/`02` per tap, blocked at the top gear and at
  gear 1. A long press uses `0x62 01`/`02` and `0x62 00` on release.

## 9. Calibration

**`0x95 01`/`02` is not a trim: it is the Initial-calibration step.** Each step moves the
motor and makes the spot where it stops the new gear 1. Every other gear is measured
from there. **[verified, the hard way]** Sending it with the chain on a bigger sprocket
re-anchors gear 1 there, and the gear count no longer matches the sprockets.

- On the GeX the app's **+** arrow sends `0x95 01` and **−** sends `0x95 02` **[app]**.
  While an arrow is held, the app sends one step every 500 ms.
- The app asks you to confirm the chain is on the smallest sprocket but doesn't check
  the gear. Eddy refuses to step unless the derailleur reports gear 1.
- Which way `01` moves the GeX and how far one step goes is not yet confirmed. Eddy has a
  guide to measure it.
- There is no command that moves the derailleur without re-anchoring, and none that sets
  the gear count. `0x94` moves to a gear's table position, so it can't fix a wrong count.
- **Fixing a wrong count.**
  - Count too low (the derailleur says gear 1, the chain is on a bigger sprocket): in
    gear 1, step toward the smaller sprockets until the chain drops onto the smallest,
    then line it up.
  - Count too high (the chain is on the smallest sprocket, the derailleur says a higher
    gear): shifting down would push the derailleur past the smallest sprocket. One
    calibration step should re-anchor gear 1 where it is and reset the count to 1
    **[inferred, unconfirmed]**. Eddy sends exactly one step, reads `0x97`, and stops
    unless it says 1.
  - The official app's remedy for fault `0x40` ("gear data abnormal") is Initial
    calibration too, not a factory reset.
- After a calibration, fine-tune gears 2..n. That is what fixed our test bike.

## 10. What Eddy sends

Eddy's link layer refuses every command outside an allowlist (`Commands.ALLOWED` in
[`Link.kt`](../protocol/src/main/kotlin/app/eddy/protocol/Link.kt)), and tests check that
the rest never reach the derailleur.

- **Reads:** `0x11`, `0x60`, `0x97`, `0x67`, `0x64`, `0x61`, `0xFA`/`0xFB`.
- **Positions:** `0x92`, followed by a `0x61` read-back. If the write was for the gear
  the derailleur is in, Eddy shifts out of it and back in with `0x99`, from the side it
  arrived from (the top gear from below), so the derailleur moves there. Gear 1 is never
  written.
- **Trim:** `0x95 03`/`04`, one per tap, after a fresh `0x97` read; never in gear 1.
- **Calibration:** `0x95 01`/`02`, only when a fresh `0x97` read says gear 1 (or in the
  "count too high" recovery, one step at a time).
- **Shifts:** `0x99`.
- **Cassette:** `0x91 n` (only if the count changes, then a config re-read that must
  report it), then `0x92` for gears 2..n and a read-back that must match.
- **Buttons:** `0x9C [ab, a, c, 00]`; the echo must match.
- **Mode:** `0x93` + `0x63`. And `0x63 01`/`00` on its own to keep the derailleur awake
  while Tune or calibration is open.

`0x95` and `0x99` are **never retried**: if only the reply was lost, a retry would move
the derailleur twice. Payloads are checked too: `0x95` only with `01`–`04`.

**Never sent:** `0x94`, `0x62`, `0x65`, `0x66`, `0x90`, `0xBA` (factory reset),
front-derailleur commands and firmware updates.

## 11. Open questions

Things we haven't confirmed on hardware yet. Reports from other GeX owners are welcome.

- [ ] Which way `0x95 01` moves the GeX, and how big one calibration step is.
- [ ] Does one calibration step outside gear 1 really reset the count to 1?
- [ ] How big is one trim step (`0x95 03/04`), and does the `0x68` report always follow?
- [ ] Are positions kept across a power cycle? (No save command exists.)
- [ ] What does the firmware put in the table right after `0x91`, and does it refuse
      counts outside 3–14?
- [ ] Bytes 5 and 11 of `0x60`; bytes 2–3 and 5 of `0x98`.
- [ ] What the five extra `KeySwitch` digits do, and whether the GeX accepts an 8-byte
      `0x9C`.
- [x] Default password on the GeX: **yes**.
- [x] Only the Nordic UART service: **yes**.
- [x] Separate up/down positions: **no**, one per gear.
- [x] Does writing the current gear's position move the derailleur: **no**, only the next
      shift into it does.
