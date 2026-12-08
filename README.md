# RF Datalink: ATAK and WinTAK over a DMR radio

Plugins for **ATAK** (Android) and **WinTAK** (Windows) that carry TAK traffic over a DMR radio running
[RadioFoundry](https://github.com/johnmeissner/RadioFoundry) firmware, connected by its USB programming cable.
Built for the **Baofeng DM-32UV**.

| What | How it goes over the air |
|---|---|
| Your position (PLI) | CoT, compressed (about 140 bytes, 2 s on air), at most every 2 minutes or after a 100 m move |
| Chat (GeoChat) | CoT, compressed (about 230 bytes), as you send it from ATAK's or WinTAK's chat |
| Markers, shapes, routes and other CoT you share | CoT, compressed |
| Voice messages | Hold to record, release to send: Codec2 1200 bps (about 1.2 s of air per second of speech) |
| DMR text messages | ETSI IP text or Motorola TMS, to any DMR radio's ID or a talkgroup; texts from radios show up in TAK chat |

What arrives from the radio goes into ATAK / WinTAK as if it came from the network: other users show up on the map,
chat appears in *All Chat Rooms*, voice messages play (and appear in the plugin's list and as a chat line).

## How it works

```
ATAK / WinTAK ──CoT──▶ plugin ──PPP over USB serial (115200)──▶ DM-32UV (RadioFoundry) ──DMR packet data──▶ other radios
```

The DM-32UV has no USB data port: its programming cable is a USB-serial adapter on the radio's UART. RadioFoundry
runs **PPP** on that port and routes IPv4 to other radios over **DMR packet data** (its IP gateway,
[docs/spec/ppp.md](https://github.com/johnmeissner/RadioFoundry/blob/main/docs/spec/ppp.md) and
[usb-network.md](https://github.com/johnmeissner/RadioFoundry/blob/main/docs/spec/usb-network.md)). The plugins
contain a small PPP and UDP stack of their own (no root, no drivers), and send UDP datagrams to the talkgroup's
address (225.x.y.z) or a radio's (12.x.y.z). The radio sends them with ETSI's compressed UDP/IP header.

Messages larger than one transmission are split into pieces of up to 540 bytes; a receiver that missed one asks the
sender for it again. The plugins pace what they hand the radio by air time, so its 2 KB queue never overflows and
other users get the channel too. The format is in [PROTOCOL.md](PROTOCOL.md).

## What you need

- A Baofeng **DM-32UV** with RadioFoundry firmware, its **DMR ID** set, on a **DMR channel** (frequency, color code,
  time slot). Every user's radio on the same channel. Each release includes a RadioFoundry DM-32UV image built from
  [johnmeissner/RadioFoundry](https://github.com/johnmeissner/RadioFoundry); flash it like any RadioFoundry image.
  The stock RadioFoundry DM-32UV image already has PPP and the IP gateway on: nothing else to change on the radio.
- The radio's **programming cable** (USB-serial on the K1 jack: CH340, CP210x, FTDI, PL2303 all work).
- **Android**: a USB OTG adapter, ATAK-CIV 5.6 (or the version the release names).
- **Windows**: WinTAK-CIV; the cable shows up as a COM port.

The radio transmits whatever the plugins hand it: keep an antenna on it and use a channel you may transmit on.
On amateur frequencies remember your licence's rules (identification, no encryption: nothing here is encrypted).

## Install

### ATAK (Android)

1. Install `RFDatalink-ATAK-<version>-civ-<ATAK version>.apk` from the release.
2. In ATAK: *Settings → Tool Preferences → Plugins* (or the plugin prompt), load **RF Datalink**.
3. Plug the radio's cable into the phone with the OTG adapter. Allow ATAK to use the USB device when asked.
   With *Connect when the cable is plugged in* (on by default) it connects by itself; otherwise open RF Datalink
   from the toolbar and press **Connect**.

ATAK from the Google Play Store only loads plugins signed by TAK.gov. This APK is signed with this project's key,
so it loads in ATAK builds that take third-party plugins (the SDK's developer build, or an organisation's build);
for the Play Store build, submit it to TAK.gov's third-party plugin signing.

### WinTAK (Windows)

1. Close WinTAK. Unzip `RFDatalink-WinTAK-<version>.zip` into `%APPDATA%\wintak\plugins\` (you get a
   `RfDatalink` folder there).
2. Start WinTAK, click **RF Datalink** on the ribbon, pick the cable's COM port, press **Connect**.
   It reconnects to that port whenever WinTAK starts.

## Using it

The status line goes grey (disconnected), amber (talking to the radio) to green with the radio's DMR ID.

- **Send to**: the talkgroup (or one radio's ID) your messages go to. Everyone on the team uses the same talkgroup.
  *Hear every talkgroup* (on) takes the plugin's traffic from any talkgroup on the channel.
- **Send my position / chat / markers**: what of ATAK's outgoing traffic goes over the radio. Your position goes at
  most every *N* seconds (default 120, minimum 15), sooner after a 100 m move.
- **Pass what the radio hears on to my TAK network** (off by default): also sends what came over the radio to your
  TAK server / mesh, making this device a gateway between the radio net and the network.
- **Voice messages**: hold the button, speak (up to 30 s), release. The log shows the air time. Messages from others
  play as they arrive (*Play voice messages as they arrive*) and stay in the list with a **Play** button.
  *Voice quality*: 1200 (default), 700C (least air time), 1600 or 2400 (clearer, more air time).
- **DMR text message**: up to 140 characters to a radio ID or a talkgroup, as ETSI IP text (RadioFoundry's default
  and most DMR radios') or Motorola TMS. Texts sent to your radio from any DMR radio appear in TAK chat as
  *DMR &lt;ID&gt;*, or by callsign once that radio's TAK user has been heard.

Air time adds up quickly on a DMR channel (about 200 bytes a second): leave the position interval long, and prefer
short voice messages.

## Building

Every push runs [.github/workflows/build.yml](.github/workflows/build.yml): the core's tests in Java and C#,
compile checks of both plugins, Codec2 for Android and Windows, the plugins, and a RadioFoundry DM-32UV image.
**A push to `main` publishes a GitHub release** with the ATAK APK, the WinTAK zip and the firmware; the release notes
list the commits since the previous release.

The plugins build against TAK's SDKs, which TAK.gov distributes to registered developers. Give the workflow access
with repository secrets:

| Secret | For |
|---|---|
| `SIGNING_KEYSTORE_BASE64`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD` | Signing the APK (the same names as the other projects). Without them the APK is unsigned and no release is made |
| `TAKREPO_USER`, `TAKREPO_PASSWORD` | The ATAK SDK from TAK.gov's Artifactory (`atak-gradle-takdev`); variable `TAKREPO_URL` to point elsewhere |
| `ATAK_SDK_URL` | Or: a URL of the ATAK SDK zip (the one with `atak-gradle-takdev.jar` and `main.jar`) |
| `WINTAK_SDK_URL` | A URL of a zip holding the WinTAK SDK's NuGet packages (`WinTak-Dependencies.*.nupkg` and the packages beside it) |
| `SDK_DOWNLOAD_TOKEN` | Optional: sent as `Authorization: Bearer` with the two SDK URLs (a private release asset, for instance) |

Repository variables: `ATAK_VERSION` (default `5.6.0`; the plugin only loads in that ATAK version),
`RADIOFOUNDRY_REF` (the firmware's branch or tag, default `main`).

Without the SDK secrets the workflow still tests the core and compile-checks both plugins, and says which secrets
are missing. Version numbers are `VERSION` plus the run number (`1.0.42`).

Locally:

```
./gradlew check                                         # the Java core's tests
dotnet run --project wintak/RfDatalink.Core.Tests       # the C# core's tests
scripts/build-codec2.sh android build/codec2-android    # Codec2 for the APK (needs the NDK)
./gradlew -p atak assembleCivRelease -Ptakrepo.url=... -Ptakrepo.user=... -Ptakrepo.password=...
```

## Layout

| Path | What |
|---|---|
| `core-java/` | The datalink in plain Java: PPP, IPv4/UDP, the protocol, CoT compression, pacing, repair. Used by the ATAK plugin; tested with a simulated radio |
| `wintak/RfDatalink.Core/` | The same in C# for WinTAK, checked byte for byte against `testvectors/vectors.txt` |
| `atak/` | The ATAK plugin (USB serial, the drop-down, voice, ATAK's CoT hooks) |
| `wintak/RfDatalink.WinTak/` | The WinTAK plugin (COM port, the dock pane, voice, WinTAK's CoT hooks) |
| `native/android/` | The Codec2 JNI library |
| `scripts/` | Codec2 builds, the ATAK compile check |

## Licence

MIT ([LICENSE](LICENSE)). Codec2 is LGPL 2.1; RadioFoundry is MIT.
