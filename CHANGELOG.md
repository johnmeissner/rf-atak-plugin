# Changelog

Each GitHub release lists the commits it contains. This file summarises notable changes by version line.

## 1.0

- An APK for ATAK-CIV 5.9 alongside the 5.5.1 one (variable `ATAK_TARGETS` adds other versions).
- The Windows plugin is now for **TAKX** (Windows and Linux) instead of WinTAK. It shares the ATAK plugin's Java core.
- The ATAK plugin builds against the public ATAK-CIV SDK from the TAK Product Center's GitHub releases (5.5 at the
  moment), with no TAK.gov login.

- First version: ATAK and WinTAK plugins that carry position reports, chat, markers and other CoT, voice messages
  (Codec2) and DMR text messages over a RadioFoundry DMR radio (DM-32UV) on its USB programming cable, through the
  radio's PPP link and IP gateway.
- Pieces of long messages lost on the air are asked for again and resent.
- Traffic is paced by estimated air time so the radio's queue never overflows.
- Each release includes a RadioFoundry DM-32UV image built from johnmeissner/RadioFoundry.
