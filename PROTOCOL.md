# RF Datalink protocol, version 1

How the plugins talk to the radio and to each other. Both implementations (`core-java/`, `wintak/RfDatalink.Core/`)
follow this and are checked against the same bytes (`testvectors/vectors.txt`).

## 1. To the radio: PPP on the programming cable

The radio's serial host port, 115200 8N1, no handshake. The plugin is the PPP peer RadioFoundry expects
([ppp.md](https://github.com/johnmeissner/RadioFoundry/blob/main/docs/spec/ppp.md)):

- HDLC-like framing (RFC 1662), FCS-16, every control character escaped on send.
- LCP (RFC 1661): our Configure-Request carries no options; we Ack the radio's (MRU 584, ACCM 0, magic number).
  Echo-Request every 10 s when the link is quiet; 35 s without a frame from the radio restarts negotiation.
- IPCP (RFC 1332): we ask for 0.0.0.0 and take the address the radio Naks to, 13.&lt;DMR ID&gt;. The radio is
  12.&lt;DMR ID&gt; (its IPCP request). The plugin's radio ID is the low 24 bits of that address.
- A frame always starts `FF 03` after the flag, so it never looks like another protocol to the radio; LCP
  Terminate-Request on disconnect gives the port back to CPS and the debug link.

## 2. Addresses

RadioFoundry's IP gateway (TS 102 361-3 5.1.1): `12.x.y.z` a radio, `13.x.y.z` a radio's computer, `225.x.y.z` a
talkgroup, where x.y.z is the 24-bit DMR ID or talkgroup. A datagram to `225.x.y.z` goes out as group data to that
talkgroup, to `12.x.y.z` as individual data to that radio, on the radio's current channel. Received datagrams come
from `13.<sender ID>` (or `12.<sender ID>`): the sender is the source address's low 24 bits.

## 3. Datagrams

UDP port **17400** to 17400 (outside 4000-4099, so the radio uses the compressed UDP/IP header). Every datagram:

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | `0xD1`: protocol 1 |
| 1 | 1 | high nibble: flags (`0x1` a piece sent again on request); low nibble: message type |
| 2 | 2 | message ID, big-endian, per sender |
| 4 | 1 | piece index, 0 to count - 1 |
| 5 | 1 | piece count, 1 to 255 |
| 6 | ≤ 534 | the piece |

A message is cut into `ceil(length / 534)` pieces of as near equal length as possible, so a datagram is at most 540
bytes of UDP payload, under the 556 one DMR transmission carries over PPP. Messages are at most 136,170 bytes.

A receiver keys pieces by (sender ID, message ID). When pieces are missing and the sender has been quiet for 6 s,
it sends a **repair request** (type 3) to the sender's radio (`12.<sender ID>`):

| Offset | Size | Field |
|---|---|---|
| 0 | 3 | the sender's DMR ID (whose message) |
| 3 | 2 | message ID |
| 5 | 1 | n |
| 6 | n | the missing piece indexes |

The sender sends those pieces again (flag `0x1`) to the message's original destination, for 3 minutes after the
message and at most 3 times per message. A receiver asks at most twice and forgets a message after 5 minutes.

## 4. Message types

### Type 1: CoT

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | format: 0 plain UTF-8 XML, 1 zlib (RFC 1950) with the preset dictionary |
| 1 | … | the event |

The dictionary is `CotCodec.DICTIONARY_V1` (`core-java/.../CotCodec.java`), 1,229 ASCII bytes of strings ATAK and
WinTAK put in most events; its Adler-32 is **1914340622** (`dict_adler32` in the vectors). It never changes: a new
dictionary would be a new format number.

Senders drop the XML declaration and the `takv`, `precisionlocation` and `__serverdestination` details first.
Receivers add `<__rfdl id="<sender ID>"/>` to the event's detail before handing it to ATAK / WinTAK, and never send
an event carrying it over the radio again.

### Type 2: voice message

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | version 1 |
| 1 | 1 | Codec2 mode (Codec2's numbers: 5 = 1200, 8 = 700C, 2 = 1600, 1 = 2400, 0 = 3200) |
| 2 | 2 | number of frames, big-endian |
| 4 | 1 | bytes per frame |
| 5 | 4 | time recorded, Unix seconds, big-endian |
| 9 | 1 + n | sender callsign, length then UTF-8 |
| … | 1 + n | sender TAK UID |
| … | 1 + n | to (a label, e.g. `TG 9`) |
| … | frames × bytes | Codec2 frames, 8 kHz audio |

### Type 3: repair request

Section 3.

## 5. DMR text

Not part of the protocol above: plain DMR text messages any radio understands, as RadioFoundry carries them
([dmr-data.md](https://github.com/johnmeissner/RadioFoundry/blob/main/docs/spec/dmr-data.md) 5.1, 5.3).

- ETSI IP text: UDP 5016 to 5016, the text as UTF-16BE, at most 140 characters.
- Motorola TMS: UDP 4007 to 4007, `length (2) | 0xA0 | 0x00 | 0x80 + sequence | 0x04 | UTF-16LE text`.

Received ones (either port) are shown as a GeoChat message from `DMR-<ID>`.

## 6. Pacing

The radio queues 2 KB for the air and drops a packet that waited 10 s. The plugins estimate each datagram's air time
(16 preamble bursts, the data header and rate 1/2 blocks of 12 bytes, 60 ms each, plus a 250 ms guard), keep at
most about 5 s and 1,400 bytes in the radio's queue, hold back for 1.5 s after hearing anyone else's data, and send
in priority order: repair requests, chat and text, other CoT, voice. A datagram not handed over in time (2 min for
CoT, 10 min for voice) is dropped.
